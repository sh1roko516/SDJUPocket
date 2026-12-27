package pocket.conventions;

import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ProjectDependency;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public final class FoundationPlugin implements Plugin<Project> {
    @Override public void apply(Project root) {
        var boundaries = root.getTasks().register("checkModuleBoundaries", task -> {
            task.setGroup("verification");
            task.setDescription("Check project dependencies and exposed API paths.");
        });
        var check = root.getTasks().register("foundationCheck", task -> {
            task.setGroup("verification");
            task.setDescription("Verify module boundaries, JVM tests and Android debug tests and lint.");
            task.dependsOn(boundaries);
        });
        for (Project module : root.getSubprojects()) {
            var plugins = module.getPluginManager();
            plugins.withPlugin("org.jetbrains.kotlin.jvm",
                    plugin -> check.configure(task -> task.dependsOn(module.getPath() + ":test")));
            for (String id : List.of("com.android.application", "com.android.library")) {
                plugins.withPlugin(id, plugin -> check.configure(task -> task.dependsOn(
                        module.getPath() + ":testDebugUnitTest", module.getPath() + ":lintDebug")));
            }
        }
        // 在构造任务图时检查声明，避免 JVM 引用 Android 等变体解析错误掩盖违规路径。
        root.getGradle().projectsEvaluated(gradle -> boundaries.configure(task -> {
            var errors = violations(root);
            if (!errors.isEmpty()) {
                throw new GradleException("Invalid module dependencies:\n" + String.join("\n", errors));
            }
        }));
    }

    private static boolean allowed(String from, String to) {
        if (from.equals(to)) return false;
        if (from.equals(":app")) return true;
        if (to.equals(":core:common")) return true;
        if (from.equals(":platform:runtime") || from.startsWith(":contracts:")) {
            return to.equals(":platform:api");
        }
        if (from.startsWith(":features:")) {
            return to.equals(":platform:api") || to.startsWith(":contracts:") || to.equals(":core:designsystem");
        }
        if (from.startsWith(":adapters:")) {
            return to.startsWith(":contracts:") || to.equals(":core:network") || to.equals(":core:storage");
        }
        return false;
    }

    private record Edge(String from, String configuration, String to) {
        String step() { return " --" + configuration + "--> " + to; }
    }

    private static Set<String> violations(Project root) {
        var errors = new TreeSet<String>();
        var edges = new ArrayList<Edge>();
        var exported = new TreeMap<String, List<Edge>>();
        for (Project module : root.getSubprojects()) {
            // Gradle 为 :core 等中间目录生成的空项目不需要单独的测试任务。
            if (module.getBuildFile().isFile() && !module.getPluginManager().hasPlugin("org.jetbrains.kotlin.jvm")
                    && !module.getPluginManager().hasPlugin("com.android.application")
                    && !module.getPluginManager().hasPlugin("com.android.library")) {
                errors.add(module.getPath() + " has no supported verification tasks");
            }
            for (var config : module.getConfigurations()) {
                for (var dep : config.getDependencies().withType(ProjectDependency.class)) {
                    // AGP 将当前变体作为测试 classpath 的被测对象。这不是跨模块依赖。
                    if (module.getPath().equals(dep.getPath()) && config.getName().endsWith("Classpath")) continue;
                    var edge = new Edge(module.getPath(), config.getName(), dep.getPath());
                    edges.add(edge);
                    if (config.getName().equals("api") || config.getName().endsWith("Api")) {
                        exported.computeIfAbsent(module.getPath(), key -> new ArrayList<>()).add(edge);
                    }
                }
            }
        }
        for (Edge edge : edges) {
            inspect(edge.from(), edge, edge.from(), exported, new HashSet<>(), errors);
        }
        return errors;
    }

    private static void inspect(String consumer, Edge edge, String path, Map<String, List<Edge>> exported,
                                Set<String> visited, Set<String> errors) {
        if (!visited.add(edge.to())) return;
        String next = path + edge.step();
        if (!allowed(consumer, edge.to())) errors.add(next);
        for (Edge child : exported.getOrDefault(edge.to(), List.of())) {
            inspect(consumer, child, next, exported, visited, errors);
        }
    }
}
