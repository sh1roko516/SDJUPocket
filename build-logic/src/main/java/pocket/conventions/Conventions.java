package pocket.conventions;

import com.android.build.api.dsl.CommonExtension;
import org.gradle.api.JavaVersion;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.VersionCatalogsExtension;
import org.gradle.api.plugins.JavaPluginExtension;
import org.jetbrains.kotlin.gradle.dsl.JvmTarget;
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension;
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension;

/** 共享工具链，应用身份、版本、签名和资源压缩仍由应用模块决定。 */
public final class Conventions {
    private static final JavaVersion JAVA = JavaVersion.VERSION_17;
    private static final JvmTarget KOTLIN = JvmTarget.JVM_17;

    private static void dependency(Project project, String configuration, String alias) {
        var catalog = project.getExtensions().getByType(VersionCatalogsExtension.class).named("libs");
        project.getDependencies().add(configuration, catalog.findLibrary(alias).orElseThrow());
    }

    public static final class JvmLibrary implements Plugin<Project> {
        @Override public void apply(Project project) {
            project.getPluginManager().apply("java-library");
            project.getPluginManager().apply("org.jetbrains.kotlin.jvm");
            var java = project.getExtensions().getByType(JavaPluginExtension.class);
            java.setSourceCompatibility(JAVA);
            java.setTargetCompatibility(JAVA);
            project.getExtensions().getByType(KotlinJvmProjectExtension.class)
                    .getCompilerOptions().getJvmTarget().set(KOTLIN);
            dependency(project, "testImplementation", "junit");
        }
    }

    private static void android(Project project, String plugin) {
        project.getPluginManager().apply(plugin);
        project.getPluginManager().apply("org.jetbrains.kotlin.android");
        var android = project.getExtensions().getByType(CommonExtension.class);
        // Miuix 0.9.4 的 Compose 依赖要求 compileSdk 37。
        android.setCompileSdk(37);
        android.getDefaultConfig().setMinSdk(26);
        var options = android.getCompileOptions();
        options.setSourceCompatibility(JAVA);
        options.setTargetCompatibility(JAVA);
        options.setCoreLibraryDesugaringEnabled(true);
        project.getExtensions().getByType(KotlinAndroidProjectExtension.class)
                .getCompilerOptions().getJvmTarget().set(KOTLIN);
        dependency(project, "coreLibraryDesugaring", "desugar-nio");
        dependency(project, "testImplementation", "junit");
    }

    public static final class AndroidApplication implements Plugin<Project> {
        @Override public void apply(Project project) {
            android(project, "com.android.application");
        }
    }

    public static final class AndroidLibrary implements Plugin<Project> {
        @Override public void apply(Project project) {
            android(project, "com.android.library");
        }
    }

    public static final class Compose implements Plugin<Project> {
        @Override public void apply(Project project) {
            project.getExtensions().getByType(CommonExtension.class).getBuildFeatures().setCompose(true);
            project.getPluginManager().apply("org.jetbrains.kotlin.plugin.compose");
        }
    }
}
