pluginManagement {
    includeBuild("build-logic")
    repositories {
        // 国内镜像优先（repo1.maven.org 在本环境不可用）
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

rootProject.name = "SDJUPocket"
include(":app", ":shell", ":bridges:chaoxing", ":bridges:sdju")
include(":adapters:sdju-seats", ":adapters:sdju-map")
include(":adapters:sdju-notice", ":adapters:sdju-schedule", ":adapters:sdju-academic")
include(":adapters:sdju-electricity", ":adapters:sdju-card", ":adapters:sdju-epay")
include(":adapters:chaoxing", ":adapters:taobao")
include(":platform:api", ":platform:runtime")
include(":contracts:notice", ":contracts:schedule", ":contracts:academic", ":contracts:study", ":contracts:station")
include(":contracts:electricity", ":contracts:card")
include(":contracts:seats", ":contracts:map")
include(":core:common", ":core:designsystem", ":core:network", ":core:storage")
include(":features:notice", ":features:schedule", ":features:academic", ":features:study", ":features:station")
include(":features:electricity", ":features:card")
include(":features:seats", ":features:map")
