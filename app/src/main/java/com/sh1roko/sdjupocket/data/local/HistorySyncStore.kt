package com.sh1roko.sdjupocket.data.local

import android.content.Context
import java.time.YearMonth

private fun electricityHistoryKey(account: String, room: String) = "elec:$account:$room"

/**
 * 历史数据补全的进度：按校园账号隔离，用电再按房间隔离。
 *
 * 只记录「下一次从哪里继续」，数据本身在 SQLite。进度丢失时补全会从头再走一遍，
 * 重复的数据由各表的唯一键吞掉。这个文件不参与备份（见 backup 规则）：
 * 换机后数据库和进度不会一个在新设备、一个不在。
 */
class HistorySyncStore(context: Context) {

    /** 用电：[nextMonth]（yyyy-MM）是下一个要取的月份 */
    data class ElecCursor(
        val nextMonth: String,
        val emptyStreak: Int = 0,
        val errors: Int = 0,
        val done: Boolean = false,
    )

    data class CardCursor(val errors: Int, val done: Boolean, val nextPage: Int)

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    internal fun electricityOwners(room: String): Set<String> = prefs.all.keys.mapNotNullTo(mutableSetOf()) { key ->
        if (key.startsWith("elec:") && key.endsWith(":$room")) {
            key.removePrefix("elec:").removeSuffix(":$room").takeIf {
                it.isNotBlank() && electricityHistoryKey(it, room) == key
            }
        } else null
    }

    fun elecCursor(account: String, room: String): ElecCursor? {
        val raw = prefs.getString(electricityHistoryKey(account, room), null) ?: return null
        // 旧版只取第一页也可能写入完成进度。保留原键供房间归属迁移，按整月重新核对一次。
        val parts = raw.split(SEPARATOR)
        if (parts.size != 5 || parts.last() != METER_FORMAT) return null
        if (parts[0].length != 7 || runCatching { YearMonth.parse(parts[0]) }.isFailure) return null
        return ElecCursor(
            nextMonth = parts[0],
            emptyStreak = parts[1].toIntOrNull() ?: 0,
            errors = parts[2].toIntOrNull() ?: 0,
            done = parts[3] == "1",
        )
    }

    fun saveElecCursor(account: String, room: String, cursor: ElecCursor) {
        prefs.edit().putString(
            electricityHistoryKey(account, room),
            listOf(cursor.nextMonth, cursor.emptyStreak, cursor.errors, if (cursor.done) 1 else 0, METER_FORMAT)
                .joinToString(SEPARATOR),
        ).apply()
    }

    fun cardCursor(account: String): CardCursor? {
        val raw = prefs.getString(cardKey(account), null) ?: return null
        val parts = raw.split(SEPARATOR)
        // 成功交易与旧的全部交易页码不同。首次升级重新核对，旧流水仍按单号去重。
        if (parts.size != 4 || parts.last() != CARD_FORMAT) return null
        val nextPage = parts[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return CardCursor(errors = parts[0].toIntOrNull() ?: 0, done = parts[1] == "1", nextPage = nextPage)
    }

    fun saveCardCursor(account: String, cursor: CardCursor) {
        prefs.edit().putString(
            cardKey(account),
            listOf(cursor.errors, if (cursor.done) 1 else 0, cursor.nextPage, CARD_FORMAT).joinToString(SEPARATOR),
        ).apply()
    }

    // Completing older pages says nothing about the most recent online statement.
    internal fun recentCardPending(account: String) = prefs.getBoolean("card-recent:$account", false)

    internal fun setRecentCardPending(account: String, pending: Boolean) {
        val key = "card-recent:$account"
        val edit = prefs.edit()
        if (pending) edit.putBoolean(key, true) else edit.remove(key)
        edit.apply()
    }

    private fun cardKey(account: String) = "card:$account"

    private companion object {
        const val PREFS_NAME = "sdjupocket_history_sync"
        const val SEPARATOR = "|"
        const val METER_FORMAT = "paged"
        const val CARD_FORMAT = "success"
    }
}
