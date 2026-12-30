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
    val pages: List<PluginPageSpec> = emptyList(),
    val tableMappings: List<TableMapping> = emptyList(),
)

/** Header suggestions only. Never evaluated as code, and never given a file or a row. */
internal data class TableMapping(val target: String, val title: String, val columns: Map<String, String>)

internal data class PluginCard(
    val id: String,
    val title: String,
    val root: PluginNode,
    val settings: PluginSettings? = null,
)

/** Keys and references are fully qualified at import. Views never name a host route. */
internal data class PluginPageSpec(val id: String, val title: String, val cardIds: List<String>)

/** No caller-supplied expressions, URLs or method names survive decoding. */
internal sealed interface PluginNode {
    data class Title(val text: String) : PluginNode
    data class Text(val text: String) : PluginNode
    data class Status(val text: String) : PluginNode
    data class Group(val children: List<PluginNode>) : PluginNode
    data class Items(val children: List<PluginNode>) : PluginNode
    data class Progress(val text: String, val percent: Int) : PluginNode
    data class Button(val text: String) : PluginNode
    data class OpenPage(val page: PluginPageSpec) : PluginNode
    data class IfSetting(val field: String, val expected: String, val children: List<PluginNode>) : PluginNode
    data class SettingText(val field: String) : PluginNode
    /** The host always owns exam selection, title, time, visibility controls and navigation. */
    data class ExamSummary(
        val details: List<List<String>> = listOf(listOf("place", "seat"), listOf("type", "count")),
    ) : PluginNode {
        init {
            require(details.all { it.isNotEmpty() } && details.sumOf { it.size } == 4 &&
                details.flatten().toSet() == setOf("place", "seat", "type", "count")) {
                "考试摘要的地点、座位、类型和总数必须各出现一次"
            }
        }
    }
    data object NextExam : PluginNode
    data object NextCourse : PluginNode
    data object NextAssignment : PluginNode
    data object ScheduleWeek : PluginNode
}
