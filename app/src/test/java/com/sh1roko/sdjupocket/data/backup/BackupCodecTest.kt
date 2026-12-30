package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.automation.ReminderKind
import com.sh1roko.sdjupocket.automation.ReminderRule
import com.sh1roko.sdjupocket.automation.ReminderSettings
import com.sh1roko.sdjupocket.automation.Routine
import com.sh1roko.sdjupocket.automation.RoutineAction
import com.sh1roko.sdjupocket.automation.RoutineCondition
import com.sh1roko.sdjupocket.contracts.academic.Credits
import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.Grade
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm
import com.sh1roko.sdjupocket.contracts.academic.PlanCourse
import com.sh1roko.sdjupocket.contracts.academic.PlanModule
import com.sh1roko.sdjupocket.contracts.academic.TrainingPlan
import com.sh1roko.sdjupocket.data.local.CardEffect
import com.sh1roko.sdjupocket.data.local.CardEffects
import com.sh1roko.sdjupocket.data.local.CardTuning
import com.sh1roko.sdjupocket.data.local.DadaLogo
import com.sh1roko.sdjupocket.data.local.DadaShape
import com.sh1roko.sdjupocket.data.local.DadaStyle
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.local.ThemeColorMode
import com.sh1roko.sdjupocket.data.local.UserSettings
import com.sh1roko.sdjupocket.data.local.WidgetAppearance
import com.sh1roko.sdjupocket.data.local.WidgetOption
import com.sh1roko.sdjupocket.data.local.db.AcademicRow
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.repository.dailyElectricityUsage
import com.sh1roko.sdjupocket.extensions.CardPreferences
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import com.sh1roko.sdjupocket.extensions.SettingKind
import com.sh1roko.sdjupocket.extensions.SettingValue
import com.sh1roko.sdjupocket.extensions.SettingsOrigin
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.data.local.db.ExamTables
import com.sh1roko.sdjupocket.data.local.db.FileExam
import com.sh1roko.sdjupocket.workspace.CardPresentation
import com.sh1roko.sdjupocket.workspace.CardWidth
import com.sh1roko.sdjupocket.workspace.NavShortcut
import com.sh1roko.sdjupocket.workspace.PageCardKey
import com.sh1roko.sdjupocket.workspace.PagePreference
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import com.sh1roko.sdjupocket.workspace.WorkspaceCodec
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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

    @get:Rule val temp = TemporaryFolder()

    private fun archive(files: WallpaperFiles?): ByteArray {
        val buffer = ByteArrayOutputStream()
        BackupCodec.write(sample, password, files, {}) { buffer }
        return buffer.toByteArray()
    }

    @Test fun unillustratedStudyBackupRejectsIdentityChangesDuringOpenWriteAndClose() {
        for (step in listOf("open", "write", "close")) {
            var active = true
            var closed = false
            val stream = object : ByteArrayOutputStream() {
                override fun write(bytes: ByteArray, off: Int, len: Int) {
                    if (step == "write") active = false
                    super.write(bytes, off, len)
                }

                override fun close() {
                    if (step == "close") active = false
                    closed = true
                    super.close()
                }
            }
            assertThrows(IllegalStateException::class.java) {
                BackupCodec.write(sample, password, null, { check(active) }) {
                    if (step == "open") active = false
                    stream
                }
            }
            assertTrue(closed)
            if (step == "open") assertEquals(0, stream.size())
        }
    }

    @Test fun dadaStyleIncludesLogoEvenWithoutWallpaperAndCoexistsWithRules() {
        val tile = java.util.Base64.getEncoder().encodeToString(ByteArray(96 * 96 * 4) { it.toByte() })
        val style = DadaStyle(DadaShape.Horizontal, 0xff147592.toInt(), true, 0xff244297.toInt(),
            transparent = true, logo = DadaLogo.Image, image = tile, receipts = false)
        val crop = temp.newFile().apply { writeText("wallpaper") }
        for (files in listOf(null, WallpaperFiles(crop, null, 123))) {
            val rules = if (files == null) emptyList() else listOf(ScheduleRule(RuleKind.Hide, "测试课程"))
            val data = AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses,
                appearance = UserSettings(dada = style), rules = rules)
            val buffer = ByteArrayOutputStream()
            BackupCodec.write(data, password, files, {}) { buffer }
            val bytes = buffer.toByteArray()
            assertEquals(7, bytes[7].toInt())
            assertFalse(bytes.decodeToString().contains(tile.take(80)))
            val restored = mutableListOf<WallpaperFiles>()
            val parsed = BackupCodec.decode(bytes.inputStream(), password, sample.owner, temp.newFolder()) {
                restored.add(it)
            }
            assertEquals(style, parsed.appearance?.dada)
            assertEquals(rules, parsed.rules)
            assertEquals(files?.crop?.readText(), restored.singleOrNull()?.crop?.readText())
        }
    }

    @Test fun invalidDadaImageIsRejectedAndOldArchivesHaveNoStyle() {
        for (bad in listOf("", "truncated", "!".repeat(49152))) {
            val logo = DadaStyle(logo = DadaLogo.Image, image = bad)
            assertThrows(IllegalArgumentException::class.java) { DadaStyle.decode(logo.encode()) }
        }
        assertEquals(null, BackupCodec.decode(archive(null).inputStream(), password, sample.owner).appearance?.dada)
    }

    @Test fun rulesRoundTripWithOrWithoutWallpaperAndRejectDuplicateIds() {
        val rules = listOf(
            ScheduleRule(RuleKind.Add, name = "synthetic-class", weekday = 2, slot = 2, weeks = setOf(1, 3, 6),
                teacher = "老师", note = "示例", place = "图书馆"),
            ScheduleRule(RuleKind.Hide, "示例课程", enabled = false),
            ScheduleRule(RuleKind.Edit, "示例课程", 3, 1, 2, setOf(5), place = "B"),
        )
        fun backup(rows: List<ScheduleRule>) = AccountBackup(
            sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses, rules = rows,
        )
        val crop = temp.newFile().apply { writeText("wallpaper") }
        for (files in listOf(null, WallpaperFiles(crop, null, 123))) {
            val buffer = ByteArrayOutputStream()
            BackupCodec.write(backup(rules), password, files, {}) { buffer }
            val bytes = buffer.toByteArray()
            assertEquals(6, bytes[7].toInt())
            assertFalse(bytes.decodeToString().contains("synthetic-class"))
            val restored = mutableListOf<WallpaperFiles>()
            val data = BackupCodec.decode(bytes.inputStream(), password, sample.owner, temp.newFolder()) {
                restored.add(it)
            }
            assertEquals(rules, data.rules)
            assertEquals(sample.courses, data.courses)
            assertEquals(files?.crop?.readText(), restored.singleOrNull()?.crop?.readText())
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decode((bytes + byteArrayOf(1)).inputStream(), password, sample.owner)
            }
        }
        assertThrows(BackupFailure::class.java) {
            BackupCodec.encode(backup(rules + rules.first().copy(name = "重复")), password)
        }
    }

    @Test fun wallpaperRoundTripAndOptionalSource() {
        val crop = temp.newFile().apply { writeBytes(ByteArray(1024 * 1024 + 37) { it.toByte() }) }
        val original = temp.newFile().apply { writeText("synthetic private original") }
        for (source in listOf(original, null)) {
            val bytes = archive(WallpaperFiles(crop, source, 123))
            assertEquals(5, bytes[7].toInt())
            assertFalse(bytes.decodeToString().contains("synthetic private original"))
            val restored = mutableListOf<WallpaperFiles>()
            val data = BackupCodec.decode(bytes.inputStream(), password, sample.owner, temp.newFolder()) {
                restored.add(it)
            }
            assertEquals(sample.courses, data.courses)
            val images = restored.single()
            assertEquals(123, images.seed)
            assertArrayEquals(crop.readBytes(), images.crop.readBytes())
            assertArrayEquals(source?.readBytes(), images.original?.readBytes())
        }
        assertEquals(4, archive(null)[7].toInt())
    }

    @Test fun verifyEvenWhenSkippingImagesAndRejectInvalidArchivesBeforeInstalling() {
        val crop = temp.newFile().apply { writeText("private crop") }
        val bytes = archive(WallpaperFiles(crop, null, null))
        val dir = temp.newFolder()
        val skipped = BackupCodec.decode(bytes.inputStream(), password, sample.owner) { error("unexpected restore") }
        assertEquals(sample.courses, skipped.courses)
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decode(bytes.inputStream(), password, "other", dir)
        }
        assertThrows(GeneralSecurityException::class.java) {
            BackupCodec.decode(bytes.inputStream(), "bad-password".toCharArray(), sample.owner, dir)
        }
        assertEquals(0, dir.listFiles()!!.size)
        for (bad in listOf(bytes.copyOf(bytes.size - 1), bytes + byteArrayOf(1))) {
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decode(bad.inputStream(), password, sample.owner, dir) { error("invalid restore") }
            }
        }
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertThrows(GeneralSecurityException::class.java) {
            BackupCodec.decode(bytes.inputStream(), password, sample.owner)
        }
    }

    @Test fun portableAndRandomized() {
        val file = BackupCodec.encode(sample, password)
        assertFalse(file.contentEquals(BackupCodec.encode(sample, password)))
        assertFalse(file.decodeToString().contains("synthetic"))
        val decoded = BackupCodec.decode(file.inputStream(), password, sample.owner)
        assertEquals(sample.room, decoded.room)
        assertEquals(sample.transactions, decoded.transactions)
        assertEquals(sample.readings, decoded.readings)
        assertEquals(mapOf("2026-09-30" to 2.4), dailyElectricityUsage(decoded.readings.take(1)))
        assertEquals(sample.balances, decoded.balances)
        assertEquals(sample.courses, decoded.courses)
        assertEquals("synthetic-user", decoded.study?.account)
        assertEquals(" synthetic密码 ", decoded.study?.password)
        assertEquals(4, file[7].toInt())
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
        file[7] = 8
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
        assertNull(restored.workspaceForRestore())
        assertNull(restored.reminders)
    }

    @Test fun originalV10WorkspaceDoesNotSupplyOrResetReminderSettings() {
        // Synthetic account exported by the pre-reminders v10 encoder.
        val bytes = java.util.Base64.getDecoder().decode(
            "U0RKVVBLVAoAAAI3nc0G/Yw6RJEIT28C3n2YqdNgKWPn2mUdIzPu7bktGthkciUrjiCJ9cqv7a06pQIWuPdcN+3oh80agGUUDD0NyqbG1JkbvB04eRQOsZqwk4Bb6h2UNTP5JVDkTLLTpnUy0pm044erZvQqucOpzqtBpNbVRuhk4edgjIt+8yclVMqi4/iRiGkP1fCJ4DMhYPHC13DOLSmBENhe0R3Zl/U7ftZbVJkrUkOoSyOKy61VufnqcWKkIColo/7bk2fzLrBFRiiajj+cOnvq/aX3+aNoKiCq6bFxQbApAhGnEEhs/SrR9mhOV/maAjhS9Xbdbow1ydw5RL2dBTlqjuBeHxw/CSiNO+LWDgmjSTWv1g6fKVPsKQ5nPmN4DOaob5vk2kfnkH4DB6m7nUbReXrQRph1HAELozP7KTtIOcllF5nhHltQeMyegAlBdFQeNLV52Lro4jOA8VhVzDud7dOjqCc6J42PBGodg6uImsKAZa9lIhnKoMXPtNz2i4eXYV35tGnnnnLyaWpRUR3RRpqHz+aJ47mkamyM4rNRiBvlxZ1fpuVo5tkHfwQpplQEGNJMcd1JTxpXtouk5GSMUBgfsQYh2AqnOOXRY0T/yvuQHdtZOk6gW6kzTACSSinoqsDrNizvb+3xk0xo+L+UepT2W3nbxWNN0eC6mTFZ+M4nOl8r5RFxtzK7jtp2QnjUp+RELh1vPZpB1y4SDJcL37H6hypvwPt342NarbOOIACu36j79g==",
        )
        val data = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
        assertEquals("旧方案", data.workspace?.active?.name)
        assertEquals(7L, data.workspace?.active?.revision)
        assertNull(data.reminders)
        assertEquals(10, BackupCodec.encode(data, password)[7].toInt())
    }

    @Test fun v11PreservesReminderOptionsButDisablesEveryRuleWithOrWithoutWallpaper() {
        val workspace = WorkspaceState.migrate()
        val rules = listOf(ScheduleRule(RuleKind.Hide, "示例课程"))
        val source = ReminderSettings(rules = ReminderKind.entries.associateWith { kind ->
            ReminderRule(enabled = true, dailyLimit = kind.ordinal + 1, quietStart = 1320, quietEnd = 480,
                threshold = 15.5, hysteresis = 2.25)
        })
        val crop = temp.newFile().apply { writeText("wallpaper") }
        for (files in listOf(null, WallpaperFiles(crop, null, 123))) {
            val reminders = source.copy(paused = files != null)
            val data = AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses,
                appearance = UserSettings(), rules = rules, workspace = workspace, reminders = reminders)
            val buffer = ByteArrayOutputStream()
            BackupCodec.write(data, password, files, {}) { buffer }
            val bytes = buffer.toByteArray()
            assertEquals(11, bytes[7].toInt())
            assertFalse(bytes.decodeToString().contains("quietStart"))
            val images = mutableListOf<WallpaperFiles>()
            val parsed = BackupCodec.decode(bytes.inputStream(), password, sample.owner, temp.newFolder()) {
                images.add(it)
            }
            assertEquals(files?.crop?.readText(), images.singleOrNull()?.crop?.readText())
            assertEquals(rules, parsed.rules)
            assertEquals(workspace, parsed.workspace)
            val restored = requireNotNull(parsed.reminders)
            assertFalse(restored.active)
            assertEquals(reminders.paused, restored.paused)
            for (kind in ReminderKind.entries) {
                assertEquals(reminders.rule(kind).copy(enabled = false), restored.rule(kind))
            }
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decode(bytes.inputStream(), password, "other-owner")
            }
        }
    }

    @Test fun v12PreservesPrivateCardSettingsOnlyInsideTheCorrectAccountsBackup() {
        val base = WorkspaceState.migrate()
        val key = PageCardKey("demo.focus/page.today", "demo.focus/focus")
        fun preferences(text: String) = SavedCardPreferences(
            SettingsOrigin("demo", "a".repeat(64)),
            CardPreferences(1, mapOf("note" to SettingValue(SettingKind.Text, text))),
        )
        val onPage = preferences("page-note")
        val onOverview = preferences("only-overview")
        val card = WorkspaceCard(base.active.cards.first().instance, key.card, preferences = onOverview)
        val workspace = base.copy(workspaces = listOf(base.active.copy(cards = listOf(card)))).configurePage(key, onPage)
        val crop = temp.newFile().apply { writeText("wallpaper") }
        for (files in listOf(null, WallpaperFiles(crop, null, 125))) {
            for (reminders in listOf(null, ReminderSettings(paused = true))) {
                val data = AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses,
                    appearance = UserSettings(), workspace = workspace, reminders = reminders)
                val buffer = ByteArrayOutputStream()
                BackupCodec.write(data, password, files, {}) { buffer }
                val bytes = buffer.toByteArray()
                assertEquals(12, bytes[7].toInt())
                assertFalse(bytes.decodeToString().contains("page-note"))
                assertFalse(bytes.decodeToString().contains("only-overview"))
                val images = mutableListOf<WallpaperFiles>()
                val parsed = BackupCodec.decode(bytes.inputStream(), password, sample.owner, temp.newFolder()) {
                    images.add(it)
                }
                assertEquals(files?.crop?.readText(), images.singleOrNull()?.crop?.readText())
                assertEquals(reminders?.paused, parsed.reminders?.paused)
                assertEquals(workspace, parsed.workspace)
                val incoming = requireNotNull(parsed.workspaceForRestore())
                assertEquals(workspace, base.merge(incoming).merge(incoming))
                assertThrows(BackupFailure::class.java) {
                    BackupCodec.decode(bytes.inputStream(), password, "other-owner")
                }
            }
        }
    }

    @Test fun v15PreservesScheduleViewAndOptionalSettingsOnlyForTheSameAccountAndSchool() {
        val base = WorkspaceState.migrate()
        val view = PagePreference("community.week/page.current", SettingsOrigin("demo", "b".repeat(64)))
        val selected = base.copy(workspaces = listOf(base.active.copy(revision = 2, scheduleView = view)))
        val configured = selected.configurePage(
            PageCardKey(view.page, "community.week/week"),
            SavedCardPreferences(view.origin, CardPreferences(1, mapOf("label" to SettingValue(SettingKind.Toggle, "off")))),
        )
        val crop = temp.newFile().apply { writeText("wallpaper") }
        for (reminders in listOf(null, ReminderSettings(paused = true))) {
            val state = if (reminders == null) selected else configured
            val files = reminders?.let { WallpaperFiles(crop, null, 123) }
            val data = AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses,
                appearance = UserSettings(), workspace = state, reminders = reminders)
            val buffer = ByteArrayOutputStream()
            BackupCodec.write(data, password, files, {}) { buffer }
            val bytes = buffer.toByteArray()
            assertEquals(15, bytes[7].toInt())
            assertFalse(bytes.decodeToString().contains("community.week"))
            assertFalse(bytes.decodeToString().contains(view.origin.digest))
            val images = mutableListOf<WallpaperFiles>()
            val restored = BackupCodec.decode(bytes.inputStream(), password, sample.owner, temp.newFolder()) {
                images.add(it)
            }
            assertEquals(SchoolId.Sdju, restored.school)
            assertEquals(files?.crop?.readText(), images.singleOrNull()?.crop?.readText())
            assertEquals(reminders?.paused, restored.reminders?.paused)
            val incoming = requireNotNull(restored.workspaceForRestore())
            assertEquals(state, base.merge(incoming).merge(incoming))
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decode(bytes.inputStream(), password, "other-owner")
            }
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decodeForSchool(bytes.inputStream(), password, sample.owner, SchoolId("other.example"))
            }
        }
    }

    @Test fun v16ProtectsNavigationAloneAndAlongsideTheScheduleViewAndReminders() {
        val base = WorkspaceState.migrate()
        val key = NavShortcut.newId()
        val folder = NavShortcut("校园服务", listOf("official.notice/open", NavShortcut.PAYMENT))
        val plan = base.active.copy(
            revision = 2,
            tabs = listOf(Workspace.HOME, key, Workspace.MORE),
            navigation = mapOf(key to folder),
        )
        val view = PagePreference("community.week/page.current", SettingsOrigin("demo", "a".repeat(64)))
        for (selected in listOf(null, view)) {
            val state = base.copy(workspaces = listOf(plan.copy(scheduleView = selected)))
            val data = AccountBackup(
                sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses,
                appearance = UserSettings(), workspace = state, reminders = selected?.let { ReminderSettings(paused = true) },
            )
            val bytes = BackupCodec.encode(data, password)
            assertEquals(16, bytes[7].toInt())
            assertFalse(bytes.decodeToString().contains(key))
            assertFalse(bytes.decodeToString().contains(folder.folder!!))
            val restored = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
            assertEquals(state, restored.workspace)
            assertEquals(data.reminders, restored.reminders)
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decodeForSchool(bytes.inputStream(), password, sample.owner, SchoolId("other.example"))
            }
        }
    }

    @Test fun v17PreservesCardWidthsWithOrWithoutNavigationPrivatePreferencesAndReminders() {
        val base = WorkspaceState.migrate()
        val slot = NavShortcut.newId()
        val view = PagePreference("community.week/page.current", SettingsOrigin("demo", "a".repeat(64)))
        val settings = SavedCardPreferences(view.origin, CardPreferences(1, mapOf(
            "note" to SettingValue(SettingKind.Text, "private-layout"),
        )))
        val card = WorkspaceCard.create(OverviewItem.Clock).copy(width = CardWidth.Left)
        val plan = base.active.copy(revision = 2, cards = listOf(card))
        val combined = plan.copy(
            tabs = listOf(Workspace.HOME, slot, Workspace.MORE),
            navigation = mapOf(slot to NavShortcut(targets = listOf(view.page))),
            cards = listOf(card, WorkspaceCard(
                base.active.cards.first().instance, "community.week/week", preferences = settings, width = CardWidth.Right,
            )),
            scheduleView = view,
        )
        for (layout in listOf(plan, combined)) {
            val state = base.copy(workspaces = listOf(layout))
            val data = AccountBackup(
                sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses,
                appearance = UserSettings(), workspace = state,
                reminders = if (layout == combined) ReminderSettings(paused = true) else null,
            )
            val bytes = BackupCodec.encode(data, password)
            assertEquals(17, bytes[7].toInt())
            assertFalse(bytes.decodeToString().contains("private-layout"))
            val restored = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
            assertEquals(state, restored.workspace)
            assertEquals(data.reminders, restored.reminders)
            val incoming = requireNotNull(restored.workspaceForRestore())
            assertEquals(state, base.merge(incoming).merge(incoming))
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decodeForSchool(bytes.inputStream(), password, sample.owner, SchoolId("other.example"))
            }
            bytes[7] = 16
            assertThrows(GeneralSecurityException::class.java) {
                BackupCodec.decode(bytes.inputStream(), password, sample.owner)
            }
        }
    }

    @Test fun v20ProtectsBothSourcesAndKeepsOriginalSchoolAndOwnerBoundaries() {
        val exam = FileExam("考试", java.time.LocalDate.of(2027, 1, 3), java.time.LocalTime.NOON,
            java.time.LocalTime.of(13, 0), "A301", "笔试", "12")
        val tables = ExamTables.EMPTY.append(listOf(exam)).toggle(0, false)
        val course = CourseBackup("local.v1:2026-2027-1", 1234, """{"table":{}}""")
        val school = SchoolId("other.example")
        for (source in listOf(SchoolId.Sdju, school)) {
            for (scheduleOnly in listOf(true, false)) {
                val data = AccountBackup(
                    sample.owner, "", emptyList(), emptyList(), emptyList(), listOf(course),
                    school = source, examTables = if (scheduleOnly) ExamTables.EMPTY else tables,
                )
                val bytes = BackupCodec.encode(data, password)
                assertEquals(20, bytes[7].toInt())
                val restored = BackupCodec.decodeForSchool(bytes.inputStream(), password, sample.owner, source)
                assertArrayEquals(data.examTables.encode(), restored.examTables.encode())
                assertEquals(data.courses, restored.courses)
                assertEquals(if (scheduleOnly) 1 else 2, restored.size)
                assertThrows(BackupFailure::class.java) {
                    BackupCodec.decodeForSchool(bytes.inputStream(), password, "wrong", source)
                }
                assertThrows(BackupFailure::class.java) {
                    BackupCodec.decodeForSchool(bytes.inputStream(), password, sample.owner, SchoolId("third.example"))
                }
            }
        }
        val reminders = ReminderSettings(routines = listOf(Routine(enabled = true, minute = 600)))
        val data = AccountBackup(
            sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses, examTables = tables,
            appearance = UserSettings(), workspace = WorkspaceState.migrate(), reminders = reminders,
        )
        val bytes = BackupCodec.encode(data, password)
        assertEquals(20, bytes[7].toInt())
        val restored = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
        assertEquals(reminders.disabled(), restored.reminders)
        assertArrayEquals(tables.encode(), restored.examTables.encode())
        assertEquals(data.workspace, restored.workspace)
    }

    @Test fun v19PreservesCardPresentationWithAndWithoutRoutinesButNeverExportsGrants() {
        val base = WorkspaceState.migrate()
        val choice = CardPresentation("demo.publisher/summary", SettingsOrigin("demo.publisher", "b".repeat(64)))
        val card = WorkspaceCard.create(OverviewItem.Exams).copy(
            width = CardWidth.Left, visible = false, presentation = choice,
            options = OverviewOptions().set(OverviewOption.MoreExams, true).set(OverviewOption.ExamSeat, true),
        )
        val layout = base.copy(workspaces = listOf(base.active.copy(cards = listOf(card))))
        val settings = ReminderSettings(routines = listOf(Routine(enabled = true, minute = 600)))
        for (reminders in listOf(null, settings)) {
            val data = AccountBackup(
                sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses,
                appearance = UserSettings(), workspace = layout, reminders = reminders,
            )
            val bytes = BackupCodec.encode(data, password)
            assertEquals(19, bytes[7].toInt())
            assertFalse(bytes.decodeToString().contains(choice.card))
            val restored = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
            assertEquals(layout, restored.workspace)
            assertEquals(reminders?.disabled(), restored.reminders)
        }
    }

    @Test fun v18RestoresEightRoutinesDisabledWithOriginalOrGridWorkspaceAndWallpaper() {
        val base = WorkspaceState.migrate()
        val card = WorkspaceCard.create(OverviewItem.Clock).copy(width = CardWidth.Left)
        val grid = base.copy(workspaces = listOf(base.active.copy(cards = listOf(card))))
        val reminders = ReminderSettings(
            rules = ReminderKind.entries.associateWith {
                ReminderRule(enabled = true, quietStart = 1330, quietEnd = 420, threshold = 1.2345678901234567)
            },
            routines = List(Routine.MAX_RULES) { index ->
                Routine(
                    enabled = true, minute = 1439 - index, conditions = RoutineCondition.entries.toSet(),
                    all = index % 2 == 0, threshold = 1.2345678901234567,
                    action = if (index % 2 == 0) RoutineAction.NOTIFY else RoutineAction.RECORD,
                )
            },
        )
        val crop = temp.newFile().apply { writeText("wallpaper") }
        for (layout in listOf(base, grid)) {
            val data = AccountBackup(
                sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses,
                appearance = UserSettings(), workspace = layout, reminders = reminders,
            )
            val files = if (layout == grid) WallpaperFiles(crop, null, 125) else null
            val buffer = ByteArrayOutputStream()
            BackupCodec.write(data, password, files, {}) { buffer }
            val bytes = buffer.toByteArray()
            assertEquals(18, bytes[7].toInt())
            assertFalse(bytes.decodeToString().contains(reminders.routines.first().id))
            val restoredFiles = mutableListOf<WallpaperFiles>()
            val restored = BackupCodec.decode(bytes.inputStream(), password, sample.owner, temp.newFolder()) {
                restoredFiles.add(it)
            }
            assertEquals(files?.crop?.readText(), restoredFiles.singleOrNull()?.crop?.readText())
            assertEquals(layout, restored.workspace)
            assertEquals(reminders.disabled(), restored.reminders)
            assertFalse(requireNotNull(restored.reminders).active)
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decodeForSchool(bytes.inputStream(), password, sample.owner, SchoolId("other.example"))
            }
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decode(bytes.inputStream(), password, "other-owner")
            }
        }
    }

    @Test fun remindersRequireAWorkspaceAndValidSettings() {
        fun backup(workspace: WorkspaceState?, reminders: ReminderSettings) =
            AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), emptyList(),
                appearance = UserSettings(), workspace = workspace, reminders = reminders)
        assertThrows(BackupFailure::class.java) {
            BackupCodec.encode(backup(null, ReminderSettings()), password)
        }
        val invalid = ReminderSettings().withRule(ReminderKind.COURSE, ReminderRule(dailyLimit = 0))
        assertThrows(BackupFailure::class.java) {
            BackupCodec.encode(backup(WorkspaceState.migrate(), invalid), password)
        }
    }

    @Test fun workspacePreservesIdentitiesRevisionsAndAttachmentsInAnEncryptedV10Archive() {
        val initial = WorkspaceState.migrate()
        val exam = initial.active.duplicate("考试周 📚").copy(
            revision = 4,
            actions = listOf("official.notice/open"),
            cards = listOf(WorkspaceCard.create(OverviewItem.Schedule), WorkspaceCard.create(OverviewItem.Schedule, 1)),
        )
        val workspace = WorkspaceState(exam.id, initial.workspaces + exam)
        val settings = UserSettings(
            widgets = WidgetAppearance(changes = setOf(WidgetOption.NextSlot)),
            dada = DadaStyle(),
        )
        val rules = listOf(ScheduleRule(RuleKind.Hide, "示例课程"))
        val data = AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses,
            appearance = settings, rules = rules, workspace = workspace)
        val crop = temp.newFile().apply { writeText("wallpaper") }
        val buffer = ByteArrayOutputStream()
        BackupCodec.write(data, password, WallpaperFiles(crop, null, 123), {}) { buffer }
        val bytes = buffer.toByteArray()
        assertEquals(10, bytes[7].toInt())
        assertFalse(bytes.decodeToString().contains(exam.id))
        val destination = temp.newFolder()
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decode(bytes.inputStream(), password, "other-owner", destination)
        }
        assertEquals(0, destination.listFiles()!!.size)
        val images = mutableListOf<WallpaperFiles>()
        val parsed = BackupCodec.decode(bytes.inputStream(), password, sample.owner, destination) { images.add(it) }
        assertEquals(crop.readText(), images.single().crop.readText())
        assertEquals(settings.widgets, parsed.appearance?.widgets)
        assertEquals(settings.dada, parsed.appearance?.dada)
        assertEquals(rules, parsed.rules)
        assertEquals(workspace, parsed.workspace)
        assertNull(parsed.reminders)
        val incoming = requireNotNull(parsed.workspaceForRestore())
        val merged = initial.merge(incoming)
        assertEquals(workspace, merged)
        assertEquals(merged, merged.merge(incoming))
        val newer = merged.copy(workspaces = initial.workspaces + exam.copy(revision = 5, name = "本机"))
        assertEquals(newer, newer.merge(incoming))
    }

    @Test fun largeWorkspacesUseBoundedUtf8BeyondTheWriteUtfLimit() {
        val plans = List(10) { index ->
            WorkspaceState.migrate().active.duplicate("方案 $index").copy(
                cards = List(Workspace.MAX_CARDS) { WorkspaceCard.create(OverviewItem.Clock) },
            )
        }
        val state = WorkspaceState(plans.last().id, plans)
        assertTrue(WorkspaceCodec.encode(state).toByteArray().size in 65_536..WorkspaceCodec.MAX_BYTES)
        val data = AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), emptyList(),
            appearance = UserSettings(), workspace = state)
        val bytes = BackupCodec.encode(data, password)
        assertEquals(10, bytes[7].toInt())
        val restored = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
        assertEquals(state, restored.workspace)
        assertEquals(0, restored.size)
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decode((bytes + byteArrayOf(0)).inputStream(), password, sample.owner)
        }
    }

    @Test fun rejectsInvalidWorkspaceOrWorkspaceWithoutAppearance() {
        val initial = WorkspaceState.migrate()
        fun backup(appearance: UserSettings?, workspace: WorkspaceState) =
            AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), emptyList(),
                appearance = appearance, workspace = workspace)
        assertThrows(BackupFailure::class.java) { BackupCodec.encode(backup(null, initial), password) }
        val invalid = initial.copy(workspaces = initial.workspaces + initial.active)
        assertThrows(BackupFailure::class.java) { BackupCodec.encode(backup(UserSettings(), invalid), password) }
    }

    @Test fun widgetPreferencesCoexistWithWallpaperAndCourseRules() {
        val crop = temp.newFile().apply { writeText("wallpaper") }
        val rules = listOf(ScheduleRule(RuleKind.Hide, "测试课程"))
        val settings = UserSettings(
            widgets = WidgetAppearance(showIcons = false, changes = WidgetOption.entries.toSet()),
            overview = OverviewLayout(options = OverviewOptions().set(OverviewOption.ParcelCount, false)
                .set(OverviewOption.MoreExams, true).set(OverviewOption.MonthSpend, true)),
            dada = DadaStyle(),
        )
        val data = AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), sample.courses,
            appearance = settings, rules = rules)
        val buffer = ByteArrayOutputStream()
        BackupCodec.write(data, password, WallpaperFiles(crop, null, 123), {}) { buffer }
        val images = mutableListOf<WallpaperFiles>()
        val parsed = BackupCodec.decode(buffer.toByteArray().inputStream(), password, sample.owner, temp.newFolder()) {
            images.add(it)
        }
        assertEquals(9, buffer.toByteArray()[7].toInt())
        assertEquals(settings.overview, parsed.appearance?.overview)
        assertNull(parsed.workspace)
        val migrated = requireNotNull(parsed.workspaceForRestore())
        assertEquals(WorkspaceState.migrate(settings.overview), WorkspaceState.migrate().merge(migrated))
        val customized = WorkspaceState.migrate(OverviewLayout.decode("-schedule,clock|seconds"))
        assertEquals(customized, customized.merge(migrated))
        assertEquals(settings.dada, parsed.appearance?.dada)
        assertEquals(settings.widgets, parsed.appearance?.widgets)
        assertEquals(rules, parsed.rules)
        assertEquals(crop.readText(), images.single().crop.readText())
    }

    @Test fun widgetPreferencesRoundTripIndependentlyOfTheApplicationTheme() {
        for (style in listOf(null, DadaStyle())) {
            val settings = UserSettings(
                widgets = WidgetAppearance(monet = true, showIcons = false),
                themeColorMode = ThemeColorMode.Manual,
                dada = style,
            )
            val data = AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), emptyList(), appearance = settings)
            val bytes = BackupCodec.encode(data, password)
            assertEquals(8, bytes[7].toInt())
            val restored = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
            assertEquals(settings.widgets, restored.appearance?.widgets)
            assertEquals(ThemeColorMode.Manual, restored.appearance?.themeColorMode)
            assertEquals(style, restored.appearance?.dada)
        }
    }

    @Test fun appearancePreservesAllCardsAndTuningButNeverDeviceSecurity() {
        val cards = CardEffects(CardEffect.Frosted).tune(CardTuning(68, 26, 40))
            .copy(selected = CardEffect.Liquid).tune(CardTuning(52, 15, 80))
        val settings = UserSettings(
            overview = OverviewLayout(
                options = OverviewOptions().set(OverviewOption.Seconds, true).set(OverviewOption.Room, false)
                    .set(OverviewOption.Balance, false).set(OverviewOption.ChineseClock, true)
                    .set(OverviewOption.ClockMotion, false).set(OverviewOption.HandMotion, false),
            ).move(OverviewItem.Station, 0).show(OverviewItem.Clock, false),
            themeColorMode = ThemeColorMode.Manual, manualThemeColor = 0xFF77ABCD.toInt(),
            cards = cards, wallpaperOpacity = 51, blurTopBar = true, topBarBlurRange = 123,
            floatingBottomBar = true, liquidGlass = true, swipeBack = true, biometricUnlock = true,
        )
        val data = AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), emptyList(), appearance = settings)
        val file = BackupCodec.encode(data, password)
        val restored = BackupCodec.decode(file.inputStream(), password, sample.owner).appearance!!
        assertFalse(restored.biometricUnlock)
        assertEquals(settings.copy(cards = restored.cards, biometricUnlock = false), restored)
        assertEquals(settings.cards.selected, restored.cards.selected)
        for (effect in CardEffect.entries) assertEquals(cards[effect], restored.cards[effect])
    }

    @Test fun v3PreservesAcademicRecordsWithoutOverwritingAppearance() {
        val bytes = java.util.Base64.getDecoder().decode(
            "U0RKVVBLVAMAAQIDBAUGBwgJCgsMDQ4PAAECAwQFBgcICQoLkbrRWZp3vkCutLw3V36nQfWjJSu6AENDRPJnhlZ96y+N64RQCbITymFwVf2fYuB1YxwxdBtEmXwEYx6I6WLn3H/rhpGUOo9+Ws8qEQvR7yDpqwmlWMA=",
        )
        val data = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
        assertEquals(1234L, AcademicSection.Exams.restore(data.academic)!!.fetchedAt)
        assertEquals(null, data.appearance)
    }

    @Test fun v2PreservesPasswordAndHasNoAcademicCache() {
        val bytes = java.util.Base64.getDecoder().decode(
            "U0RKVVBLVAIAAQIDBAUGBwgJCgsMDQ4PAAECAwQFBgcICQoLkbrRWZp3vkCutLw3V36nQfWjJSu6AENDRPJnhlZ96y6N64RaO4Ih/ExBZdGvU6A1BmRQGWhEmXwEYx6MO2Dn3Hrk9ej6ThEy+kYnKr5/N9T0RgP9LvCgrNwmHaSPe343LWFaNfDqOIjCONcEYCWB2Xg=",
        )
        val data = BackupCodec.decode(bytes.inputStream(), password, sample.owner)
        assertEquals(sample.balances, data.balances)
        assertEquals("test-password", data.study?.password)
        assertEquals(0, data.academic.size)
    }

    private fun academic(rows: List<AcademicRow>) =
        AccountBackup(sample.owner, "", emptyList(), emptyList(), emptyList(), emptyList(), academic = rows)

    @Test fun academicDataPreservesNestedDetailsAndDuplicates() {
        val fields = linkedMapOf("座位" to "01", "备注" to "示例")
        val exam = Exam("示例", "期末", "明天", "教学楼", fields)
        val exams = listOf(ExamGroup(false, listOf(exam), listOf("须知")))
        val credits = Credits("4", "2", "0", "2", fields)
        val course = PlanCourse("示例", "AB", "在读", "2", "必修", "第一学期", fields)
        val child = PlanModule("子模块", "", credits, listOf(course, course), emptyList())
        val plan = TrainingPlan("方案", credits, listOf(PlanModule("模块", "", credits, emptyList(), listOf(child))))
        val grades = listOf(null, true, false).map { Grade("示例", "0", it, "2", "", fields) }
        val terms = listOf(GradeTerm("第一学期", grades, "1"))
        val rows = AcademicSection.Exams.encode(exams, 10) + AcademicSection.Plan.encode(plan, 20) +
            AcademicSection.Grades.encode(terms, 30)
        val file = BackupCodec.encode(academic(rows), password)
        val data = BackupCodec.decode(file.inputStream(), password, sample.owner)
        assertEquals(4, data.size)
        val group = AcademicSection.Exams.restore(data.academic)!!.data.single()
        assertEquals(fields, group.entries.single().fields)
        assertEquals("须知", group.notes.single())
        val restored = AcademicSection.Plan.restore(data.academic)!!
        assertEquals(20L, restored.fetchedAt)
        val courses = restored.data.modules.single().children.single().courses
        assertEquals(2, courses.size)
        assertEquals(fields, courses.last().details)
        val term = AcademicSection.Grades.restore(data.academic)!!.data.single()
        assertEquals(listOf(null, true, false), term.entries.map { it.passed })
        assertEquals("0", term.entries.first().score)
    }

    @Test fun failedSemesterKeepsOriginalTimeAndSuccessfulEmptyTermClearsIt() {
        val grade = Grade("示例", "优", true, "3", "4", emptyMap())
        val cache = AcademicSection.Grades
        val old = cache.encode(listOf(GradeTerm("一", listOf(grade), "1"), GradeTerm("二", listOf(grade), "2")), 10)
        val fresh = cache.encode(listOf(GradeTerm("二", emptyList(), "2"), GradeTerm("一", emptyList(), "1", "失败")), 20)
        assertFalse(fresh.any { it.key == "grade:1" })
        val terms = cache.restore(old + fresh)!!.data
        assertEquals("2", terms.first().semester)
        assertEquals(0, terms.first().entries.size)
        assertEquals("优", terms.last().entries.single().score)
        assertNull(terms.first().gpa.average)
        assertEquals("4.00", terms.last().gpa.average?.toPlainString())
        assertFalse(terms.last().problem.isNullOrBlank())
        assertEquals(0, cache.restore(old + cache.encode(emptyList(), 30))!!.data.size)
    }

    @Test fun rejectsInvalidOrDuplicateAcademicRows() {
        val row = AcademicSection.Exams.encode(emptyList(), 10).single()
        for (rows in listOf(
            listOf(row, row),
            listOf(AcademicRow("unknown", 10, row.payload)),
            listOf(AcademicRow("exams", 10, row.payload + 0.toByte())),
            listOf(AcademicRow("plan", 10, byteArrayOf(1))),
        )) assertThrows(BackupFailure::class.java) { BackupCodec.encode(academic(rows), password) }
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
