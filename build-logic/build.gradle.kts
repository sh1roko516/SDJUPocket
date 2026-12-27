plugins {
    `java-gradle-plugin`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(libs.android.gradle.plugin)
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.compose.gradle.plugin)
}

gradlePlugin {
    plugins {
        fun convention(name: String, pluginId: String, type: String) {
            register(name) {
                id = "sdjupocket.$pluginId"
                implementationClass = "pocket.conventions.$type"
            }
        }
        convention("foundation", "foundation", "FoundationPlugin")
        convention("jvmLibrary", "jvm.library", "Conventions\$JvmLibrary")
        convention("androidLibrary", "android.library", "Conventions\$AndroidLibrary")
        convention("androidApplication", "android.application", "Conventions\$AndroidApplication")
        convention("androidCompose", "android.compose", "Conventions\$Compose")
    }
}
