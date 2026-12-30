plugins {
    id("sdjupocket.android.application")
    id("sdjupocket.android.compose")
}

android {
    namespace = "com.sh1roko.sdjupocket.dev"
    buildFeatures { buildConfig = true }
    defaultConfig {
        applicationId = "com.sh1roko.sdjupocket.dev"
        targetSdk = 36
        versionCode = 35
        versionName = "1.0.0-dev.35"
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
    "demo.chaoxing", "demo.study-page", "demo.course-selection", "school.sdju",
    "demo.tasks", "demo.campus", "demo.personal",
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
    implementation(project(":platform:runtime"))
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
}
