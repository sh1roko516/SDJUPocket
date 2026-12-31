plugins {
    id("sdjupocket.android.application")
    id("sdjupocket.android.compose")
}

android {
    namespace = "com.sh1roko.sdjupocket.dev"
    buildFeatures { buildConfig = true }
    ndkVersion = "28.2.13676358"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    defaultConfig {
        applicationId = "com.sh1roko.sdjupocket.dev"
        targetSdk = 36
        testInstrumentationRunner = "com.sh1roko.sdjupocket.dev.ComputeChecks"
        versionCode = 50
        versionName = "1.0.0-dev.50"
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

// Only the two reviewed sources per example are used. No script runs at build time.
val examples = listOf(
    "page.academic", "academic.service", "academic.jwgl", "academic.sdju",
    "page.schedule", "schedule.service", "schedule.local", "schedule.jwgl", "schedule.sdju",
    "page.selection", "page.chaoxing", "adapter.chaoxing", "demo.chaoxing-source", "demo.chaoxing-page", "demo.course-selection", "school.sdju",
    "demo.checklist", "demo.enrolments", "demo.planner", "demo.library", "demo.focus", "demo.tasks", "demo.campus", "demo.personal",
)
val bundles = examples.map { id ->
    tasks.register<Zip>("bundleExample_" + id.replace('.', '_')) {
        from("examples/$id") { include("manifest.json", "main.js") }
        destinationDirectory.set(layout.buildDirectory.dir("bundles/$id"))
        archiveFileName.set("$id.sdplugin")
        entryCompression = ZipEntryCompression.STORED
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}
val assets = layout.buildDirectory.dir("generated/examples")
val packageExamples = tasks.register<Sync>("packageExamples") {
    from(rootProject.file("vendor/quickjs/LICENSE")) { into("licenses/quickjs") }
    from(bundles) { into("examples") }
    into(assets)
}
android.sourceSets.getByName("main").assets.srcDir(assets.get().asFile)
tasks.named("preBuild") { dependsOn(packageExamples) }
tasks.withType<Test>().configureEach {
    dependsOn(packageExamples)
    inputs.dir(assets)
    systemProperty("shell.examples", assets.get().asFile.absolutePath)
}

dependencies {
    implementation(libs.miuix.icons)
    implementation(project(":bridges:chaoxing"))
    implementation(project(":bridges:sdju"))
    implementation(project(":platform:runtime"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:network"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
}
