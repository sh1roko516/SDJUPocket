plugins {
    id("sdjupocket.android.library")
    id("sdjupocket.android.compose")
}

android {
    namespace = "com.sh1roko.sdjupocket.core.designsystem"
}

dependencies {
    api(libs.miuix.ui)
    implementation(libs.miuix.icons)
    implementation(libs.androidx.lifecycle.runtime.ktx)
}
