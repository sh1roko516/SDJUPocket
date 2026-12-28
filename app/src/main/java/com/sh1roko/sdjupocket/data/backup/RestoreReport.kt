package com.sh1roko.sdjupocket.data.backup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Created only after SQLite has committed. File and preference writes can fail independently. */
internal class RestoreReport(result: MergeResult) {
    private val notes = mutableListOf(
        "离线记录已合并，新增 ${result.inserted} 条，更新 ${result.updated} 条，跳过 ${result.skipped} 条",
    )
    private val failed = mutableListOf<String>()

    init {
        if (result.unreadableTerms > 0) notes.add("已跳过 ${result.unreadableTerms} 份无法读取的学期课表，保留本机数据")
        if (result.invalidRuleTimes > 0) notes.add("已跳过 ${result.invalidRuleTimes} 条时间异常的课表规则，保留本机数据")
    }

    val partial get() = failed.isNotEmpty()
    val message get() = notes.joinToString("\n") + if (partial) {
        "\n${failed.joinToString("、")}未完全恢复，请重启应用后重试导入。已有记录会自动查重。"
    } else ""

    suspend fun step(name: String, restore: suspend () -> String) {
        currentCoroutineContext().ensureActive()
        try {
            restore().takeIf { it.isNotBlank() }?.let(notes::add)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed.add(name)
        }
    }
}
