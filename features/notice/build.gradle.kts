plugins {
    id("sdjupocket.android.library")
    id("sdjupocket.android.compose")
}

android {
    namespace = "com.sh1roko.sdjupocket.features.notice"
}

dependencies {
    api(project(":contracts:notice"))
    api(project(":platform:api"))
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.miuix.icons)
    implementation(libs.miuix.preference)
    implementation(libs.coroutines.core)
}
