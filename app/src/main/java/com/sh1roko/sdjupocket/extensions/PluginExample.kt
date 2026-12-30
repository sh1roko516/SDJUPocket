package com.sh1roko.sdjupocket.extensions

/**
 * Only APK assets enter this path. An ID, a name or an author-supplied source on a file picked by
 * the user never makes that file a bundled sample. Installation still uses the local store.
 */
internal enum class PluginExample(
    template: String,
    val title: String,
    private val id: String,
    private val permission: String? = null,
) {
    Note("quick-note", "随身便签", "community.quicknote"),
    Course("next-course", "下一节课", "community.nextcourse", PluginCodec.COURSE_READ),
    Homework("assignment-focus", "作业便签", "community.homework", PluginCodec.ASSIGNMENTS_READ),
    Week("week-schedule", "本周课表", "community.week", PluginCodec.WEEK_READ);

    val path = "plugin-examples/$template.sdplugin"

    fun preview(bytes: ByteArray): PluginPackage = PluginCodec.parse(bytes).also { pkg ->
        require(pkg.id == id && pkg.name == title && pkg.permissions == setOfNotNull(permission)) {
            "示例与说明不一致，已取消安装。"
        }
    }
}
