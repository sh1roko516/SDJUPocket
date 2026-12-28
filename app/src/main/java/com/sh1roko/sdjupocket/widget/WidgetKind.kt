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
import com.sh1roko.sdjupocket.data.local.WidgetOption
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

    val options: List<WidgetOption> get() = when (this) {
        Next -> listOf(WidgetOption.NextPlace, WidgetOption.NextSlot, WidgetOption.Tomorrow)
        Day -> listOf(WidgetOption.DayPlace, WidgetOption.DayRemaining, WidgetOption.DayBadge)
        Week -> listOf(WidgetOption.WeekDates, WidgetOption.WeekSlots, WidgetOption.WeekPlace, WidgetOption.WeekBadge)
        Power -> listOf(WidgetOption.PowerUsage, WidgetOption.PowerDate, WidgetOption.PowerPrecise)
    }

    internal fun agendaFor(data: WidgetData, style: WidgetAppearance): WidgetAgenda? =
        data.agenda?.takeIf { agenda ->
            data.hidden == null && when (this) {
                Week -> agenda.days.indices.any { agenda.cached(it) }
                Next -> agenda.todayCached || (style[WidgetOption.Tomorrow] && agenda.tomorrow != null)
                Day -> agenda.todayCached
                Power -> false
            }
        }

    internal fun targetDate(data: WidgetData, style: WidgetAppearance): String? {
        if (this != Next || !style[WidgetOption.Tomorrow]) return null
        val agenda = agendaFor(data, style) ?: return null
        if (agenda.remaining.isNotEmpty() || (agenda.tomorrowCached && agenda.tomorrow == null)) return null
        return agenda.now.toLocalDate().plusDays(1).toString()
    }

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
            val date = targetDate(data, style)
            val intent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN
                putExtra(EXTRA_KIND, name)
                if (date != null) putExtra(EXTRA_TARGET_DATE, date)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(
                context, ordinal, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ))
        }
        val agenda = agendaFor(data, style)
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
                    this == Power -> powerText(requireNotNull(data.power), style)
                    else -> nextText(requireNotNull(agenda), style)
                }
                listOf(R.id.widget_title, R.id.widget_number, R.id.widget_name, R.id.widget_detail)
                    .forEachIndexed { index, id -> views.setTextViewText(id, info[index]) }
                views.visible(R.id.widget_name, info[2].isNotBlank())
                views.visible(R.id.widget_detail, info[3].isNotBlank())
                views.setContentDescription(R.id.widget_root, info.filter { it.isNotBlank() }.joinToString("，"))
            }
            Day, Week -> {
                val empty = problem ?: when {
                    this == Week && agenda != null -> weekMessage(agenda)
                    agenda?.week == null -> "当前不在教学周"
                    agenda.today.isEmpty() -> "今天没有安排课程"
                    style[WidgetOption.DayRemaining] && agenda.remaining.isEmpty() -> "今天的课已结束"
                    else -> null
                }
                views.setTextViewText(R.id.widget_message, empty.orEmpty())
                views.visible(R.id.widget_message, empty != null)
                if (this == Day) views.daily(context, palette, if (problem == null) agenda else null, height, style)
                else views.weekly(context, palette, if (empty == null) agenda else null,
                    if (problem == null) agenda?.week else null, style)
            }
        }
        return views
    }

    companion object {
        const val ACTION_OPEN = "com.sh1roko.sdjupocket.OPEN_WIDGET"
        const val EXTRA_KIND = "widget_kind"
        const val EXTRA_TARGET_DATE = "widget_date"

        private val rows = intArrayOf(R.id.widget_row_0, R.id.widget_row_1, R.id.widget_row_2, R.id.widget_row_3, R.id.widget_row_4)
        private val times = intArrayOf(R.id.widget_time_0, R.id.widget_time_1, R.id.widget_time_2, R.id.widget_time_3, R.id.widget_time_4)
        private val names = intArrayOf(R.id.widget_lesson_0, R.id.widget_lesson_1, R.id.widget_lesson_2, R.id.widget_lesson_3, R.id.widget_lesson_4)
        private val places = intArrayOf(R.id.widget_place_0, R.id.widget_place_1, R.id.widget_place_2, R.id.widget_place_3, R.id.widget_place_4)
        private val days = intArrayOf(R.id.widget_day_0, R.id.widget_day_1, R.id.widget_day_2, R.id.widget_day_3, R.id.widget_day_4, R.id.widget_day_5, R.id.widget_day_6)
        private val cells = intArrayOf(R.id.widget_cell_0, R.id.widget_cell_1, R.id.widget_cell_2, R.id.widget_cell_3, R.id.widget_cell_4, R.id.widget_cell_5, R.id.widget_cell_6)

        private fun RemoteViews.visible(id: Int, value: Boolean) =
            setViewVisibility(id, if (value) View.VISIBLE else View.GONE)

        private fun powerText(power: WidgetPower, style: WidgetAppearance): List<CharSequence> {
            val format = if (style[WidgetOption.PowerPrecise]) "%.2f 度" else "%.1f 度"
            fun kwh(value: Double) = String.format(Locale.ROOT, format, value)
            val value = SpannableString(kwh(power.balance)).apply {
                setSpan(RelativeSizeSpan(0.5f), length - 2, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val usage = if (style[WidgetOption.PowerUsage]) power.yesterday?.let { "昨日 " + kwh(it) } ?: "昨日用量暂无" else ""
            val date = if (style[WidgetOption.PowerDate]) power.date.replace('-', '/') + " 抄表" else ""
            return listOf("宿舍电量", value, usage, date)
        }

        internal fun nextText(agenda: WidgetAgenda, style: WidgetAppearance): List<String> {
            val tomorrow = style[WidgetOption.Tomorrow]
            if (tomorrow && agenda.remaining.isEmpty() && !agenda.tomorrowCached) {
                return listOf("下一节课", "—", "未缓存明日课表", "查看完整课表")
            }
            val course = agenda.nextLesson(tomorrow) ?: return listOf(
                "下一节课", "暂无课程", if (tomorrow) "今明两天无后续课" else "今天无后续课", "查看完整课表",
            )
            val current = agenda.ongoing(course)
            val details = buildList {
                if (style[WidgetOption.NextSlot]) add("时段 ${course.slot}")
                if (style[WidgetOption.NextPlace]) add(course.place.ifBlank { "地点待定" })
            }
            return listOf(
                when {
                    current -> "下课时间"
                    course == agenda.tomorrow -> "明日首课"
                    else -> "下一节课"
                },
                (if (current) course.endTime else course.startTime).take(5),
                course.name, details.joinToString(" · "),
            )
        }

        private fun RemoteViews.daily(context: Context, palette: WidgetPalette, agenda: WidgetAgenda?, height: Int, style: WidgetAppearance) {
            val count = dayRowCount(height, context.resources.configuration.fontScale)
            val hideFinished = style[WidgetOption.DayRemaining]
            val lessons = agenda?.visibleToday(count, hideFinished).orEmpty()
            val date = agenda?.now?.toLocalDate()
            val heading = if (date == null) "" else {
                val total = if (hideFinished) "余 ${agenda.remaining.size} 节" else "${agenda.today.size} 节"
                "${date.monthValue}/${date.dayOfMonth} 周${"一二三四五六日"[agenda.dayIndex]} · $total"
            }
            val ongoing = agenda != null && agenda.today.any(agenda::ongoing)
            visible(R.id.widget_badge, agenda != null && style[WidgetOption.DayBadge])
            palette.badge(this, ongoing)
            setTextViewText(R.id.widget_badge, heading)
            rows.indices.forEach { i ->
                val entry = lessons.getOrNull(i)
                visible(rows[i], entry != null)
                setTextViewText(times[i], entry?.startTime?.take(5).orEmpty())
                setTextViewText(names[i], entry?.name.orEmpty())
                val place = entry?.place.orEmpty().takeIf { style[WidgetOption.DayPlace] }.orEmpty()
                visible(places[i], place.isNotBlank())
                setTextViewText(places[i], place)
                val live = entry != null && agenda?.ongoing(entry) == true
                palette.timeDivider(this, times[i])
                palette.text(this, times[i], if (live) palette.secondary else palette.primary)
                palette.text(this, names[i], if (live) palette.secondary else palette.ink)
                palette.text(this, places[i], palette.muted)
            }
        }

        internal fun weekMessage(agenda: WidgetAgenda): String? = when {
            agenda.days.any { it.isNotEmpty() } -> null
            agenda.days.indices.any { !agenda.cached(it) } -> "本周部分日期的课表不可用"
            agenda.week == null -> "当前不在教学周"
            else -> "这周没有安排课程"
        }

        private fun RemoteViews.weekly(context: Context, palette: WidgetPalette, agenda: WidgetAgenda?, week: Int?, style: WidgetAppearance) {
            setTextViewText(R.id.widget_badge, week?.let { "第 $it 周" }.orEmpty())
            palette.badge(this, false)
            visible(R.id.widget_badge, week != null && style[WidgetOption.WeekBadge])
            visible(R.id.widget_days, agenda != null)
            visible(R.id.widget_grid, agenda != null)
            removeAllViews(R.id.widget_grid)
            if (agenda == null) return
            days.forEachIndexed { i, id ->
                val date = agenda.now.toLocalDate().plusDays((i - agenda.dayIndex).toLong())
                val dayName = "一二三四五六日"[i].toString()
                val cached = agenda.cached(i)
                val label = if (style[WidgetOption.WeekDates]) date.dayOfMonth.toString() else dayName
                setTextViewText(id, if (cached) label else "—")
                val description = "${date.monthValue} 月 ${date.dayOfMonth} 日 星期$dayName"
                setContentDescription(id, if (cached) description else "$description，课表不可用")
                setInt(id, "setBackgroundResource", if (i == agenda.dayIndex) R.drawable.widget_active else 0)
                palette.tint(this, id, R.color.widget_monet_active)
                palette.text(this, id, if (i == agenda.dayIndex) palette.onActive else palette.muted)
            }
            ScheduleEntry.TIME_SLOTS.forEachIndexed { index, (time, _) ->
                val row = RemoteViews(context.packageName, R.layout.widget_week_row)
                row.setTextViewText(R.id.widget_slot, if (style[WidgetOption.WeekSlots]) "时段${index + 1}" else time)
                palette.text(row, R.id.widget_slot, palette.muted)
                cells.forEachIndexed { day, id ->
                    val matches = agenda.cell(day, index + 1)
                    val first = matches.firstOrNull()
                    val live = matches.any(agenda::ongoing)
                    val label = when {
                        first == null -> ""
                        matches.size > 1 -> first.name.take(4) + " +" + (matches.size - 1)
                        style[WidgetOption.WeekPlace] && first.place.isNotBlank() ->
                            first.name + "\n" + first.place.trim().substringAfterLast(' ')
                        else -> first.name
                    }
                    row.setTextViewText(id, label)
                    row.setContentDescription(id, matches.joinToString("，") {
                        if (style[WidgetOption.WeekPlace]) it.name + " " + it.place else it.name
                    })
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
