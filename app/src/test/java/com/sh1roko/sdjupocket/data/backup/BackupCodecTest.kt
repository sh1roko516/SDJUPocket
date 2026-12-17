package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.ElecReading
import java.security.GeneralSecurityException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupCodecTest {
    private val password = "测试密码-2026".toCharArray()
    private val sample = AccountBackup(
        "demo-student", "999901",
        listOf(ElecReading("999901", "2026-10-01", 2.4, null), ElecReading("999902", "2026-10-01", -1.0, 0.0)),
        listOf(CardTx("test-1", "2026-10-01 09:00", "模拟餐厅", 10.5, "消费")),
        listOf(BalanceSnapshot("2026-10-01", 42.0)),
        listOf(CourseBackup("2026-2027-1", 1234, """{"2026-10-01":[]}""")),
        listOf("demo=synthetic", "", "demo=exams", ""),
    )

    @Test fun portableAndRandomized() {
        val file = BackupCodec.encode(sample, password)
        assertFalse(file.contentEquals(BackupCodec.encode(sample, password)))
        assertFalse(file.decodeToString().contains("synthetic"))
        val decoded = BackupCodec.decode(file.inputStream(), password, sample.owner)
        assertEquals(sample.room, decoded.room)
        assertEquals(sample.transactions, decoded.transactions)
        assertEquals(sample.readings, decoded.readings)
        assertEquals(sample.balances, decoded.balances)
        assertEquals(sample.courses, decoded.courses)
        assertEquals(sample.study, decoded.study)
    }

    @Test fun rejectsWrongAccountPasswordAndModifiedContent() {
        val file = BackupCodec.encode(sample, password)
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decode(file.inputStream(), password, "other-owner")
        }
        assertThrows(GeneralSecurityException::class.java) {
            BackupCodec.decode(file.inputStream(), "incorrect".toCharArray(), sample.owner)
        }
        file[file.lastIndex] = file.last().inc()
        assertThrows(GeneralSecurityException::class.java) {
            BackupCodec.decode(file.inputStream(), password, sample.owner)
        }
        file[7] = 2
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decode(file.inputStream(), password, sample.owner)
        }
    }

    @Test fun rejectsUnboundedOrMalformedInput() {
        for (bytes in listOf(ByteArray(20), ByteArray(16 * 1024 * 1024 + 1))) {
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decode(bytes.inputStream(), password, sample.owner)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.encode(
                AccountBackup("demo", "", emptyList(), emptyList(), listOf(BalanceSnapshot("2026-10-01", Double.NaN)), emptyList()),
                password,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.encode(sample, "short".toCharArray())
        }
    }
}
