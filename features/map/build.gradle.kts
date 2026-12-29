plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:map"))
    api(project(":platform:api"))
    implementation(libs.coroutines.core)
}
