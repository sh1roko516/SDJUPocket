plugins {
    id("sdjupocket.jvm.library")
}

dependencies {
    api(libs.okhttp)
    implementation(libs.coroutines.core)
}
