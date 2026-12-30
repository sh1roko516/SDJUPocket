plugins {
    id("sdjupocket.android.application")
    id("sdjupocket.android.compose")
}

// Explicit, local compatibility check against the SDK's reviewed Harbor starter.
// Neither the example nor its test source set belongs on the application's classpath.
providers.gradleProperty("harborAdapterJar").orNull?.let { path ->
    val jar = rootProject.file(path)
    require(jar.isFile && jar.extension == "jar") { "harborAdapterJar must point to the built Harbor example JAR" }
    android.sourceSets.getByName("test").java.srcDir("src/harborTest/java")
    dependencies.add("testImplementation", files(jar))
}

// Exercise the actual component without shipping it or making a sibling checkout mandatory.
for (property in listOf("officialWeekPackage", "officialExamPackage")) {
    val path = providers.gradleProperty(property).orNull ?: continue
    val asset = rootProject.file(path)
    require(asset.isFile && asset.extension == "sdplugin" && asset.length() in 1L..4_194_304L) {
        "$property must point to a built .sdplugin"
    }
    tasks.withType<Test>().configureEach {
        inputs.file(asset)
        systemProperty(property, asset.absolutePath)
    }
}

// Only the reviewed SDK examples ship. The signed recovery pair lives in assets/official-components.
val pluginExamples = mapOf(
    "quick-note" to "note",
    "next-course" to "next",
    "assignment-focus" to "focus",
    "week-schedule" to "week",
).map { (template, view) ->
    tasks.register<Zip>("bundlePlugin" + template.split('-').joinToString("") { it.replaceFirstChar(Char::uppercase) }) {
        from(rootProject.file("vendor/sdk/examples/$template")) { include("manifest.json", "views/$view.json") }
        destinationDirectory.set(layout.buildDirectory.dir("plugin-examples/$template"))
        archiveFileName.set("$template.sdplugin")
        entryCompression = ZipEntryCompression.STORED
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}

// The current legacy Android source sets take plain paths. Wire the generator once for all variants.
val exampleAssets = layout.buildDirectory.dir("generated/plugin-assets").get().asFile
val preparePluginExamples = tasks.register<Sync>("preparePluginExamples") {
    from(pluginExamples) { into("plugin-examples") }
    into(exampleAssets)
}
tasks.named("preBuild") { dependsOn(preparePluginExamples) }

android {
    namespace = "com.sh1roko.sdjupocket"

    sourceSets.getByName("main").assets.srcDir(exampleAssets)
    sourceSets.getByName("test").resources.srcDirs(
        rootProject.file("vendor/sdk/compat"), exampleAssets, "src/main/assets/official-components",
    )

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
    implementation(project(":contracts:notice"))
    implementation(project(":contracts:study"))
    implementation(project(":contracts:station"))
    implementation(project(":contracts:electricity"))
    implementation(project(":contracts:card"))
    implementation(project(":contracts:seats"))
    implementation(project(":contracts:map"))
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:network"))
    implementation(project(":core:storage"))
    implementation(project(":features:notice"))
    implementation(project(":features:schedule"))
    implementation(project(":features:study"))
    implementation(project(":features:station"))
    implementation(project(":features:electricity"))
    implementation(project(":features:card"))
    implementation(project(":features:seats"))
    implementation(project(":features:map"))
    implementation(project(":features:academic"))
    implementation(project(":adapters:sdju-seats"))
    implementation(project(":adapters:sdju-map"))
    implementation(project(":adapters:sdju-notice"))
    implementation(project(":adapters:sdju-schedule"))
    implementation(project(":adapters:sdju-academic"))
    implementation(project(":adapters:sdju-electricity"))
    implementation(project(":adapters:sdju-card"))
    implementation(project(":adapters:sdju-epay"))
    implementation(project(":adapters:chaoxing"))
    implementation(project(":adapters:taobao"))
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
