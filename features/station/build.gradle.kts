plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:station"))
    api(project(":platform:api"))
}
