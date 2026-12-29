plugins {
    id("sdjupocket.jvm.library")
}

apply(from = rootProject.file("gradle/sdju-adapter.gradle.kts"))

dependencies {
    api(project(":contracts:card"))
    api(project(":adapters:sdju-epay"))
    implementation(libs.coroutines.core)
}
