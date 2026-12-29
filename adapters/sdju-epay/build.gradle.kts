plugins {
    id("sdjupocket.jvm.library")
}

apply(from = rootProject.file("gradle/sdju-adapter.gradle.kts"))

dependencies {
    implementation(project(":core:common"))
    implementation(libs.jsoup)
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
}
