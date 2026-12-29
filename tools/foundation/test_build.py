"""Black-box checks against the actual Gradle plugins, outside the app's module graph."""

import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import textwrap
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]


def write(path, content):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(textwrap.dedent(content).strip() + "\n", encoding="utf-8")


def append(path, content):
    with path.open("a", encoding="utf-8") as script:
        script.write(textwrap.dedent(content).strip() + "\n")


def check(project, *expected, failure=False, task=":foundationCheck", absent=()):
    wrapper = [str(ROOT / "gradlew.bat")] if os.name == "nt" else ["bash", str(ROOT / "gradlew")]
    args = [*wrapper, "-p", str(project), "--console=plain", *sys.argv[1:], task]
    result = subprocess.run(args, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            text=True, encoding="utf-8", errors="replace")
    if ((result.returncode != 0) != failure or not all(s in result.stdout for s in expected)
            or any(s in result.stdout for s in absent)):
        print(result.stdout)
        raise RuntimeError(f"Unexpected Gradle result {result.returncode}, expected {expected}, excluded {absent}")
    print("Verified:", *expected, flush=True)


def prepare(project, modules):
    settings = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
    logic = (ROOT / "build-logic").as_posix()
    write(project / "settings.gradle.kts", settings.split("rootProject.name")[0].replace(
        'includeBuild("build-logic")', f'includeBuild("{logic}")') + """
rootProject.name = "foundation-test"
""" + modules)
    (project / "gradle").mkdir()
    shutil.copyfile(ROOT / "gradle/libs.versions.toml", project / "gradle/libs.versions.toml")
    shutil.copyfile(ROOT / "gradle.properties", project / "gradle.properties")
    shutil.copyfile(ROOT / "build.gradle.kts", project / "build.gradle.kts")


def require_passing_test(report):
    suite = ET.parse(report).getroot()
    expected = {"tests": "1", "skipped": "0", "failures": "0", "errors": "0"}
    if not all(suite.get(key) == count for key, count in expected.items()):
        raise RuntimeError(f"Expected one passing test in {report}")


def exercise_host(project):
    prepare(project, 'include(":app", ":platform:api", ":platform:runtime")')
    for module in ("api", "runtime"):
        path = Path("platform") / module
        shutil.copytree(ROOT / path / "src/main", project / path / "src/main")
        shutil.copyfile(ROOT / path / "build.gradle.kts", project / path / "build.gradle.kts")
    write(project / "app/build.gradle.kts", """
        plugins { id("sdjupocket.jvm.library") }
        dependencies {
            implementation(project(":platform:runtime"))
            testImplementation(libs.coroutines.core)
        }
    """)
    test = project / "app/src/test/kotlin/EmptyHostTest.kt"
    test.parent.mkdir(parents=True)
    shutil.copyfile(ROOT / "tools/foundation/EmptyHostTest.kt", test)
    check(project, ":app:test", ":checkModuleBoundaries", ":foundationCheck")
    report = project / "app/build/test-results/test/TEST-EmptyHostTest.xml"
    require_passing_test(report)


def exercise(project):
    prepare(project, 'include(":contracts:sample", ":features:sample")')
    contract = project / "contracts/sample"
    feature = project / "features/sample"
    write(contract / "build.gradle.kts", 'plugins { id("sdjupocket.jvm.library") }')
    write(contract / "src/main/kotlin/Model.kt", "package sample\nclass Model(val title: String)")
    test = contract / "src/test/kotlin/ModelTest.kt"
    write(test, """
        import org.junit.Test
        import sample.Model
        class ModelTest {
            @Test fun title() { check(Model("test").title == "test") }
        }
    """)
    write(feature / "build.gradle.kts", """
        plugins {
            id("sdjupocket.android.library")
            id("sdjupocket.android.compose")
        }
        android { namespace = "pocket.fixture" }
        dependencies {
            implementation(project(":contracts:sample"))
            implementation(libs.miuix.ui)
        }
    """)
    write(feature / "src/main/AndroidManifest.xml", "<manifest />")
    write(feature / "src/main/kotlin/Title.kt", """
        import androidx.compose.runtime.Composable
        import sample.Model
        @Composable fun Title(model: Model): String = model.title
    """)
    write(feature / "src/test/kotlin/ConsumerTest.kt", """
        import org.junit.Test
        import sample.Model
        class ConsumerTest {
            @Test fun visible() { check(Model("sample").title.isNotBlank()) }
        }
    """)
    check(project, ":contracts:sample:test", ":features:sample:testDebugUnitTest",
          ":features:sample:lintDebug", ":checkModuleBoundaries")
    for module, task, name in [(contract, "test", "ModelTest"), (feature, "testDebugUnitTest", "ConsumerTest")]:
        report = module / f"build/test-results/{task}/TEST-{name}.xml"
        require_passing_test(report)

    write(test, test.read_text(encoding="utf-8").replace('== "test"', '== "fail"'))
    check(project, ":contracts:sample:test FAILED", "ModelTest", failure=True)

    write(test, test.read_text(encoding="utf-8").replace('== "fail"', '== "test"'))
    exercise_boundaries(project)


