plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:card"))
    api(project(":platform:api"))
}
