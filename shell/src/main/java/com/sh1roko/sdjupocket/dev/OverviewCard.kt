package com.sh1roko.sdjupocket.dev

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sh1roko.sdjupocket.extensions.PluginJson
import com.sh1roko.sdjupocket.extensions.PluginObject
import com.sh1roko.sdjupocket.platform.runtime.validExtensionLabel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class OverviewCard(
    val title: String,
    val subtitle: String?,
    val rows: List<OverviewRow>,
    val footer: String?,
    val updatedAt: Long?,
)

internal data class OverviewRow(val label: String, val title: String, val detail: String?)

/** A card is a complete, read-only snapshot. The host owns navigation and all actions. */
internal fun parseOverviewCard(raw: String): OverviewCard {
    require(raw.length <= 4096 && raw.encodeToByteArray().size <= 4096)
    val root = PluginJson(raw, maxStringLength = 72).parse(allowLong = true)
    root.only("title", "subtitle", "rows", "footer", "updatedAt")

    fun PluginObject.label(key: String, limit: Int): String =
        string(key).also { require(validExtensionLabel(it, limit)) }
    fun PluginObject.optional(key: String): String? = if (key in this) label(key, 72) else null

    val subtitle = root.optional("subtitle")
    val rows = root.list("rows")
    require(rows.size <= 5 && (rows.isNotEmpty() || subtitle != null))
    val updatedAt = if ("updatedAt" in root) {
        root.long("updatedAt").also { require(it in 1L..253402300799999L) }
    } else null
    return OverviewCard(
        title = root.label("title", 24),
        subtitle = subtitle,
        rows = rows.map {
            require(it is PluginObject)
            it.only("label", "title", "detail")
            OverviewRow(it.label("label", 16), it.label("title", 64), it.optional("detail"))
        },
        footer = root.optional("footer"),
        updatedAt = updatedAt,
    )
}

private val cardTime = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)

@Composable
internal fun OverviewCardContent(card: OverviewCard) {
    val colors = MiuixTheme.colorScheme
    val styles = MiuixTheme.textStyles
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(card.title, color = colors.onSurface, style = styles.title4)
        card.subtitle?.let { Text(it, color = colors.onSurface, style = styles.body1) }
        if (card.rows.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Stack labels above descriptions on narrow cards and with large system fonts.
            val compact = maxWidth < with(LocalDensity.current) { 230.sp.toDp() }
            val labelWidth = if (compact) maxWidth else maxWidth * .4f
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                card.rows.forEach { row ->
                    @Composable fun Badge() {
                        Text(
                            row.label, color = colors.primary, style = styles.footnote1,
                            modifier = Modifier.widthIn(max = labelWidth)
                                .background(colors.primary.copy(alpha = .1f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    @Composable fun Details(modifier: Modifier) {
                        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(row.title, color = colors.onSurface, style = styles.body2)
                            row.detail?.let { Text(it, color = colors.onSurfaceVariantSummary, style = styles.footnote1) }
                        }
                    }
                    if (compact) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Badge()
                            Details(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Badge()
                            Details(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        card.footer?.let { Text(it, color = colors.onSurfaceVariantSummary, style = styles.footnote1) }
        card.updatedAt?.let {
            val time = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(cardTime)
            Text("更新于 $time", color = colors.onSurfaceVariantSummary, style = styles.footnote2)
        }
    }
}
