plugins {
    id("sdjupocket.jvm.library")
}

apply(from = rootProject.file("gradle/sdju-adapter.gradle.kts"))

dependencies {
    api(project(":contracts:map"))
    implementation(project(":core:common"))
    implementation(libs.okhttp)
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
    testImplementation(libs.coroutines.core)
}
