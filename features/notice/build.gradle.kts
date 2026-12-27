plugins {
    id("sdjupocket.android.library")
    id("sdjupocket.android.compose")
}

android {
    namespace = "com.sh1roko.sdjupocket.features.notice"
}

dependencies {
    api(project(":contracts:notice"))
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.miuix.preference)
    implementation(libs.coroutines.core)
}
