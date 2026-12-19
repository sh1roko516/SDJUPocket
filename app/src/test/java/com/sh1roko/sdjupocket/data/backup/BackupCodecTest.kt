package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.data.local.StudyCredentials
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
        StudyCredentials("synthetic-user", " synthetic密码 "),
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
        assertEquals("synthetic-user", decoded.study?.account)
        assertEquals(" synthetic密码 ", decoded.study?.password)
        assertEquals(2, file[7].toInt())
        file[7] = 1
        assertThrows(GeneralSecurityException::class.java) {
            BackupCodec.decode(file.inputStream(), password, sample.owner)
        }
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
        file[7] = 3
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
        assertThrows(BackupFailure::class.java) {
            BackupCodec.encode(
                AccountBackup("demo", "", emptyList(), emptyList(), listOf(BalanceSnapshot("2026-10-01", Double.NaN)), emptyList()),
                password,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.encode(sample, "short".toCharArray())
        }
    }

    @Test fun rejectsMalformedStructuredFieldsAsBackupFailure() {
        fun variant(
            room: String = sample.room,
            readings: List<ElecReading> = sample.readings,
        ) = AccountBackup(sample.owner, room, readings, sample.transactions, sample.balances, sample.courses)

        assertThrows(BackupFailure::class.java) {
            BackupCodec.encode(variant(room = "999903"), password)
        }
        assertThrows(BackupFailure::class.java) {
            BackupCodec.encode(
                variant(readings = listOf(ElecReading("999901", "not-a-date", 1.0, null))),
                password,
            )
        }
    }

    @Test fun noCredentialsUnlessIncluded() {
        val data = AccountBackup(sample.owner, "", emptyList(), emptyList(), sample.balances, emptyList())
        val bytes = BackupCodec.encode(data, password)
        val restored = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
        assertEquals(null, restored.study)
        assertFalse(restored.legacyStudy)
    }

    @Test fun v1PreservesRecordsAndDiscardsCookies() {
        // Synthetic v1 fixture with one balance and four legacy cookie slots.
        val bytes = java.util.Base64.getDecoder().decode(
            "U0RKVVBLVAEAAQIDBAUGBwgJCgsMDQ4PAAECAwQFBgcICQoLkbrRWZp3vkCutLw3V36nQfWjJSu6AENDRPJnhlZ96y6N64RaO4Ih/ExBZdGvU6A1BmRQGWhEmXwEYx6MO2bn3Hrm4vT5VUQx51cwcrlpUqb0RgPwWpXT2PFW0X32eA03URvlZcM1+/Q1VQ==",
        )
        val data = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
        assertEquals(sample.balances, data.balances)
        assertEquals(null, data.study)
        assertEquals(true, data.legacyStudy)
    }

    @Test fun malformedCredentialsAreRejectedBeforeStorage() {
        for (name in listOf("", " ", "bad\u0000name", "x".repeat(31))) {
            assertThrows(IllegalArgumentException::class.java) { StudyCredentials(name, "example") }
        }
        for (secret in listOf("", " ", "bad\npass", "x".repeat(21))) {
            assertThrows(IllegalArgumentException::class.java) { StudyCredentials("example", secret) }
        }
        assertFalse(sample.study.toString().contains("synthetic"))
    }
}
