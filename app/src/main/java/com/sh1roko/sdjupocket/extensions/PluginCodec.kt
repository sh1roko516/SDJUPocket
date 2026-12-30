package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.platform.api.Version
import com.sh1roko.sdjupocket.platform.api.VersionRange
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest

/** Offline APIs 1–8. Decoding makes no account, network or filesystem calls. */
internal object PluginCodec {
    const val MAX_ARCHIVE_BYTES = 4 * 1024 * 1024
    const val EXAMS_READ = "academic.exams.read"
    const val COURSE_READ = "schedule.next.read"
    const val ASSIGNMENTS_READ = "study.assignments.read"
    const val WEEK_READ = "schedule.week.read"
    const val EXAM_SUMMARY_READ = "academic.exams.summary.read"
    const val API = 8

    fun compatible(min: Int, max: Int, permissions: Set<String>): Boolean =
        min in 1..API && max >= min && permissions.all { permission ->
            PluginCapability.forPermission(permission)?.let { min >= it.minApi } == true
        }

    private val pluginId = Regex("""[a-z][a-z0-9]*(\.[a-z][a-z0-9]*)+""")
    private val cardId = Regex("[a-z][a-z0-9_-]{0,47}")
    private val pageId = Regex("[a-z][a-z0-9]*(?:-[a-z0-9]+)*")
    private val sourceId = Regex("[a-z][a-z0-9._-]{0,95}")
    internal fun validSource(value: String): Boolean = sourceId.matches(value)
    private val component = Regex("0|[1-9][0-9]{0,9}")

