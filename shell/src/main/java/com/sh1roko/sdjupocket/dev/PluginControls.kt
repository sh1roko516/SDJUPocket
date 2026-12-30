package com.sh1roko.sdjupocket.dev

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import com.sh1roko.sdjupocket.platform.runtime.PageSection
import com.sh1roko.sdjupocket.ui.component.AnimatedReading
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class PluginControls(
    val pager: PageNode.Pager?,
    val drafts: Map<PageNode.Form, FormDraft>,
)

internal class FormDraft(node: PageNode.Form) {
    val values = node.fields.map { it.value }.toMutableStateList()
    val overflow = node.fields.map { false }.toMutableStateList()

    fun update(index: Int, text: String, max: Int) {
        // Do not submit the old value after rejecting an oversized paste.
        overflow[index] = text.length > max
        if (!overflow[index]) values[index] = text
    }
}

/** Keep unsubmitted input outside recycled lazy rows, in memory only, while this form is visible. */
@Composable
internal fun rememberPluginControls(sections: List<PageSection>): PluginControls {
    val nodes = remember(sections) { sections.flatMap { it.nodes } }
    val pager = remember(nodes) { nodes.filterIsInstance<PageNode.Pager>().singleOrNull() }
    val drafts = mutableMapOf<PageNode.Form, FormDraft>()
    for (node in nodes) if (node is PageNode.Form) key(node.id) {
        drafts[node] = remember(node) { FormDraft(node) }
    }
    return remember(nodes) { PluginControls(pager, drafts) }
}

@Composable
internal fun PluginPager(node: PageNode.Pager, action: ((String) -> Unit)?) {
    val colors = MiuixTheme.colorScheme
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val arrow: @Composable (Boolean, Boolean) -> Unit = { forward, available ->
        Box(
            Modifier.size(48.dp).clickable(enabled = available && action != null, role = Role.Button) {
                action?.invoke(if (forward) "next" else "previous")
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                MiuixIcons.Basic.ArrowRight, if (forward) "下一页" else "上一页",
                modifier = Modifier.size(18.dp).rotate(if (forward != rtl) 0f else 180f),
                tint = if (available) colors.primary else colors.onSurfaceVariantSummary.copy(alpha = .36f),
            )
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        arrow(false, node.index > 1)
        Row(
            Modifier.weight(1f).clickable(enabled = action != null, role = Role.Button) { action?.invoke("open") }
                .heightIn(min = 48.dp).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f, fill = false)) {
                AnimatedReading(node.label) {
                    Text(it, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center, color = colors.onSurface)
                }
            }
            Icon(MiuixIcons.Basic.ArrowRight, null, Modifier.size(13.dp).rotate(90f), tint = colors.onSurfaceVariantSummary)
        }
        arrow(true, node.index < node.count)
    }
}

/** Drag only when the grid fits. Otherwise panning the columns has priority over paging. */
@Composable
private fun Modifier.gridSwipe(pager: PageNode.Pager?, change: ((String) -> Unit)?): Modifier {
    if (pager == null || change == null || pager.count < 2) return this
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var offset by remember(pager) { mutableFloatStateOf(0f) }
    val shift = animateFloatAsState(offset, tween(100), label = "Grid drag")
    return clipToBounds().pointerInput(pager, change, rtl) {
        var distance = 0f
        val threshold = minOf(72.dp.toPx(), size.width * .20f)
        try {
            detectHorizontalDragGestures(
                onDragStart = { distance = 0f },
                onDragCancel = { offset = 0f },
                onDragEnd = {
                    offset = 0f
                    val delta = if (rtl) -distance else distance
                    when {
                        delta < -threshold && pager.index < pager.count -> change("next")
                        delta > threshold && pager.index > 1 -> change("previous")
                    }
                },
            ) { _, amount ->
                distance += amount
                offset = distance.coerceIn(-threshold, threshold) * .22f
            }
        } finally {
            offset = 0f
        }
    }.graphicsLayer { translationX = shift.value }
}

