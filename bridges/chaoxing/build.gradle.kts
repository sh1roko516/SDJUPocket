plugins {
    id("sdjupocket.android.library")
    id("sdjupocket.android.compose")
}

android {
    namespace = "com.sh1roko.sdjupocket.bridges.chaoxing"
}

// Both applications run the same reviewed browser code in their own UID. Never include
// the old application's session store, repositories, manifest or other source files.
val sharedLogin = tasks.register<Sync>("collectStudyBrowser") {
    from(rootProject.file("app/src/main/java/com/sh1roko/sdjupocket/data")) {
        include("local/StudyCredentials.kt", "remote/WebViewComponents.kt",
            "remote/study/StudyLogin.kt", "remote/study/StudyLoginPage.kt", "remote/study/StudyLoginService.kt")
    }
    into(layout.buildDirectory.dir("generated/studyBrowser"))
}
kotlin.sourceSets.named("main") { kotlin.srcDir(sharedLogin) }

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:storage"))
    implementation(project(":core:network"))
    implementation(project(":core:designsystem"))
    implementation(project(":adapters:chaoxing"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.webkit)
    testImplementation(libs.json.test)
}
