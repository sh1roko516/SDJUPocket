package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.extensions.PluginCard
import com.sh1roko.sdjupocket.extensions.PluginDisplay
import com.sh1roko.sdjupocket.extensions.PluginNode
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.PluginPageSpec
import com.sh1roko.sdjupocket.extensions.display
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginSummary(
    binding: CardBinding,
    exam: String?,
    course: String?,
    onExams: (() -> Unit)?,
    onManage: (() -> Unit)?,
    onSettings: (() -> Unit)?,
    onPage: ((PluginPageSpec) -> Unit)? = null,
) {
    val plugin = binding.install
    val card = binding.card
    if (!plugin.enabled || card !in plugin.pkg.cards) return
    val locked = !plugin.ready
    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (onManage != null) Text(
                    "本地插件 · ${plugin.pkg.name}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Text(card.title, style = MiuixTheme.textStyles.title4, modifier = Modifier.semantics { heading() })
            }
            if (onSettings != null) TopBarAction("设置", onClick = onSettings)
            if (onManage != null) TopBarAction(
                if (locked) "管理权限" else if (onSettings != null) "管理" else "管理插件", onClick = onManage,
            )
        }
        // Drop the entire protected subtree synchronously on revocation. No remembered
        // data, exit animation, or plugin-defined callback survives this branch.
        Box(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            if (locked) OverviewDetail("当前账号尚未授予插件所需权限")
            else PluginDisplayContent(plugin.pkg, binding.display, exam, course, onExams, onPage)
        }
    }
}

@Composable
internal fun PluginCardPreview(pkg: PluginPackage, card: PluginCard) = PluginCardPreview(pkg, card.display())

@Composable
internal fun PluginCardPreview(pkg: PluginPackage, display: PluginDisplay) {
    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        // Mirror the SDK's courses-next fixture without reading account data or asking for grants.
        PluginDisplayContent(
            pkg, display,
            exam = "示例数学 · 1月6日 09:30 · 还有 2 天 2 小时",
            course = "示例物理 · 1月4日 08:10",
            onExams = null,
        )
    }
}

@Composable
private fun PluginDisplayContent(
    pkg: PluginPackage, display: PluginDisplay, exam: String?, course: String?, onExams: (() -> Unit)?,
    onPage: ((PluginPageSpec) -> Unit)? = null,
) {
    when {
        display.review -> OverviewDetail("插件设置已变化，请核对这张卡片的显示设置。")
        display.root == null -> OverviewDetail("内容已隐藏，可在显示设置中开启。")
        else -> PluginContent(pkg, display.root, exam, course, onExams, onPage)
    }
}

/** Decoded nodes can only invoke the fixed host handlers supplied to this surface. */
@Composable
private fun PluginContent(
    pkg: PluginPackage, node: PluginNode, exam: String?, course: String?, onExams: (() -> Unit)?,
    onPage: ((PluginPageSpec) -> Unit)? = null,
) {
    val colors = MiuixTheme.colorScheme
    val styles = MiuixTheme.textStyles
    when (node) {
        // Templates must be resolved before any projection or rendering.
        is PluginNode.IfSetting, is PluginNode.SettingText -> return
        is PluginNode.Group -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            node.children.forEach { PluginContent(pkg, it, exam, course, onExams, onPage) }
        }
        is PluginNode.Items -> Column(
            Modifier.fillMaxWidth().semantics { collectionInfo = CollectionInfo(node.children.size, 1) },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            node.children.forEachIndexed { index, child ->
                if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(colors.onSurface.copy(alpha = 0.1f)))
                Box(Modifier.fillMaxWidth().semantics { collectionItemInfo = CollectionItemInfo(index, 1, 0, 1) }) {
                    PluginContent(pkg, child, exam, course, onExams, onPage)
                }
            }
        }
        is PluginNode.Title -> Text(
            node.text, style = styles.title3, modifier = Modifier.semantics { heading() },
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        is PluginNode.Text -> Text(node.text, style = styles.body2, maxLines = 6, overflow = TextOverflow.Ellipsis)
        is PluginNode.Status -> Text(
            node.text, style = styles.footnote1, color = colors.primary,
            modifier = Modifier.background(colors.primary.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        is PluginNode.Progress -> {
            val fraction = node.percent / 100f
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(node.text, Modifier.weight(1f), style = styles.body2, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text("${node.percent}%", style = styles.body2, color = colors.primary)
                }
                Box(
                    Modifier.fillMaxWidth().progressSemantics(fraction).height(7.dp)
                        .background(colors.primary.copy(alpha = 0.13f), CircleShape),
                ) {
                    Box(Modifier.fillMaxWidth(fraction).height(7.dp).background(colors.primary, CircleShape))
                }
            }
        }
        PluginNode.NextCourse -> if (course == null) {
            OverviewDetail("暂无下一节课信息")
        } else Text(course, style = styles.body1, color = colors.primary)
        PluginNode.NextExam -> when {
            exam == null -> OverviewDetail("暂无待参加的考试")
            else -> Text(exam, style = styles.body1, color = colors.primary)
        }
        is PluginNode.OpenPage -> {
            val label = "打开插件页面 · ${pkg.pageTitle(node.page)}"
            if (onPage == null) OverviewDetail(label)
            else Button(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                onClick = { onPage(node.page) },
            ) { Text(label, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
        is PluginNode.Button -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Keep the host action visible even when the supplied caption is misleading.
            if (node.text != "查看考试安排") {
                Text(node.text, style = styles.footnote1, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Button(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = onExams != null,
                onClick = { onExams?.invoke() },
            ) {
                Text("查看考试安排")
            }
        }
    }
}
