plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:academic"))
    implementation(libs.coroutines.core)
    implementation(libs.jsoup)
    implementation(libs.okhttp)
    // The Android framework provides org.json at runtime.
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
}
