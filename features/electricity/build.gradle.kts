plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:electricity"))
    api(project(":platform:api"))
    implementation(libs.coroutines.core)
}
