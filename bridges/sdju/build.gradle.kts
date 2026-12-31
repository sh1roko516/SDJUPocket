plugins {
    id("sdjupocket.android.library")
}

android {
    namespace = "com.sh1roko.sdjupocket.bridges.sdju"
}

// Share the reviewed CAS and schedule clients. Never depend on the legacy app database,
// its repositories, network stack or its Android account and preference stores.
val collectClients = tasks.register<Sync>("collectJwglClients") {
    from(rootProject.file("app/src/main/java/com/sh1roko/sdjupocket/data")) {
        include("remote/UserAgent.kt", "remote/cas/CasClient.kt", "remote/cas/JsbnRsa.kt",
            "remote/jwgl/JwglClient.kt", "model/Models.kt", "model/ScheduleLoadResult.kt")
    }
    into(layout.buildDirectory.dir("generated/jwglClients"))
}
kotlin.sourceSets.named("main") { kotlin.srcDir(collectClients) }

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:network"))
    implementation(project(":core:storage"))
    implementation(project(":contracts:academic"))
    implementation(project(":adapters:sdju-academic"))
    implementation(project(":adapters:sdju-schedule"))
    implementation(libs.coroutines.core)
    testImplementation(libs.json.test)
}
