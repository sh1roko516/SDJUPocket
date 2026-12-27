package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import com.sh1roko.sdjupocket.data.remote.jwgl.ExamGroup
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCard
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.PluginNode
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class CardBinding(val install: InstalledPlugin, val card: PluginCard) {
    val showsExam = card.root.containsExam()
}

internal fun PluginNode.containsExam(): Boolean = when (this) {
    PluginNode.NextExam -> true
    is PluginNode.Group -> children.any { it.containsExam() }
    is PluginNode.Items -> children.any { it.containsExam() }
    else -> false
}

internal class PluginSurface(
    val state: PluginState? = null,
    val current: () -> Boolean = { false },
) {
    val cards = buildMap<String, CardBinding> {
        if (state != null && !state.paused) {
            for (plugin in state.plugins.filter { it.enabled && !it.blocked && it.pkg.id !in state.quarantined }) {
                for (card in plugin.pkg.cards) put(card.id, CardBinding(plugin, card))
            }
        }
    }

    fun readsExams(binding: CardBinding, modules: ModuleSnapshot): Boolean =
        modules.enabled(Builtin.Academic) && current() &&
            state?.allows(binding.install.pkg, PluginCodec.EXAMS_READ) == true
}

internal val LocalPlugins = compositionLocalOf { PluginSurface() }

private val campusZone = ZoneId.of("Asia/Shanghai")
private val examTime = DateTimeFormatter.ofPattern("M月d日 HH:mm", java.util.Locale.ROOT)

// API 1 caps the title in UTF-16 units. Do not expose half a surrogate pair.
private fun String.examTitle() = take(80).dropLastWhile { it.isHighSurrogate() }

/** Projection never carries seat, place, account identifiers, credentials or server error text. */
internal fun nextExamText(groups: List<ExamGroup>, now: Instant): String? {
    val local = now.atZone(campusZone).toLocalDateTime()
    val pending = examStarts(groups, local)
    val next = pending.firstOrNull { it.second > local && it.second.toLocalTime() != java.time.LocalTime.MAX }
        ?: return pending.firstOrNull { it.second.toLocalTime() == java.time.LocalTime.MAX }
            ?.let { "${it.first.title.examTitle()} · 时间待公布" }
    val minutes = Duration.between(local, next.second).minusNanos(1).toMinutes() + 1
    val hours = (minutes + 59L) / 60L
    val wait = when {
        minutes >= 1440 -> "${hours / 24} 天 ${hours % 24} 小时"
        minutes >= 60 -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        else -> "$minutes 分钟"
    }
    return "${next.first.title.examTitle()} · ${next.second.format(examTime)} · 还有 $wait"
}

@Composable
internal fun ExtensionSummary(
    binding: CardBinding, modules: ModuleSnapshot, clock: State<Instant>,
    academic: AcademicViewModel, open: (Destination) -> Unit,
) {
    val surface = LocalPlugins.current
    val permitted = surface.readsExams(binding, modules)
    val text = when {
        !binding.showsExam -> null
        !modules.enabled(Builtin.Academic) -> "教务查询已停用"
        !permitted -> "未授权"
        else -> {
            val exams by academic.exams.collectAsState()
            val now by clock
            when {
                exams.data != null -> {
                    val value = remember(exams.data, now) { nextExamText(exams.data.orEmpty(), now) }
                    if (exams.error == null) value else (value ?: "暂无待参加的考试") + " · 缓存，更新失败"
                }
                exams.error != null -> "暂时无法更新考试安排"
                else -> "正在读取考试安排"
            }
        }
    }
    if (!surface.current()) return
    PluginSummary(
        binding.install, binding.card, text,
        onExams = if (!permitted) null else ({
            if (surface.readsExams(binding, modules)) open(Destination.ExamsAndGrades)
            else open(Destination.Plugins)
        }),
        onManage = { open(Destination.Plugins) },
    )
}
