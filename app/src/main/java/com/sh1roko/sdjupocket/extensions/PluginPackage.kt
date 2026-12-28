package com.sh1roko.sdjupocket.extensions

/** Source is an author-supplied label. The digest identifies these exact bytes, not their publisher. */
internal data class PluginPackage(
    val id: String,
    val name: String,
    val version: String,
    val source: String,
    val permissions: Set<String>,
    val cards: List<PluginCard>,
    val sha256: String,
    val apiMin: Int = 1,
    val apiMax: Int = 1,
)

internal data class PluginCard(val id: String, val title: String, val root: PluginNode)

/** No caller-supplied expressions, URLs or method names survive decoding. */
internal sealed interface PluginNode {
    data class Title(val text: String) : PluginNode
    data class Text(val text: String) : PluginNode
    data class Status(val text: String) : PluginNode
    data class Group(val children: List<PluginNode>) : PluginNode
    data class Items(val children: List<PluginNode>) : PluginNode
    data class Progress(val text: String, val percent: Int) : PluginNode
    data class Button(val text: String) : PluginNode
    data object NextExam : PluginNode
    data object NextCourse : PluginNode
}
