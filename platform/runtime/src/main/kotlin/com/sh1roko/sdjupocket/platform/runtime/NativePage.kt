package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.extensions.PluginJson
import com.sh1roko.sdjupocket.extensions.PluginObject

data class PageEvent(val target: String, val value: String)

data class NativePage(
    val state: String, val sections: List<PageSection>, val back: Boolean = false,
    val title: String = "", val actions: List<String> = emptyList(),
) {
    /** Validate against the last accepted frame, including the direction of a toggle. */
    fun accepts(event: PageEvent): Boolean {
        if (event.target == "@back") return back && event.value.isEmpty()
        for (section in sections) {
            val node = section.nodes.firstOrNull { it.id == event.target } ?: continue
            return when (node) {
                is PageNode.Button -> node.enabled && event.value.isEmpty()
                is PageNode.Toggle -> node.enabled && event.value == (if (node.checked) "0" else "1")
                is PageNode.Selection -> node.enabled && node.options.indices.any {
                    it != node.selected && event.value == it.toString()
                }
                is PageNode.Calendar -> (1..node.counts.size).any { event.value == it.toString() }
                is PageNode.Grid -> node.acceptsCell(event.value)
                is PageNode.Form -> node.acceptsSubmission(event.value)
                is PageNode.Pager -> when (event.value) {
                    "previous" -> node.index > 1
                    "next" -> node.index < node.count
                    "open" -> true
                    else -> false
                }
                is PageNode.Text, is PageNode.Progress, is PageNode.Record, is PageNode.Metrics -> false
            }
        }
        return false
    }
}

data class PageSection(val id: String, val title: String, val nodes: List<PageNode>)

sealed interface PageNode {
    val id: String
    val label: String
    val hint: String

    data class Text(
        override val id: String, override val label: String, override val hint: String = "",
    ) : PageNode

    data class Button(
        override val id: String, override val label: String, override val hint: String = "",
        val enabled: Boolean = true,
    ) : PageNode

    data class Toggle(
        override val id: String, override val label: String, override val hint: String = "",
        val checked: Boolean, val enabled: Boolean = true,
    ) : PageNode

    data class Progress(
        override val id: String, override val label: String, override val hint: String = "",
        val value: Int,
    ) : PageNode

    data class Record(
        override val id: String, override val label: String, override val hint: String = "",
        val detail: String = "", val badge: String = "", val tone: String = "normal",
    ) : PageNode

    data class Metrics(
        override val id: String, override val label: String,
        val labels: List<String>, val values: List<String>,
    ) : PageNode {
        override val hint get() = ""
    }

    data class Pager(
        override val id: String, override val label: String, val index: Int, val count: Int,
        override val hint: String = "",
    ) : PageNode

    data class Calendar(
        override val id: String, override val label: String, val start: String, val selected: Int,
        val counts: List<String>,
    ) : PageNode {
        override val hint get() = ""
    }

    data class Grid(
        override val id: String, override val label: String, val columns: List<String>, val rows: List<String>,
        val cells: List<Cell>, val activeColumn: Int? = null, val empty: Boolean = true,
        val presentation: String = "",
    ) : PageNode {
        override val hint get() = ""

        data class Cell(
            val row: Int, val col: Int, val label: String, val hint: String = "", val span: Int = 1,
            val tone: String = "normal", val enabled: Boolean = true, val badge: String = "",
        )

        // The interior of a spanning cell is occupied, even when empty spaces are clickable.
        internal fun acceptsCell(value: String): Boolean {
            if (value.length !in 3..4) return false
            val row = value.substringBefore(',').toIntOrNull() ?: return false
            val col = value.substringAfter(',').toIntOrNull() ?: return false
            if (row !in rows.indices || col !in columns.indices || value != "$row,$col") return false
            val cell = cells.firstOrNull { it.col == col && row in it.row until it.row + it.span }
            return if (cell == null) empty else cell.enabled && row == cell.row
        }
    }

