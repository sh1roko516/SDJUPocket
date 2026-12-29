plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:seats"))
    api(project(":platform:api"))
    implementation(libs.coroutines.core)
}
