plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":platform:api"))
    implementation(libs.coroutines.core)
}