    data class Form(
        override val id: String, override val label: String, val fields: List<Field>, val submit: String,
    ) : PageNode {
        override val hint get() = ""

        data class Field(val label: String, val value: String, val max: Int) {
            fun accepts(text: String) = text.isEmpty() || validExtensionLabel(text, max)
        }

        internal fun acceptsSubmission(value: String): Boolean {
            if (!value.startsWith('[') || value.length > 1536 || value.encodeToByteArray().size > 1536) return false
            val values = try {
                val message = PluginJson("""{"values":$value}""", maxStringLength = 96).parse()
                message.only("values")
                message.list("values")
            } catch (_: IllegalArgumentException) {
                return false
            }
            return fields.size == values.size && fields.indices.all { index ->
                val text = values[index]
                text is String && fields[index].accepts(text)
            }
        }
    }

    sealed interface Selection : PageNode {
        val options: List<String>
        val selected: Int
        val enabled: Boolean
    }

    data class Menu(
        override val id: String, override val label: String, override val hint: String = "",
        override val options: List<String>, override val selected: Int, override val enabled: Boolean = true,
    ) : Selection

    data class Choice(
        override val id: String, override val label: String, override val hint: String = "",
        override val options: List<String>, override val selected: Int, override val enabled: Boolean = true,
    ) : Selection

    data class Tabs(
        override val id: String, override val label: String, override val hint: String = "",
        override val options: List<String>, override val selected: Int, override val enabled: Boolean = true,
    ) : Selection
}

/** The bridge bounds the wire size before parsing. No partial mutation is visible on rejection. */
object NativePageCodec {
    private const val MAX_NODES = 96
    private const val MAX_GRID_SLOTS = 128
    private val identifier = Regex("[a-z][a-z0-9_-]{0,31}")

    fun apply(previous: NativePage?, message: PluginObject): NativePage {
        val state = message.string("state")
        require(state.length <= 2048 && state.encodeToByteArray().size <= 2048)
        // State may be opaque JSON with surrounding spaces. Reject malformed or invisible control text.
        require(state.codePoints().noneMatch {
            when (Character.getType(it)) {
                Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
                Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt() -> true
                else -> false
            }
        })
        val operation = message.string("op")
        val sections = when (operation) {
            "render" -> render(previous, message)
            "patch" -> patch(requireNotNull(previous), message)
            else -> throw IllegalArgumentException("不支持的页面操作")
        }
        val back = if (operation == "patch") requireNotNull(previous).back else "back" in message
        if ("back" in message) require(message.int("back") == 1)
        // Count implicit slots too, and validate the complete result after each patch.
        var slots = 0
        for (section in sections) for (node in section.nodes) if (node is PageNode.Grid) {
            slots += node.rows.size * node.columns.size
            require(slots <= MAX_GRID_SLOTS)
        }
        // Titles and toolbar bindings survive patches. Recheck the actual nodes on every frame.
        val title = if (operation == "patch") requireNotNull(previous).title else
            if ("title" in message) message.string("title").also { require(validExtensionLabel(it, 24)) } else ""
        val actions = if (operation == "patch") requireNotNull(previous).actions else
            if ("actions" in message) message.labels("actions", 1..2, 32) else emptyList()
        require(actions.distinct().size == actions.size)
        for (id in actions) {
            val node = sections.asSequence().flatMap { it.nodes.asSequence() }.find { it.id == id }
            require(node is PageNode.Button && node.label.length <= 6 ||
                node is PageNode.Menu && actions.size == 1 && node.label.length <= 12)
        }
        if (previous != null && sections == previous.sections) {
            if (state == previous.state && back == previous.back && title == previous.title && actions == previous.actions) return previous
            return previous.copy(state = state, back = back, title = title, actions = actions)
        }
        return NativePage(state, sections, back, title, actions)
    }