    /** The caller owns the stream. Probe exactly one byte past the limit, even for unknown lengths. */
    fun read(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, MAX_ARCHIVE_BYTES - output.size() + 1))
            if (count == -1) return output.toByteArray()
            require(count > 0 && count <= MAX_ARCHIVE_BYTES - output.size()) { "插件包读取失败或超过 4 MiB" }
            output.write(buffer, 0, count)
        }
    }

    fun version(value: String): Version {
        val parts = value.split('.', limit = 4)
        require(parts.size == 3 && parts.all { component.matches(it) && it.toIntOrNull() != null }) {
            "插件版本号应为三段非负整数"
        }
        return Version(parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
    }

    fun parse(bytes: ByteArray): PluginPackage {
        val files = PluginArchive(bytes).files()
        val manifest = PluginJson(requireNotNull(files["manifest.json"]) { "插件缺少清单" }).parse()
        // A future format may add unknown fields. Direct users to a compatible app before
        // validating the current schema, without interpreting any future declarations.
        val api = manifest.obj("api")
        val min = api.int("min")
        val max = api.int("max")
        require(min >= 1 && max >= min) { "插件的 API 版本范围无效，请向作者索取修正后的插件包。" }
        require(min <= API) {
            "此插件最低需要 API $min，当前应用支持 API 1–$API。请升级口袋电机或选择兼容版本的插件包。"
        }
        api.only("min", "max")
        manifest.only("id", "name", "source", "version", "api", "kind", "requires", "permissions",
            "network", "resources", "cards", "pages", "tableMappings")
        val id = manifest.string("id")
        require(id.length <= 96 && pluginId.matches(id) && !id.startsWith("host.") && !id.startsWith("official.")) {
            "插件标识无效或属于宿主保留名称"
        }
        val name = if ("name" in manifest) label(manifest.string("name"), 64) else id
        val source = if ("source" in manifest) manifest.string("source") else "local"
        require(validSource(source)) { "插件来源标识无效" }
        val release = manifest.string("version")
        version(release)
        require(manifest.string("kind") == "declarative") { "仅支持声明式插件，脚本已关闭" }
        require(manifest.list("network").isEmpty()) { "离线插件不能声明联网目标" }
        val permissions = permissions(manifest)
        require(compatible(min, max, permissions)) { "插件声明的 API 版本与所需权限不匹配，请联系插件作者。" }

        val resources = mutableMapOf<String, String>()
        if ("resources" in manifest) {
            for (path in manifest.list("resources")) {
                require(path is String && PluginArchive.resourcePath.matches(path) && path !in resources) {
                    "插件的文本资源声明无效或重复"
                }
                val text = requireNotNull(files[path]) { "插件缺少已声明的文本资源" }
                resources[path] = label(text.removeSuffix("\n").removeSuffix("\r"), 512)
            }
        }
        val pages = pages(manifest, min, id)
        val views = Views(resources, permissions, pages)
        val pageCards = pages.values.flatMapTo(mutableSetOf()) { it.cardIds }
        val expected = mutableSetOf("manifest.json").apply { addAll(resources.keys) }
        val ids = mutableSetOf<String>()
        val cards = manifest.list("cards")
        val mappings = tableMappings(manifest, min)
        require(cards.size <= 8 && (cards.isNotEmpty() || mappings.isNotEmpty())) { "请提供表格模板或 1 至 8 张卡片" }
        val contributions = cards.map { item ->
            require(item is PluginObject) { "插件卡片声明无效" }
            item.only("id", "title", "view", "settings")
            val local = item.string("id")
            require(cardId.matches(local) && ids.add(local)) { "插件卡片标识无效或重复" }
            val title = if ("title" in item) label(item.string("title"), 64) else name
            val path = item.string("view")
            require(PluginArchive.viewPath.matches(path)) { "插件视图路径无效" }
            expected += path
            val view = requireNotNull(files[path]) { "插件缺少已声明的视图" }
            val key = "$id/$local"
            val settings = item.settings(min)
            val root = views.parse(view, settings, allowLinks = key !in pageCards)
            PluginCard(key, title, root, settings)
        }
        require(contributions.map { it.id }.containsAll(pageCards)) { "插件页面引用了不存在的卡片" }
        require(files.keys == expected) { "插件包含未声明的文件" }
        views.verifyUsage()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        return PluginPackage(
            id, name, release, source, permissions, contributions, digest, min, max,
            pages.values.toList(), mappings,
        )
    }

    private fun tableMappings(manifest: PluginObject, min: Int): List<TableMapping> {
        if ("tableMappings" !in manifest) return emptyList()
        val items = manifest.list("tableMappings")
        require(min >= 8 && items.size in 1..4) { "表格模板需要 API 8，每个扩展支持 1 至 4 个模板" }
        val names = mutableSetOf<Pair<String, String>>()
        fun text(value: String) = label(value, 40).also {
            require(it == it.trim(' ')) { "模板标题和列名首尾不能含空格" }
        }
        return items.map { item ->
            require(item is PluginObject) { "表格模板格式无效" }
            item.only("target", "title", "columns")
            val target = item.string("target")
            val title = text(item.string("title"))
            require(names.add(target to title)) { "同类模板标题重复" }
            val required = listOf("name", "date", "start", "end")
            val optional = when (target) {
                "schedule" -> listOf("place")
                "exams" -> listOf("place", "type", "seat")
                else -> throw IllegalArgumentException("未知的表格用途")
            }
            val columns = item.obj("columns")
            columns.only(*(required + optional).toTypedArray())
            val labels = (required + optional.filter { it in columns }).associateWith { text(columns.string(it)) }
            require(labels.values.distinct().size == labels.size) { "模板中的列名重复" }
            TableMapping(target, title, labels)
        }
    }

    private fun pages(manifest: PluginObject, minApi: Int, owner: String): Map<String, PluginPageSpec> {
        if ("pages" !in manifest) return emptyMap()
        require(minApi >= 3) { "插件页面要求最低 API 版本为 3" }
        val items = manifest.list("pages")
        require(items.size in 1..4) { "插件可声明 1 至 4 个页面" }
        return buildMap {
            for (item in items) {
                require(item is PluginObject) { "插件页面声明无效" }
                item.only("id", "title", "cards")
                val local = item.string("id")
                // Use the existing workspace v1 action grammar so unknown pages round-trip on older hosts.
                val key = "$owner/page.$local"
                require(local.length <= 48 && pageId.matches(local) && key.length <= 96 && local !in this) {
                    "插件页面标识无效、过长或重复"
                }
                val cards = item.list("cards")
                require(cards.size in 1..8 && cards.distinct().size == cards.size) { "页面需要 1 至 8 张不同的卡片" }
                val references = cards.map { card ->
                    require(card is String && cardId.matches(card)) { "页面只能使用本插件的卡片" }
                    "$owner/$card"
                }
                put(local, PluginPageSpec(key, label(item.string("title"), 32), references))
            }
        }
    }

    private fun permissions(manifest: PluginObject): Set<String> {
        val permissions = manifest.list("permissions")
        val requires = manifest.obj("requires")
        requires.only(*PluginCapability.entries.map { it.capability }.toTypedArray())
        val declared = mutableSetOf<String>()
        for (read in PluginCapability.entries) {
            if (read.capability !in requires) continue
            val bounds = requires.string(read.capability).split(" <", limit = 2)
            require(bounds.size == 2 && bounds[0].startsWith(">=")) { "插件依赖版本范围无效" }
            val low = version(bounds[0].removePrefix(">="))
            val high = version(bounds[1])
            require(low < high && read.version in VersionRange(low, high)) { "插件依赖版本不兼容" }
            declared += read.permission
        }
        require(permissions.size == declared.size && permissions.toSet() == declared) {
            "插件依赖与权限声明不匹配或不受支持"
        }
        return declared
    }

    // Unicode 16.0 General_Category=Cf. Android, the JVM and Python otherwise disagree on
    // recently assigned characters, making a valid saved note fail after a device change.
    internal fun formatControl(code: Int): Boolean = when (code) {
        0xAD, in 0x600..0x605, 0x61C, 0x6DD, 0x70F, 0x890, 0x891, 0x8E2, 0x180E,
        in 0x200B..0x200F, in 0x202A..0x202E, in 0x2060..0x2064, in 0x2066..0x206F,
        0xFEFF, in 0xFFF9..0xFFFB, 0x110BD, 0x110CD, in 0x13430..0x1343F,
        in 0x1BCA0..0x1BCA3, in 0x1D173..0x1D17A, 0xE0001, in 0xE0020..0xE007F -> true
        else -> false
    }

    internal fun label(text: String, max: Int): String {
        require(text.length <= max && text.isNotBlank() && text.indices.none { index ->
            val ch = text[index]
            ch == '<' || ch == '>' || ch.isISOControl() ||
                formatControl(text.codePointAt(index)) ||
                ch == '\u2028' || ch == '\u2029'
        }) { "插件文案应为长度合规的单行纯文本" }
        require(text.toByteArray().toString(Charsets.UTF_8) == text) { "插件文案编码无效" }
        return text
    }

    private class Views(
        private val resources: Map<String, String>,
        private val permissions: Set<String>,
        private val pages: Map<String, PluginPageSpec>,
    ) {
        private val usedResources = mutableSetOf<String>()
        private val usedPermissions = mutableSetOf<String>()
        private val usedFields = mutableSetOf<String>()
        private var nodes = 0
        private var hasWeek = false

        fun parse(raw: String, settings: PluginSettings?, allowLinks: Boolean): PluginNode {
            nodes = 0
            hasWeek = false
            usedFields.clear()
            val root = node(PluginJson(raw).parse(), 1, allowLinks, settings)
            require(usedFields.size == (settings?.fields?.size ?: 0)) { "卡片包含未使用的设置" }
            return root
        }

        private fun field(obj: PluginObject, settings: PluginSettings?): SettingField {
            val schema = requireNotNull(settings) { "组件需要本卡片的设置声明" }
            return schema.field(obj.string("field")).also { usedFields += it.id }
        }

        fun verifyUsage() {
            require(usedPermissions == permissions) { "插件请求了未使用的权限" }
            require(usedResources == resources.keys) { "插件包含未使用的文本资源" }
        }

        private fun text(obj: PluginObject): String {
            require(("text" in obj) != ("resource" in obj)) { "组件需要且只能使用一个文本来源" }
            if ("text" in obj) return label(obj.string("text"), 512)
            val path = obj.string("resource")
            usedResources += path
            return requireNotNull(resources[path]) { "组件引用了未声明的资源" }
        }

        private fun node(
            obj: PluginObject, depth: Int, allowLinks: Boolean, settings: PluginSettings?,
        ): PluginNode {
            require(depth <= 16 && ++nodes <= 64) { "插件视图层级或节点数超出限制" }
            return when (val type = obj.string("type")) {
                "settingText" -> {
                    obj.only("type", "field")
                    val field = field(obj, settings)
                    require(field.kind == SettingKind.Text) { "只有文本设置可以用作卡片文案" }
                    PluginNode.SettingText(field.id)
                }
                "group", "list", "ifSetting" -> {
                    if (type == "ifSetting") obj.only("type", "field", "equals", "children")
                    else obj.only("type", "children")
                    val children = obj.list("children")
                    require(children.size in 1..16) { "分组和列表需包含 1 至 16 个子项" }
                    val items = children.map { child ->
                        require(child is PluginObject) { "子组件格式无效" }
                        node(child, depth + 1, allowLinks, settings)
                    }
                    when (type) {
                        "group" -> PluginNode.Group(items)
                        "list" -> PluginNode.Items(items)
                        else -> {
                            val field = field(obj, settings)
                            val expected = obj.string("equals")
                            require(field.kind != SettingKind.Text && field.accepts(expected)) {
                                "显示条件只能匹配开关或单选设置的有效值"
                            }
                            PluginNode.IfSetting(field.id, expected, items)
                        }
                    }
                }
                "title", "text", "status" -> {
                    obj.only("type", "text", "resource")
                    when (type) {
                        "title" -> PluginNode.Title(text(obj))
                        "text" -> PluginNode.Text(text(obj))
                        else -> PluginNode.Status(text(obj))
                    }
                }
                "progress" -> {
                    obj.only("type", "text", "resource", "percent")
                    val percent = obj.int("percent")
                    require(percent in 0..100) { "进度必须为 0 至 100 的整数" }
                    PluginNode.Progress(text(obj), percent)
                }
                "openPage" -> {
                    obj.only("type", "page")
                    require(allowLinks) { "插件页面中的卡片不能再打开插件页面" }
                    PluginNode.OpenPage(requireNotNull(pages[obj.string("page")]) { "只能打开同一插件中已声明的页面" })
                }
                "examSummary" -> {
                    obj.only("type", "details")
                    require(depth == 1 && settings == null) { "考试摘要需独占一张卡片，沿用宿主的显示设置" }
                    require(EXAM_SUMMARY_READ in permissions) { "组件缺少考试摘要读取权限声明" }
                    usedPermissions += EXAM_SUMMARY_READ
                    val rows = obj.list("details")
                    require(rows.size in 1..4) { "考试摘要需要 1 至 4 行详情" }
                    PluginNode.ExamSummary(rows.map { row ->
                        require(row is List<*> && row.size in 1..4) { "每行考试详情需要 1 至 4 个字段" }
                        row.map { field ->
                            require(field is String) { "考试详情字段应为字符串" }
                            field
                        }
                    })
                }
                "scheduleWeek" -> {
                    obj.only("type")
                    require(WEEK_READ in permissions) { "组件缺少本周课表读取权限声明" }
                    // Count every branch before evaluating local settings; one week can show up to 112 rows.
                    require(!hasWeek) { "每张卡片最多显示一份本周课表" }
                    hasWeek = true
                    usedPermissions += WEEK_READ
                    PluginNode.ScheduleWeek
                }
                "nextAssignment" -> {
                    obj.only("type")
                    require(ASSIGNMENTS_READ in permissions) { "组件缺少待交作业读取权限声明" }
                    usedPermissions += ASSIGNMENTS_READ
                    PluginNode.NextAssignment
                }
                "nextCourse" -> {
                    obj.only("type")
                    require(COURSE_READ in permissions) { "组件缺少下一节课读取权限声明" }
                    usedPermissions += COURSE_READ
                    PluginNode.NextCourse
                }
                "nextExam", "button" -> {
                    require(EXAMS_READ in permissions) { "组件缺少考试读取权限声明" }
                    usedPermissions += EXAMS_READ
                    if (type == "nextExam") {
                        obj.only("type")
                        PluginNode.NextExam
                    } else {
                        obj.only("type", "text", "resource", "action")
                        require(obj.string("action") == "openExams") { "仅支持打开宿主考试页" }
                        PluginNode.Button(text(obj))
                    }
                }
                else -> throw IllegalArgumentException("插件包含不支持的组件")
            }
        }
    }
}
