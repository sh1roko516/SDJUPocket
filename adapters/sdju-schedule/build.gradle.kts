plugins {
    id("sdjupocket.jvm.library")
}

apply(from = rootProject.file("gradle/sdju-adapter.gradle.kts"))

dependencies {
    api(project(":contracts:schedule"))
    implementation(project(":core:common"))
    testImplementation(libs.coroutines.core)
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
}