    private fun render(previous: NativePage?, message: PluginObject): List<PageSection> {
        message.only("op", "state", "sections", "back", "title", "actions")
        val sections = message.list("sections")
        require(sections.size in 1..32)
        val seen = mutableSetOf<String>()
        val oldSections = previous?.sections.orEmpty().associateBy { it.id }
        val oldNodes = oldSections.values.flatMap { it.nodes }.associateBy { it.id }
        var count = 0
        return sections.map { section ->
            require(section is PluginObject)
            section.only("id", "title", "nodes")
            val id = section.id()
            require(seen.add(id))
            val title = section.string("title")
            require(title.isEmpty() || validExtensionLabel(title, 40))
            val items = section.list("nodes")
            count += items.size
            require(items.size in 1..16 && count <= MAX_NODES)
            val nodes = items.map { item ->
                val node = parseNode(item)
                require(seen.add(node.id))
                oldNodes[node.id]?.takeIf { it == node } ?: node
            }
            oldSections[id]?.takeIf { it.title == title && it.nodes == nodes } ?: PageSection(id, title, nodes)
        }
    }

    private fun patch(previous: NativePage, message: PluginObject): List<PageSection> {
        message.only("op", "state", "changes")
        val changes = message.list("changes")
        require(changes.size in 1..MAX_NODES)
        val pending = mutableMapOf<String, PageNode>()
        for (item in changes) {
            val node = parseNode(item)
            require(pending.put(node.id, node) == null)
        }
        val sections = previous.sections.map { section ->
            var updated: MutableList<PageNode>? = null
            section.nodes.forEachIndexed { index, old ->
                val node = pending.remove(old.id) ?: return@forEachIndexed
                require(node.javaClass == old.javaClass)
                if (node != old) {
                    val nodes = updated ?: section.nodes.toMutableList().also { updated = it }
                    nodes[index] = node
                }
            }
            updated?.let { section.copy(nodes = it) } ?: section
        }
        require(pending.isEmpty()) { "页面更新引用了不存在的节点" }
        return sections
    }

    private fun PluginObject.id() = string("id").also { require(identifier.matches(it)) }

    private fun PluginObject.flag(key: String) = int(key).also { require(it in 0..1) } == 1

    private fun PluginObject.optionalLabel(key: String, limit: Int): String {
        if (key !in this) return ""
        return string(key).also { require(it.isEmpty() || validExtensionLabel(it, limit)) }
    }

    private fun PluginObject.labels(key: String, count: IntRange, limit: Int, allowEmpty: Boolean = false): List<String> {
        val values = list(key)
        require(values.size in count)
        return values.map {
            require(it is String && ((allowEmpty && it.isEmpty()) || validExtensionLabel(it, limit)))
            it
        }
    }

    private fun grid(id: String, label: String, item: PluginObject): PageNode.Grid {
        item.only("id", "type", "label", "columns", "rows", "cells", "activeColumn", "empty", "presentation")
        val presentation = if ("presentation" in item) item.string("presentation").also { require(it == "timetable") } else ""
        val columns = item.labels("columns", 1..7, 16, allowEmpty = true)
        val rows = item.labels("rows", 1..16, 16, allowEmpty = true)
        val active = if ("activeColumn" in item) item.int("activeColumn").also { require(it in columns.indices) } else null
        val occupied = BooleanArray(columns.size * rows.size)
        val cells = item.list("cells")
        require(cells.size <= occupied.size)
        val parsed = cells.map { cell ->
            require(cell is PluginObject)
            cell.only("row", "col", "label", "hint", "span", "tone", "enabled", "badge")
            val row = cell.int("row")
            val col = cell.int("col")
            val span = if ("span" in cell) cell.int("span") else 1
            require(row in rows.indices && col in columns.indices && span in 1..rows.size - row)
            for (line in row until row + span) {
                val index = line * columns.size + col
                require(!occupied[index])
                occupied[index] = true
            }
            val name = cell.string("label")
            require(name.isEmpty() || validExtensionLabel(name, 80))
            val tone = if ("tone" in cell) cell.string("tone") else "normal"
            require(tone == "normal" || tone == "accent" || tone == "urgent")
            PageNode.Grid.Cell(row, col, name, cell.optionalLabel("hint", 80), span, tone,
                "enabled" !in cell || cell.flag("enabled"), cell.optionalLabel("badge", 16))
        }
        return PageNode.Grid(id, label, columns, rows, parsed, active, "empty" !in item || item.flag("empty"), presentation)
    }

