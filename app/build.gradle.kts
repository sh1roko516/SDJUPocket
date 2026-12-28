plugins {
    id("sdjupocket.android.application")
    id("sdjupocket.android.compose")
}

android {
    namespace = "com.sh1roko.sdjupocket"

    sourceSets.getByName("test").resources.srcDir(rootProject.file("sdk/compat"))

    defaultConfig {
        applicationId = "com.sh1roko.sdjupocket"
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

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":contracts:schedule"))
    implementation(project(":contracts:academic"))
    implementation(project(":contracts:study"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:network"))
    implementation(project(":core:storage"))
    implementation(project(":features:notice"))
    implementation(project(":features:schedule"))
    implementation(project(":features:study"))
    implementation(project(":features:academic"))
    implementation(project(":platform:runtime"))

    implementation(libs.jsoup)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    // Miuix：Compose Multiplatform 组件库；Android 变体会解析到 androidx.compose 1.12.0
    implementation(libs.miuix.ui)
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

    testImplementation(libs.json.test)
}
