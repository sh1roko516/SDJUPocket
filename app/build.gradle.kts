import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.sh1roko.sdjupocket"
    // Miuix 0.9.4 依赖 androidx.compose 1.12.0，其 aar-metadata 要求 minCompileSdk=37
    compileSdk = 37

    defaultConfig {
        applicationId = "com.sh1roko.sdjupocket"
        minSdk = 26
        targetSdk = 36
        versionCode = 6
        versionName = "0.1.5"
    }

    buildTypes {
        debug {
            // 包名保持 com.sh1roko.sdjupocket，不加后缀，便于统一用 adb 启动/安装
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.nio)
    implementation(libs.jsoup)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigationevent.compose)

    // Miuix：Compose Multiplatform 组件库；Android 变体会解析到 androidx.compose 1.12.0
    implementation(libs.miuix.ui)
    implementation(libs.miuix.nav)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons)
    implementation(libs.miuix.blur)
    implementation(libs.material.color.utilities)

    // MVVM
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // 网络：CAS 登录 + mportal 会话
    implementation(libs.okhttp)

    // 二维码
    implementation(libs.zxing.core)

    // LSPosed / libxposed API 102（仅编译期依赖，运行时由 LSPosed 框架注入）
    compileOnly("io.github.libxposed:api:102.0.0")

    testImplementation(libs.junit)
    testImplementation(libs.json.test)
}