    private fun form(id: String, label: String, item: PluginObject): PageNode.Form {
        item.only("id", "type", "label", "fields", "submit")
        val fields = item.list("fields")
        require(fields.size in 1..8)
        val submit = item.string("submit")
        require(validExtensionLabel(submit, 24))
        val parsed = fields.map { field ->
            require(field is PluginObject)
            field.only("label", "value", "max")
            val result = PageNode.Form.Field(field.string("label"), field.string("value"), field.int("max"))
            require(validExtensionLabel(result.label, 24) && result.max in 1..96 && result.accepts(result.value))
            result
        }
        return PageNode.Form(id, label, parsed, submit)
    }

    private val packedWeek = Regex("""(?:0|[1-9][0-9]?)(?:,(?:0|[1-9][0-9]?)){6}""")

    private fun calendar(id: String, label: String, item: PluginObject): PageNode.Calendar {
        item.only("id", "type", "label", "start", "selected", "counts")
        val start = item.string("start")
        require(start.length == 10)
        val monday = try {
            java.time.LocalDate.parse(start)
        } catch (_: java.time.DateTimeException) {
            throw IllegalArgumentException("日期无效")
        }
        require(monday.year > 0 && monday.dayOfWeek == java.time.DayOfWeek.MONDAY)
        val counts = item.labels("counts", 1..30, 20, allowEmpty = true)
        require(counts.all { it.isEmpty() || packedWeek.matches(it) })
        val selected = item.int("selected")
        require(selected in 1..counts.size)
        return PageNode.Calendar(id, label, start, selected, counts)
    }

    private fun parseNode(item: Any?): PageNode {
        require(item is PluginObject)
        val id = item.id()
        val type = item.string("type")
        val label = item.string("label")
        require(validExtensionLabel(label, if (type == "record") 256 else 64))
        val hint = item.optionalLabel("hint", if (type == "record") 256 else 160)
        val enabled = "enabled" !in item || item.flag("enabled")
        return when (type) {
            "calendar" -> calendar(id, label, item)
            "grid" -> grid(id, label, item)
            "form" -> form(id, label, item)
            "pager" -> {
                item.only("id", "type", "label", "index", "count", "hint")
                val index = item.int("index")
                val count = item.int("count")
                require(count in 1..30 && index in 1..count)
                PageNode.Pager(id, label, index, count, hint)
            }
            "text" -> {
                item.only("id", "type", "label", "hint")
                PageNode.Text(id, label, hint)
            }
            "button" -> {
                item.only("id", "type", "label", "hint", "enabled")
                PageNode.Button(id, label, hint, enabled)
            }
            "toggle" -> {
                item.only("id", "type", "label", "hint", "checked", "enabled")
                PageNode.Toggle(id, label, hint, item.flag("checked"), enabled)
            }
            "progress" -> {
                item.only("id", "type", "label", "hint", "value")
                val value = item.int("value")
                require(value in 0..100)
                PageNode.Progress(id, label, hint, value)
            }
            "record" -> {
                item.only("id", "type", "label", "hint", "detail", "badge", "tone")
                val tone = if ("tone" in item) item.string("tone") else "normal"
                require(tone == "normal" || tone == "urgent")
                PageNode.Record(id, label, hint, item.optionalLabel("detail", 256), item.optionalLabel("badge", 256), tone)
            }
            "metrics" -> {
                item.only("id", "type", "label", "labels", "values")
                val labels = item.labels("labels", 2..3, 16)
                val values = item.labels("values", labels.size..labels.size, 24)
                PageNode.Metrics(id, label, labels, values)
            }
            "choice", "tabs", "menu" -> {
                item.only("id", "type", "label", "hint", "options", "selected", "enabled")
                val options = if (type == "menu") item.labels("options", 1..20, 48) else item.labels("options", 2..4, 16)
                val selected = item.int("selected")
                require(options.distinct().size == options.size && selected in options.indices)
                if (type == "menu") PageNode.Menu(id, label, hint, options, selected, enabled)
                else if (type == "tabs") PageNode.Tabs(id, label, hint, options, selected, enabled)
                else PageNode.Choice(id, label, hint, options, selected, enabled)
            }
            else -> throw IllegalArgumentException("不支持的页面控件")
        }
    }
}
