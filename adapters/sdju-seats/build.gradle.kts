plugins {
    id("sdjupocket.jvm.library")
}

apply(from = rootProject.file("gradle/sdju-adapter.gradle.kts"))

dependencies {
    api(project(":contracts:seats"))
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
    testImplementation(libs.coroutines.core)
}
