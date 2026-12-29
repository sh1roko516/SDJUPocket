plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:academic"))
    api(project(":contracts:notice"))
    api(project(":contracts:schedule"))
    api(project(":contracts:electricity"))
    api(project(":contracts:card"))
    api(project(":contracts:seats"))
    api(project(":contracts:map"))
    implementation(project(":core:common"))
    implementation(libs.coroutines.core)
    implementation(libs.jsoup)
    implementation(libs.okhttp)
    // The Android framework provides org.json at runtime.
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
}
