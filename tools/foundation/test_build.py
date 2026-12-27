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


def check(project, *expected, failure=False):
    wrapper = [str(ROOT / "gradlew.bat")] if os.name == "nt" else ["bash", str(ROOT / "gradlew")]
    args = [*wrapper, "-p", str(project), "--console=plain", *sys.argv[1:], ":foundationCheck"]
    result = subprocess.run(args, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            text=True, encoding="utf-8", errors="replace")
    if (result.returncode != 0) != failure or not all(s in result.stdout for s in expected):
        print(result.stdout)
        raise RuntimeError(f"Unexpected Gradle result {result.returncode}, expected {expected}")
    print("Verified:", *expected, flush=True)


def exercise(project):
    settings = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
    logic = (ROOT / "build-logic").as_posix()
    write(project / "settings.gradle.kts", settings.split("rootProject.name")[0].replace(
        'includeBuild("build-logic")', f'includeBuild("{logic}")') + """
rootProject.name = "foundation-test"
include(":contracts:sample", ":features:sample")
""")
    (project / "gradle").mkdir()
    shutil.copyfile(ROOT / "gradle/libs.versions.toml", project / "gradle/libs.versions.toml")
    shutil.copyfile(ROOT / "gradle.properties", project / "gradle.properties")
    shutil.copyfile(ROOT / "build.gradle.kts", project / "build.gradle.kts")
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
        if ET.parse(report).getroot().get("tests") != "1":
            raise RuntimeError(f"Missing fixture test in {report}")

    write(test, test.read_text(encoding="utf-8").replace('== "test"', '== "fail"'))
    check(project, ":contracts:sample:test FAILED", "ModelTest", failure=True)

    # A standalone illegal edge avoids a Gradle task cycle hiding the boundary diagnostic.
    write(test, test.read_text(encoding="utf-8").replace('== "fail"', '== "test"'))
    with (project / "settings.gradle.kts").open("a", encoding="utf-8") as settings_file:
        settings_file.write('include(":core:common", ":platform:runtime")\n')
    write(project / "platform/runtime/build.gradle.kts", """
        plugins { id("sdjupocket.jvm.library") }
        dependencies { implementation(project(":core:common")) }
    """)
    write(project / "core/common/build.gradle.kts", """
        plugins { id("sdjupocket.jvm.library") }
        dependencies { api(project(":features:sample")) }
    """)
    check(project, ":core:common --api--> :features:sample",
          ":platform:runtime --implementation--> :core:common --api--> :features:sample", failure=True)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="pocket-foundation-") as directory:
        exercise(Path(directory))
