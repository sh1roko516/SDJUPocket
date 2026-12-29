plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:seats"))
    api(project(":contracts:map"))
    implementation(libs.okhttp)
    // The Android framework provides org.json at runtime.
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
}