def exercise_boundaries(project):
    # Keep this check on declarations alone. The adapter may see the contract but not platform:api.
    # The contract only exports platform:api for release, so a debug consumer is valid.
    settings = project / "settings.gradle.kts"
    append(settings, 'include(":adapters:sdju", ":contracts:bridge", ":platform:api")')
    append(settings, 'include(":adapters:sdju-card", ":adapters:sdju-epay")')
    for name in ("sdju-card", "sdju-epay"):
        write(project / "adapters" / name / "build.gradle.kts", 'plugins { id("sdjupocket.jvm.library") }')
    append(project / "adapters/sdju-card/build.gradle.kts", 'dependencies { api(project(":adapters:sdju-epay")) }')
    adapter = project / "adapters/sdju/build.gradle.kts"
    bridge = project / "contracts/bridge/build.gradle.kts"
    write(adapter, """
        plugins { id("sdjupocket.android.library") }
        android { namespace = "pocket.fixture.adapter" }
        dependencies { add("debugImplementation", project(":contracts:bridge")) }
    """)
    write(bridge, """
        plugins { id("sdjupocket.android.library") }
        android { namespace = "pocket.fixture.bridge" }
        dependencies { add("releaseApi", project(":platform:api")) }
    """)
    write(project / "platform/api/build.gradle.kts", 'plugins { id("sdjupocket.jvm.library") }')
    check(project, ":checkModuleBoundaries", task=":checkModuleBoundaries")

    # Add independent forbidden edges without task cycles. Use the same names as the real layers.
    append(settings, 'include(":core:common", ":platform:runtime", ":app", ":features:other")')
    for module in ("app", "features/other"):
        write(project / module / "build.gradle.kts", 'plugins { id("sdjupocket.jvm.library") }')
    append(project / "features/sample/build.gradle.kts", """
        dependencies {
            add("debugImplementation", project(":app"))
            add("releaseApi", project(":features:other"))
        }
    """)
    write(project / "platform/runtime/build.gradle.kts", """
        plugins { id("sdjupocket.jvm.library") }
        dependencies {
            implementation(project(":core:common"))
            implementation(project(":adapters:sdju"))
        }
    """)
    write(project / "core/common/build.gradle.kts", """
        plugins { id("sdjupocket.jvm.library") }
        dependencies { api(project(":features:sample")) }
    """)
    # A shared consumer reaches both variants of the same module. Neither visit may hide the other.
    append(bridge, """
        dependencies {
            add("debugApi", project(":platform:api"))
            api(project(":features:sample"))
        }
    """)
    append(adapter, """
        dependencies {
            implementation(project(":adapters:sdju-epay"))
            implementation(project(":contracts:bridge"))
            add("releaseImplementation", project(":contracts:bridge"))
        }
    """)
    # A shared api in the middle must also preserve the incoming build type.
    via_shared = ":contracts:bridge --api--> :features:sample --releaseApi--> :features:other"
    check(project, ":core:common --api--> :features:sample",
          ":platform:runtime --implementation--> :core:common --api--> :features:sample",
          ":features:sample --debugImplementation--> :app",
          ":features:sample --releaseApi--> :features:other",
          ":platform:runtime --implementation--> :adapters:sdju",
          ":adapters:sdju --implementation--> :adapters:sdju-epay",
          ":adapters:sdju --implementation--> :contracts:bridge --debugApi--> :platform:api",
          ":adapters:sdju --implementation--> :contracts:bridge --releaseApi--> :platform:api",
          ":adapters:sdju --debugImplementation--> :contracts:bridge --debugApi--> :platform:api",
          ":adapters:sdju --releaseImplementation--> :contracts:bridge --releaseApi--> :platform:api",
          f":adapters:sdju --releaseImplementation--> {via_shared}",
          failure=True, absent=(
              ":adapters:sdju --debugImplementation--> :contracts:bridge --releaseApi-->",
              ":adapters:sdju --releaseImplementation--> :contracts:bridge --debugApi-->",
              f":adapters:sdju --debugImplementation--> {via_shared}",
          ))


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="pocket-foundation-") as directory:
        exercise_host(Path(directory) / "empty-host")
        exercise(Path(directory) / "modules")
