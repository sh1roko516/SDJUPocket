package com.sh1roko.sdjupocket.data.backup

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RestoreReportTest {
    @Test fun failedImageDoesNotHideMergedRecordsOrStopIndependentSettings() = runBlocking {
        val report = RestoreReport(MergeResult(1, 2, 3))
        report.step("壁纸") { throw IOException("private/path") }
        report.step("个性化设置") { "个性化设置已恢复" }
        assertTrue(report.partial)
        assertTrue(report.message.contains("新增 1 条，更新 2 条，跳过 3 条"))
        assertTrue(report.message.contains("壁纸未完全恢复"))
        assertTrue(report.message.contains("个性化设置已恢复"))
        assertFalse(report.message.contains("private/path"))
    }

    @Test fun accountCancellationDoesNotBecomeAPartialSuccess() = runBlocking {
        val report = RestoreReport(MergeResult(0, 0, 2))
        val failure = runCatching { report.step("壁纸") { throw CancellationException() } }
        assertTrue(failure.exceptionOrNull() is CancellationException)
        assertFalse(report.partial)
    }
}
