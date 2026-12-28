plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:study"))
    api(project(":platform:api"))
    implementation(libs.coroutines.core)
}
