plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(project(":contracts:study"))
    implementation(project(":core:common"))
    implementation(libs.coroutines.core)
    implementation(libs.jsoup)
    implementation(libs.okhttp)
    // Android supplies org.json. The desktop test runner needs a separate implementation.
    compileOnly(libs.json.test)
    testImplementation(libs.json.test)
}