@Composable
internal fun PluginGrid(
    node: PageNode.Grid,
    action: ((String) -> Unit)?,
    pager: PageNode.Pager?,
    change: ((String) -> Unit)?,
) {
    val colors = MiuixTheme.colorScheme
    val small = MiuixTheme.textStyles.footnote2.copy(fontSize = 11.sp, lineHeight = 14.sp)
    val anchors = remember(node) { node.cells.associateBy { it.row * node.columns.size + it.col } }
    val hasRows = node.rows.any { it.isNotEmpty() }
    val hasColumns = node.columns.any { it.isNotEmpty() }
    val glyph = with(LocalDensity.current) { 11.sp.toDp() }
    val rowLabel = if (!hasRows) 0.dp else glyph * (if (node.rows.all { it.length <= 2 }) 2 else 3) + 3.dp
    val line = with(LocalDensity.current) { 14.sp.toDp() }
    // Quantize once so a spanning cell ends on the same pixel as its individual neighbours.
    val unit = with(LocalDensity.current) { maxOf(48.dp, line * 3 + 10.dp).roundToPx().toDp() }
    val header = if (node.columns.any { " / " in it || it.length > 3 }) line * 2 + 10.dp else line + 10.dp
    val shape = RoundedCornerShape(9.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 8.dp)) {
        val minimum = rowLabel + (glyph * 3 + 7.dp) * node.columns.size
        val track = if (minimum > maxWidth) {
            Modifier.horizontalScroll(rememberScrollState()).width(minimum)
        } else Modifier.fillMaxWidth().gridSwipe(pager, change)
        Row(track.semantics { contentDescription = node.label }) {
            if (hasRows) Column(Modifier.width(rowLabel)) {
                if (hasColumns) Spacer(Modifier.height(header))
                for (title in node.rows) Box(Modifier.fillMaxWidth().height(unit), contentAlignment = Alignment.Center) {
                    Text(title, textAlign = TextAlign.Center, style = small, color = colors.onSurfaceVariantSummary,
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            for ((col, title) in node.columns.withIndex()) {
                val active = node.activeColumn == col
                val tint = if (active) colors.primary.copy(alpha = .07f) else Color.Transparent
                Column(Modifier.weight(1f).background(tint, shape)) {
                    if (hasColumns) {
                        val fill = if (active) colors.primary else Color.Transparent
                        Box(
                            Modifier.fillMaxWidth().height(header).padding(1.dp).background(fill, shape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(title.replace(" / ", "\n"), style = small,
                                color = if (active) colors.onPrimary else colors.onSurfaceVariantSummary,
                                fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                    var row = 0
                    while (row < node.rows.size) {
                        val index = row
                        val cell = anchors[index * node.columns.size + col]
                        val span = cell?.span ?: 1
                        val enabled = cell?.enabled ?: node.empty
                        val cellModifier = Modifier.height(unit * span).fillMaxWidth()
                            .then(if (!enabled) Modifier else Modifier.clip(shape)
                                .clickable(enabled = action != null, role = Role.Button) { action?.invoke("$index,$col") }
                                .semantics {
                                    val vertical = node.rows[index].ifEmpty { "第${index + 1}行" }
                                    val horizontal = title.ifEmpty { "第${col + 1}列" }
                                    contentDescription = "$vertical · $horizontal"
                                })
                        GridCell(cell, cellModifier.padding(1.dp))
                        row += span
                    }
                }
            }
        }
    }
}

@Composable
private fun GridCell(cell: PageNode.Grid.Cell?, modifier: Modifier) {
    val colors = MiuixTheme.colorScheme
    val accent = when (cell?.tone) {
        "urgent" -> colors.error
        "accent" -> colors.primary
        else -> colors.onSurface
    }
    val highlighted = cell != null && cell.tone != "normal"
    val fill = accent.copy(alpha = if (highlighted) .13f else .038f)
    val body = modifier.background(fill, RoundedCornerShape(8.dp))
    if (cell == null) {
        Spacer(body)
        return
    }
    val foreground = if (highlighted) lerp(colors.onSurface, accent, .62f) else colors.onSurface
    Column(
        body.padding(horizontal = 2.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        if (cell.label.isNotEmpty()) Text(
            cell.label, textAlign = TextAlign.Center, fontWeight = FontWeight.Medium,
            style = MiuixTheme.textStyles.footnote2.copy(fontSize = 11.sp, lineHeight = 14.sp),
            maxLines = (cell.span * 3 - if (cell.hint.isNotEmpty()) 1 else 0).coerceAtMost(6),
            overflow = TextOverflow.Ellipsis, color = foreground,
        )
        if (cell.hint.isNotEmpty()) Text(
            cell.hint, textAlign = TextAlign.Center, maxLines = if (cell.span > 1) 2 else 1,
            style = MiuixTheme.textStyles.footnote2.copy(fontSize = 10.sp, lineHeight = 13.sp),
            overflow = TextOverflow.Ellipsis,
            color = if (highlighted) foreground else colors.onSurfaceVariantSummary,
        )
    }
}

@Composable
internal fun PluginForm(node: PageNode.Form, draft: FormDraft, action: ((String) -> Unit)?) {
    val focus = LocalFocusManager.current
    val values = draft.values.map { it.trim() }
    val payload = values.joinToString(",", "[", "]", transform = ::quoteJson)
    val tooLong = payload.encodeToByteArray().size > 1536
    val valid = node.fields.indices.all { !draft.overflow[it] && node.fields[it].accepts(values[it]) }
    SettingsRow(node.label, subtitle = "提交后插件将收到以下内容，请勿填写密码或验证码。")
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((index, field) in node.fields.withIndex()) {
            val last = index == node.fields.lastIndex
            TextField(
                value = draft.values[index],
                onValueChange = { draft.update(index, it, field.max) },
                label = field.label, singleLine = true, enabled = action != null,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = if (last) ImeAction.Done else ImeAction.Next),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth(),
            )
            if (draft.overflow[index] || !field.accepts(values[index])) Text(
                "最多 ${field.max} 个字符，请去掉不可见字符", color = MiuixTheme.colorScheme.error,
                style = MiuixTheme.textStyles.footnote2,
            )
        }
        if (tooLong) Text("内容过长，请缩短后再提交", color = MiuixTheme.colorScheme.error,
            style = MiuixTheme.textStyles.footnote2)
        Button(
            onClick = {
                focus.clearFocus()
                action?.invoke(payload)
            },
            enabled = action != null && valid && !tooLong,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(node.submit, color = MiuixTheme.colorScheme.primary, fontWeight = FontWeight.Medium) }
    }
}
