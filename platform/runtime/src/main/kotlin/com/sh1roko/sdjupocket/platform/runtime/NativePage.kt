package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.extensions.PluginObject

data class PageEvent(val target: String, val value: String)

data class NativePage(val state: String, val sections: List<PageSection>) {
    /** Validate against the last accepted frame, including the direction of a toggle. */
    fun accepts(event: PageEvent): Boolean {
        for (section in sections) {
            val node = section.nodes.firstOrNull { it.id == event.target } ?: continue
            return when (node) {
                is PageNode.Button -> node.enabled && event.value.isEmpty()
                is PageNode.Toggle -> node.enabled && event.value == (if (node.checked) "0" else "1")
                is PageNode.Selection -> node.enabled && node.options.indices.any {
                    it != node.selected && event.value == it.toString()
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

    sealed interface Selection : PageNode {
        val options: List<String>
        val selected: Int
        val enabled: Boolean
    }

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
        val sections = when (message.string("op")) {
            "render" -> render(previous, message)
            "patch" -> patch(requireNotNull(previous), message)
            else -> throw IllegalArgumentException("不支持的页面操作")
        }
        if (previous != null && sections == previous.sections) {
            return if (state == previous.state) previous else previous.copy(state = state)
        }
        return NativePage(state, sections)
    }

    private fun render(previous: NativePage?, message: PluginObject): List<PageSection> {
        message.only("op", "state", "sections")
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

    private fun PluginObject.labels(key: String, count: IntRange, limit: Int): List<String> {
        val values = list(key)
        require(values.size in count)
        return values.map {
            require(it is String && validExtensionLabel(it, limit))
            it
        }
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
            "choice", "tabs" -> {
                item.only("id", "type", "label", "hint", "options", "selected", "enabled")
                val options = item.labels("options", 2..4, 16)
                val selected = item.int("selected")
                require(options.distinct().size == options.size && selected in options.indices)
                if (type == "tabs") PageNode.Tabs(id, label, hint, options, selected, enabled)
                else PageNode.Choice(id, label, hint, options, selected, enabled)
            }
            else -> throw IllegalArgumentException("不支持的页面控件")
        }
    }
}
