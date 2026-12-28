plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:schedule"))
    api(project(":platform:api"))
    testImplementation(libs.coroutines.core)
}
