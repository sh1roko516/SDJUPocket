package com.sh1roko.sdjupocket.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.RemoteViews
import com.sh1roko.sdjupocket.MainActivity
import com.sh1roko.sdjupocket.R
import com.sh1roko.sdjupocket.data.local.WidgetAppearance
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import java.util.Locale

internal enum class WidgetKind(
    val provider: Class<out CampusWidget>,
    val title: Int,
    val layout: Int,
    val cells: String,
) {
    Next(NextLessonWidget::class.java, R.string.widget_next, R.layout.widget_next, "2 × 2"),
    Day(TodayWidget::class.java, R.string.widget_today, R.layout.widget_today, "4 × 2"),
    Week(WeekWidget::class.java, R.string.widget_week, R.layout.widget_week, "4 × 4"),
    Power(PowerWidget::class.java, R.string.widget_power, R.layout.widget_power, "2 × 2");

    fun build(
        context: Context,
        data: WidgetData,
        height: Int,
        style: WidgetAppearance,
        preview: Boolean = false,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, layout)
        val palette = WidgetPalette(context, style)
        palette.panel(views, this)
        if (!preview) {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN
                putExtra(EXTRA_KIND, name)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(
                context, ordinal, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ))
        }
        val agenda = data.agenda
        val problem = data.hidden ?: when {
            this == Power && !data.roomConfigured -> "请先设置房间号"
            this == Power && data.power == null -> "点击查询电量"
            this != Power && agenda == null -> "点击同步课表"
            else -> null
        }
        when (this) {
            Next, Power -> {
                val info = when {
                    problem != null -> listOf(context.getString(title), "—", problem, "打开口袋电机")
                    this == Power -> powerText(requireNotNull(data.power))
                    else -> nextText(requireNotNull(agenda))
                }
                listOf(R.id.widget_title, R.id.widget_number, R.id.widget_name, R.id.widget_detail)
                    .forEachIndexed { index, id -> views.setTextViewText(id, info[index]) }
                views.setContentDescription(R.id.widget_root, info.joinToString("，"))
            }
            Day, Week -> {
                val empty = problem ?: when {
                    agenda?.week == null -> "当前不在教学周"
                    this == Day && agenda.today.isEmpty() -> "今天没有安排课程"
                    this == Week && agenda.days.all { it.isEmpty() } -> "这周没有安排课程"
                    else -> null
                }
                views.setTextViewText(R.id.widget_message, empty.orEmpty())
                views.visible(R.id.widget_message, empty != null)
                views.visible(R.id.widget_badge, problem == null)
                if (this == Day) views.daily(context, palette, if (problem == null) agenda else null, height)
                else views.weekly(context, palette, if (empty == null) agenda else null, if (problem == null) agenda?.week else null)
            }
        }
        return views
    }

    companion object {
        const val ACTION_OPEN = "com.sh1roko.sdjupocket.OPEN_WIDGET"
        const val EXTRA_KIND = "widget_kind"

        private val rows = intArrayOf(R.id.widget_row_0, R.id.widget_row_1, R.id.widget_row_2, R.id.widget_row_3, R.id.widget_row_4)
        private val times = intArrayOf(R.id.widget_time_0, R.id.widget_time_1, R.id.widget_time_2, R.id.widget_time_3, R.id.widget_time_4)
        private val names = intArrayOf(R.id.widget_lesson_0, R.id.widget_lesson_1, R.id.widget_lesson_2, R.id.widget_lesson_3, R.id.widget_lesson_4)
        private val places = intArrayOf(R.id.widget_place_0, R.id.widget_place_1, R.id.widget_place_2, R.id.widget_place_3, R.id.widget_place_4)
        private val days = intArrayOf(R.id.widget_day_0, R.id.widget_day_1, R.id.widget_day_2, R.id.widget_day_3, R.id.widget_day_4, R.id.widget_day_5, R.id.widget_day_6)
        private val cells = intArrayOf(R.id.widget_cell_0, R.id.widget_cell_1, R.id.widget_cell_2, R.id.widget_cell_3, R.id.widget_cell_4, R.id.widget_cell_5, R.id.widget_cell_6)

        private fun RemoteViews.visible(id: Int, value: Boolean) =
            setViewVisibility(id, if (value) View.VISIBLE else View.GONE)

        private fun powerText(power: WidgetPower): List<CharSequence> {
            fun kwh(value: Double) = String.format(Locale.ROOT, "%.1f 度", value)
            val value = SpannableString(kwh(power.balance)).apply {
                setSpan(RelativeSizeSpan(0.5f), length - 2, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return listOf("宿舍电量", value, power.yesterday?.let { "昨日 " + kwh(it) }
                ?: "昨日用量暂无", power.date.replace('-', '/') + " 抄表")
        }

        private fun nextText(agenda: WidgetAgenda): List<String> {
            val course = agenda.next ?: return listOf("下一节课", "暂无课程", "今明两天无后续课", "查看完整课表")
            val current = agenda.ongoing(course)
            return listOf(
                when {
                    current -> "下课时间"
                    course == agenda.tomorrow -> "明日首课"
                    else -> "下一节课"
                },
                (if (current) course.endTime else course.startTime).take(5),
                course.name, course.place.ifBlank { "地点待定" },
            )
        }

        private fun RemoteViews.daily(context: Context, palette: WidgetPalette, agenda: WidgetAgenda?, height: Int) {
            val count = dayRowCount(height, context.resources.configuration.fontScale)
            val lessons = agenda?.visibleToday(count).orEmpty()
            val date = agenda?.now?.toLocalDate()
            val heading = if (date == null) "" else "${date.monthValue}/${date.dayOfMonth} 周${"一二三四五六日"[agenda.dayIndex]} · ${agenda.today.size} 节"
            val ongoing = agenda != null && agenda.today.any(agenda::ongoing)
            visible(R.id.widget_badge, agenda != null)
            palette.badge(this, ongoing)
            setTextViewText(R.id.widget_badge, heading)
            rows.indices.forEach { i ->
                val entry = lessons.getOrNull(i)
                visible(rows[i], entry != null)
                setTextViewText(times[i], entry?.startTime?.take(5).orEmpty())
                setTextViewText(names[i], entry?.name.orEmpty())
                setTextViewText(places[i], entry?.place.orEmpty())
                val live = entry != null && agenda?.ongoing(entry) == true
                palette.timeDivider(this, times[i])
                palette.text(this, times[i], if (live) palette.secondary else palette.primary)
                palette.text(this, names[i], if (live) palette.secondary else palette.ink)
                palette.text(this, places[i], palette.muted)
            }
        }

        private fun RemoteViews.weekly(context: Context, palette: WidgetPalette, agenda: WidgetAgenda?, week: Int?) {
            setTextViewText(R.id.widget_badge, week?.let { "第 $it 周" }.orEmpty())
            palette.badge(this, false)
            visible(R.id.widget_badge, week != null)
            visible(R.id.widget_days, agenda != null)
            visible(R.id.widget_grid, agenda != null)
            removeAllViews(R.id.widget_grid)
            if (agenda == null) return
            days.forEachIndexed { i, id ->
                setInt(id, "setBackgroundResource", if (i == agenda.dayIndex) R.drawable.widget_active else 0)
                palette.tint(this, id, R.color.widget_monet_active)
                palette.text(this, id, if (i == agenda.dayIndex) palette.onActive else palette.muted)
            }
            ScheduleEntry.TIME_SLOTS.forEachIndexed { index, (time, _) ->
                val row = RemoteViews(context.packageName, R.layout.widget_week_row)
                row.setTextViewText(R.id.widget_slot, time)
                palette.text(row, R.id.widget_slot, palette.muted)
                cells.forEachIndexed { day, id ->
                    val matches = agenda.cell(day, index + 1)
                    val first = matches.firstOrNull()
                    val live = matches.any(agenda::ongoing)
                    val label = when {
                        first == null -> ""
                        matches.size > 1 -> first.name.take(4) + " +" + (matches.size - 1)
                        else -> first.name
                    }
                    row.setTextViewText(id, label)
                    row.setContentDescription(id, matches.joinToString("，") { it.name + " " + it.place })
                    row.setInt(id, "setBackgroundResource", when {
                        live -> R.drawable.widget_active
                        first != null -> R.drawable.widget_tint
                        else -> R.drawable.widget_line
                    })
                    palette.tint(row, id, when {
                        live -> R.color.widget_monet_active
                        first != null -> R.color.widget_monet_tint
                        else -> R.color.widget_monet_line
                    })
                    palette.text(row, id, if (live) palette.onActive else palette.primary)
                }
                addView(R.id.widget_grid, row)
            }
        }
    }
}
