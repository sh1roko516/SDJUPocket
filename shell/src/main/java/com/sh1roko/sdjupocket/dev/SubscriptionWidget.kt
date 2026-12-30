package com.sh1roko.sdjupocket.dev

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.os.BundleCompat

/** No widget-specific copy of a plugin's data. Every update replaces all launcher views. */
class SubscriptionWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        BackgroundSubscriptions.request(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        BackgroundSubscriptions.request(context)

    override fun onDisabled(context: Context) = BackgroundSubscriptions.request(context)

    internal companion object {
        private fun provider(context: Context) = ComponentName(context, SubscriptionWidget::class.java)

        fun placed(context: Context): Boolean =
            context.getSystemService(AppWidgetManager::class.java)?.getAppWidgetIds(provider(context))
                ?.isNotEmpty() == true

        fun pinSupported(context: Context): Boolean =
            context.getSystemService(AppWidgetManager::class.java)?.isRequestPinAppWidgetSupported == true

        fun requestPin(context: Context): Boolean = try {
            val manager = context.getSystemService(AppWidgetManager::class.java)
            manager?.isRequestPinAppWidgetSupported == true &&
                manager.requestPinAppWidget(provider(context), null, null)
        } catch (_: IllegalStateException) {
            // The caller may have gone to the background during the launcher's confirmation.
            false
        } catch (_: SecurityException) {
            false
        }

        fun render(context: Context, card: OverviewCard?, open: PendingIntent, unavailable: Boolean) {
            val manager = context.getSystemService(AppWidgetManager::class.java) ?: return
            for (id in manager.getAppWidgetIds(provider(context))) {
                val views = manager.getAppWidgetOptions(id).sizedViews { width, height ->
                    val content = card.takeUnless { unavailable }
                    val size = widgetLayout(content, width, height, context.resources.configuration.fontScale)
                    widgetViews(context, content, size, open, unavailable)
                }
                manager.updateAppWidget(id, views)
            }
        }
    }
}

// Launchers can supply distinct portrait, landscape and foldable sizes for the same instance.
private fun Bundle.sizedViews(build: (Int, Int) -> RemoteViews): RemoteViews {
    if (Build.VERSION.SDK_INT >= 31) {
        val sizes = BundleCompat.getParcelableArrayList(this, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
            .orEmpty().filter { it.width > 0 && it.height > 0 }
        if (sizes.size in 1..16) {
            return RemoteViews(sizes.associateWith { build(it.width.toInt(), it.height.toInt()) })
        }
    }
    val width = getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 250
    val height = getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).takeIf { it > 0 } ?: 110
    val wide = getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH).coerceAtLeast(width)
    val tall = getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).coerceAtLeast(height)
    return if (wide == width && tall == height) build(width, height)
    else RemoteViews(build(wide, height), build(width, tall))
}

internal data class WidgetLayout(val count: Int, val details: Boolean, val footer: Boolean, val spotlight: Boolean = false)

internal fun widgetLayout(card: OverviewCard?, width: Int, height: Int, fontScale: Float): WidgetLayout {
    if (card == null) return WidgetLayout(0, false, false)
    val scale = fontScale.coerceIn(1f, 2f)
    // Reserve outer insets and the plugin's date/status before spending space on individual rows.
    val header = 28 + 22 * scale + if (card.subtitle != null) 4 + 16 * scale else 0f
    val available = height - header
    val rowHeight = 10 + 18 * scale
    // Use the tighter one-line layout when the launcher gives us only two cells at large font sizes.
    val count = when {
        card.rows.isEmpty() || available < 6 + 16 * scale -> 0
        else -> (available / rowHeight).toInt().coerceIn(1, card.rows.size)
    }
    val footer = card.footer != null && available - count * rowHeight >= 4 + 16 * scale
    val spotlight = card.rows.size == 1 && available >= 164 * scale && width >= 168 * scale
    return WidgetLayout(count, spotlight || width >= 235 * scale, footer, spotlight)
}

private fun widgetViews(
    context: Context,
    card: OverviewCard?,
    size: WidgetLayout,
    open: PendingIntent,
    unavailable: Boolean,
) = RemoteViews(context.packageName, R.layout.subscription_widget).apply {
    setOnClickPendingIntent(android.R.id.background, open)
    setTextViewText(R.id.subscription_widget_title, card?.title ?: context.getString(R.string.subscription_widget_name))
    val subtitle = when {
        unavailable -> context.getString(R.string.subscription_widget_unavailable)
        card == null -> context.getString(R.string.subscription_widget_enable)
        else -> card.subtitle
    }
    fun optional(id: Int, text: String?) {
        setTextViewText(id, text.orEmpty())
        setViewVisibility(id, if (text == null) View.GONE else View.VISIBLE)
    }
    optional(R.id.subscription_widget_subtitle, subtitle)
    setInt(R.id.subscription_widget_subtitle, "setMaxLines", if (size.count == 0) 2 else 1)
    val hidden = card?.rows.orEmpty().size - size.count
    optional(R.id.subscription_widget_more, if (hidden > 0) context.getString(R.string.subscription_widget_more, hidden) else null)
    optional(R.id.subscription_widget_footer, card?.footer?.takeIf { size.footer })
    val list = R.id.subscription_widget_rows
    removeAllViews(list)
    setViewVisibility(list, if (size.count > 0) View.VISIBLE else View.GONE)
    val layout = if (size.spotlight) R.layout.subscription_widget_focus else R.layout.subscription_widget_row
    for (item in card?.rows.orEmpty().take(size.count)) {
        addView(list, RemoteViews(context.packageName, layout).apply {
            setTextViewText(R.id.subscription_widget_label, item.label)
            setTextViewText(R.id.subscription_widget_item, item.title)
            val detail = item.detail.takeIf { size.details }
            setTextViewText(R.id.subscription_widget_detail, detail.orEmpty())
            setViewVisibility(R.id.subscription_widget_detail, if (detail != null) View.VISIBLE else View.GONE)
        })
    }
}
