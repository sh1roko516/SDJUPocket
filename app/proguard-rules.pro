# 口袋电机 - ProGuard/R8 规则
# 保留行号信息，便于线上崩溃还原
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Kotlin 元数据
-keep class kotlin.Metadata { *; }

# Compose / Miuix 运行期依赖反射的场景较少，保留 Compose runtime 注解
-dontwarn androidx.compose.**
-dontwarn top.yukonga.miuix.**
