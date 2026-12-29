plugins {
    id("sdjupocket.jvm.library")
}

apply(from = rootProject.file("gradle/sdju-adapter.gradle.kts"))

dependencies {
    api(project(":contracts:academic"))
    implementation(project(":core:common"))
    implementation(libs.coroutines.core)
    implementation(libs.jsoup)
    implementation(libs.okhttp)
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
}
