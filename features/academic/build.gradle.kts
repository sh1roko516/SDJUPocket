plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:academic"))
    api(project(":platform:api"))
    implementation(libs.coroutines.core)
}
