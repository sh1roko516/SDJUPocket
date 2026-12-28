plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    // Android supplies org.json. JVM consumers provide it explicitly.
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
}
