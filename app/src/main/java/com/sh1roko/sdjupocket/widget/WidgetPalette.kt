package com.sh1roko.sdjupocket.widget

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.ColorRes
import com.sh1roko.sdjupocket.R
import com.sh1roko.sdjupocket.data.local.WidgetAppearance

internal val supportsWidgetMonet get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** Keep system color references in RemoteViews so the launcher can resolve them for its own configuration. */
internal class WidgetPalette(private val context: Context, private val style: WidgetAppearance) {
    private val monet = supportsWidgetMonet && style.monet
    val ink = if (monet) R.color.widget_monet_ink else R.color.widget_ink
    val muted = if (monet) R.color.widget_monet_muted else R.color.widget_muted
    val primary = if (monet) R.color.widget_monet_primary else R.color.widget_blue
    val secondary = if (monet) R.color.widget_monet_secondary else R.color.widget_mint
    val onActive = if (monet) R.color.widget_monet_on_active else android.R.color.white

    fun text(views: RemoteViews, id: Int, @ColorRes color: Int) {
        if (Build.VERSION.SDK_INT >= 31) views.setColor(id, "setTextColor", color)
        else views.setTextColor(id, context.getColor(color))
    }

    fun tint(views: RemoteViews, id: Int, @ColorRes color: Int) {
        if (Build.VERSION.SDK_INT >= 31) {
            // Hosts can reapply a new RemoteViews to the same view tree. Clear old tints on opt-out.
            if (monet) views.setColorStateList(id, "setBackgroundTintList", color)
            else views.setColorStateList(id, "setBackgroundTintList", null as ColorStateList?)
        }
    }

    fun panel(views: RemoteViews, kind: WidgetKind) {
        val background = when (kind) {
            WidgetKind.Next -> R.color.widget_monet_lesson
            WidgetKind.Power -> R.color.widget_monet_power
            else -> R.color.widget_monet_paper
        }
        val accent = if (kind == WidgetKind.Power) secondary else primary
        val compact = kind == WidgetKind.Next || kind == WidgetKind.Power
        tint(views, R.id.widget_root, background)
        text(views, R.id.widget_title, if (compact) accent else ink)
        views.setViewVisibility(R.id.widget_icon, if (style.showIcons) View.VISIBLE else View.GONE)
        if (Build.VERSION.SDK_INT >= 31) views.setColorStateList(R.id.widget_icon, "setImageTintList", accent)
        if (compact) {
            text(views, R.id.widget_number, if (monet) accent else ink)
            text(views, R.id.widget_name, ink)
            text(views, R.id.widget_detail, muted)
        } else {
            text(views, R.id.widget_message, muted)
        }
    }

    fun badge(views: RemoteViews, live: Boolean) {
        views.setInt(R.id.widget_badge, "setBackgroundResource", if (live) R.drawable.widget_green else R.drawable.widget_tint)
        tint(views, R.id.widget_badge, if (live) R.color.widget_monet_live else R.color.widget_monet_tint)
        text(views, R.id.widget_badge, if (live) secondary else primary)
    }

    fun timeDivider(views: RemoteViews, id: Int) {
        val marker = if (monet) R.drawable.widget_tick_monet else R.drawable.widget_tick
        views.setTextViewCompoundDrawablesRelative(id, 0, 0, marker, 0)
    }
}
