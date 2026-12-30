package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.automation.ReminderCodec
import com.sh1roko.sdjupocket.automation.ReminderSettings
import com.sh1roko.sdjupocket.automation.Routine
import com.sh1roko.sdjupocket.data.local.DadaStyle
import com.sh1roko.sdjupocket.data.local.SchoolTimestamps
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.local.UserSettings
import com.sh1roko.sdjupocket.data.local.WidgetAppearance
import com.sh1roko.sdjupocket.data.local.WidgetOption
import com.sh1roko.sdjupocket.core.common.boundedJsonObject
import com.sh1roko.sdjupocket.data.local.db.AcademicRow
import com.sh1roko.sdjupocket.data.local.db.ExamTables
import com.sh1roko.sdjupocket.data.repository.LocalSchedulesCodec
import com.sh1roko.sdjupocket.data.mapping.validate
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.SchedulePayload
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRuleCodec
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.workspace.WorkspaceCodec
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.time.LocalDate
import java.time.LocalTime
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject
import org.json.JSONTokener

internal data class CourseBackup(
    val term: String,
    val fetchedAt: Long,
    val payload: String,
    /** For the local export summary only. The archive wire format stays unchanged. */
    val compacted: Boolean = false,
)

// Keep the password out of generated toString() and saved UI state.
internal class AccountBackup(
    val owner: String,
    val room: String,
    val readings: List<ElecReading>,
    val transactions: List<CardTx>,
    val balances: List<BalanceSnapshot>,
    val courses: List<CourseBackup>,
    val study: StudyCredentials? = null,
    val legacyStudy: Boolean = false,
    val academic: List<AcademicRow> = emptyList(),
    val appearance: UserSettings? = null,
    val rules: List<ScheduleRule> = emptyList(),
    val workspace: WorkspaceState? = null,
    val reminders: ReminderSettings? = null,
    /** Local export summary only. Never serialized into the archive. */
    val omittedGradeTerms: Int = 0,
    val omittedFutureTerms: Int = 0,
    val school: SchoolId = SchoolId.Sdju,
    val examTables: ExamTables = ExamTables.EMPTY,
) {
    val size get() = readings.size + transactions.size + balances.size + courses.size + academic.size + rules.size + examTables.count

    val hasTables get() = examTables.count > 0 || courses.any { course ->
        course.term.startsWith(LocalSchedulesCodec.PREFIX) && try {
            boundedJsonObject(course.payload, maxDepth = 4).has("table")
        } catch (_: IllegalArgumentException) {
            false // schedule preflight handles unreadable terms independently
        }
    }

    // Older archives only carried the overview. Reuse the stable migration IDs on every import.
    fun workspaceForRestore(): WorkspaceState? =
        workspace ?: appearance?.let { WorkspaceState.migrate(it.overview) }

    fun checkOwner(current: String, school: SchoolId = SchoolId.Sdju) =
        checkBackupOwner(owner, this.school, current, school)

    /** Keep snapshot creation cheap. The writer validates payloads before opening the destination. */
    fun checkScope() {
        if (school != SchoolId.Sdju) {
            if (room.isNotEmpty() || readings.isNotEmpty() || transactions.isNotEmpty() || balances.isNotEmpty() ||
                study != null || legacyStudy || appearance != null || workspace != null || reminders != null
            ) throw BackupFailure("当前学校仅支持备份和恢复课表、课程规则与教务记录")
        }
        if (omittedFutureTerms !in 0..omittedGradeTerms || (omittedGradeTerms > 0 && academic.none { it.key == "grades" })) {
            throw BackupFailure("备份中的成绩目录信息无效")
        }
    }

    /** Check before opening a destination or applying any part of an older archive. */
    fun checkAcademicTimes(latest: Long = SchoolTimestamps.latest()) {
        if (academic.any { it.fetchedAt > latest }) {
            throw BackupFailure.invalidAcademicTime()
        }
    }

    /** Merge plans can be constructed directly, without passing through the archive reader. */
    fun checkContents() {
        checkScope()
        if (academic.isEmpty()) return
        if (academic.size > AcademicRow.MAX_ROWS || academic.mapTo(hashSetOf()) { it.key }.size != academic.size) {
            throw BackupFailure("教务记录过多或包含重复数据")
        }
        try {
            academic.forEach { it.validate() }
        } catch (_: IOException) {
            throw BackupFailure("教务记录不完整或已损坏")
        } catch (_: IllegalArgumentException) {
            throw BackupFailure("教务记录格式无效")
        }
    }
}

private fun checkBackupOwner(owner: String, school: SchoolId, current: String, expectedSchool: SchoolId) {
    if (school != expectedSchool) throw BackupFailure("备份属于其他学校，未导入任何数据")
    if (current.isBlank() || current != owner) throw BackupFailure("备份属于其他校园账号，未导入任何数据")
}

internal class BackupFailure(message: String, val maySkipFutureHistory: Boolean = false) : Exception(message) {
    companion object {
        fun invalidAcademicTime() = BackupFailure("教务记录的采集时间异常，请核对设备时间并刷新教务数据后重试")
    }
}

/** Authenticated magic/version + salt + nonce + encrypted, length-prefixed fields + GCM tag. */
internal object BackupCodec {
    const val MAX_COURSES = 128
    private val legacy = "SDJUPKT\u0001".toByteArray()
    private val v2 = "SDJUPKT\u0002".toByteArray()
    private val v3 = "SDJUPKT\u0003".toByteArray()
    private val magic = "SDJUPKT\u0004".toByteArray()
    private val withImages = "SDJUPKT\u0005".toByteArray()
    private val withRules = "SDJUPKT\u0006".toByteArray()
    private val withDada = "SDJUPKT\u0007".toByteArray()
    private val withWidgets = "SDJUPKT\u0008".toByteArray()
    private val withWidgetContent = "SDJUPKT\u0009".toByteArray()
    private val withWorkspace = "SDJUPKT\u000a".toByteArray()
    private val withReminders = "SDJUPKT\u000b".toByteArray()
    private val withPluginSettings = "SDJUPKT\u000c".toByteArray()
    // Base layouts v13 and v14 carry an explicit non-SDJU school. v14 adds a nonempty academic list.
    private val schoolSchedule = "SDJUPKT\u000d".toByteArray()
    private val schoolAcademic = "SDJUPKT\u000e".toByteArray()
    // v15–v17 use the SDJU v12 layout with workspace schema 3–5 and optional reminders.
    private val withScheduleView = "SDJUPKT\u000f".toByteArray()
    private val withNavigation = "SDJUPKT\u0010".toByteArray()
    private val withCardWidths = "SDJUPKT\u0011".toByteArray()
    // v18 accepts any supported workspace and requires reminder schema 2 (at least one routine).
    private val withRoutines = "SDJUPKT\u0012".toByteArray()
    // v19 carries workspace schema 6 with optional reminders, including routines.
    private val withPresentations = "SDJUPKT\u0013".toByteArray()
    // v20 authenticates the base layout code and adds the bounded exam layer after the owner.
    // Table-only schedule backups also use v20 so older readers cannot silently skip an entire term.
    private val withTables = "SDJUPKT\u0014".toByteArray()
    private fun ByteArray.requiresReminders() = contentEquals(withReminders) || contentEquals(withRoutines)
    private fun ByteArray.hasOptionalReminders() =
        contentEquals(withPluginSettings) || contentEquals(withScheduleView) ||
            contentEquals(withNavigation) || contentEquals(withCardWidths) || contentEquals(withPresentations)
    private fun ByteArray.hasWorkspace() =
        contentEquals(withWorkspace) || requiresReminders() || hasOptionalReminders()
    private fun ByteArray.hasWidgetContent() = contentEquals(withWidgetContent) || hasWorkspace()
    private fun ByteArray.hasWidgets() = contentEquals(withWidgets) || hasWidgetContent()
    private fun ByteArray.hasRules() = contentEquals(withRules) || contentEquals(withDada) || hasWidgets()
    private fun ByteArray.hasSchool() = contentEquals(schoolSchedule) || contentEquals(schoolAcademic)
    private fun ByteArray.hasLengthPrefix() = contentEquals(withTables) || contentEquals(withImages) || hasRules() || hasSchool()

    // Use the earliest format that can preserve all selected settings.
    private fun WorkspaceState.version(reminders: Boolean) = when {
        hasCardWidths -> withCardWidths
        hasNavigation -> withNavigation
        hasScheduleView -> withScheduleView
        hasPluginSettings -> withPluginSettings
        reminders -> withReminders
        else -> withWorkspace
    }

    private fun AccountBackup.version(images: Boolean) = when {
        school != SchoolId.Sdju -> if (academic.isEmpty()) schoolSchedule else schoolAcademic
        workspace?.hasPresentations == true -> withPresentations
        !reminders?.routines.isNullOrEmpty() -> withRoutines
        workspace != null -> workspace.version(reminders != null)
        appearance != null && appearance.widgets.changes.isNotEmpty() -> withWidgetContent
        appearance != null && appearance.widgets != WidgetAppearance() -> withWidgets
        appearance?.dada != null -> withDada
        rules.isNotEmpty() -> withRules
        images -> withImages
        else -> magic
    }
    private const val SALT = 16
    private const val NONCE = 12
    private const val TAG = 16
    const val MAX_BYTES = 16 * 1024 * 1024
    const val MAX_ROWS = 100_000
    private const val MAX_REMINDER_SETTINGS = 4 * 1024
    private const val MAX_SCHOOL_BYTES = 64
    private val roomNumber = Regex("[0-9]{6}")

    private class LimitedBytes : ByteArrayOutputStream() {
        fun encrypt(cipher: Cipher, header: ByteArray): ByteArray {
            return try {
                val output = header.copyOf(header.size + cipher.getOutputSize(size()))
                val length = cipher.doFinal(buf, 0, size(), output, header.size)
                check(length == output.size - header.size)
                output
            } finally {
                buf.fill(0)
            }
        }

        private fun checkSize(length: Int) {
            if (length > MAX_BYTES - size()) throw BackupFailure("备份文件超过 16 MB 限制")
        }
        override fun write(b: Int) {
            checkSize(1)
            super.write(b)
        }
        override fun write(b: ByteArray, off: Int, len: Int) {
            checkSize(len)
            super.write(b, off, len)
        }
    }

    private fun cipher(mode: Int, password: CharArray, salt: ByteArray, nonce: ByteArray, version: ByteArray): Cipher {
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
                updateAAD(version)
            }
        } finally {
            key.fill(0)
        }
    }

    fun encode(data: AccountBackup, password: CharArray): ByteArray {
        val buffer = ByteArrayOutputStream()
        write(data, password, null, {}) { buffer }
        return buffer.toByteArray()
    }

    fun write(
        data: AccountBackup,
        password: CharArray,
        files: WallpaperFiles?,
        checkActive: () -> Unit,
        open: () -> OutputStream,
    ) {
        if (data.school != SchoolId.Sdju && files != null) throw BackupFailure("当前学校不支持备份壁纸")
        data.checkAcademicTimes()
        files?.let(WallpaperAttachment::create).use { images ->
            val version = if (data.hasTables) withTables else data.version(images != null)
            val records = encodeData(data, password, images, version)
            checkActive()
            DataOutputStream(open()).use { output ->
                checkActive()
                if (version.hasLengthPrefix()) {
                    output.write(records, 0, magic.size)
                    output.writeInt(records.size)
                    output.write(records, magic.size, records.size - magic.size)
                    if (images != null && files != null) images.write(files, output, checkActive)
                } else output.write(records)
            }
            // A document provider may block in open, write or close during an account switch.
            checkActive()
        }
    }

    private fun encodeData(data: AccountBackup, password: CharArray, images: WallpaperAttachment?, envelope: ByteArray): ByteArray {
        val version = data.version(images != null)
        require(password.size in 8..128 && password.any { !it.isWhitespace() })
        val buffer = LimitedBytes()
        try {
            validate(data)
            DataOutputStream(buffer).apply {
                val tables = envelope.contentEquals(withTables)
                if (tables) writeByte(version.last().toInt())
                if (version.hasSchool()) {
                    field(data.school.value, MAX_SCHOOL_BYTES)
                    field(data.owner)
                    if (tables) writeTableLayer(data.examTables)
                    writeCourses(data.courses)
                    writeRules(data.rules, data.school)
                    if (version.contentEquals(schoolAcademic)) writeAcademic(data.academic)
                    return@apply
                }
                writeData(data, tables)
                if (version.hasWidgets()) {
                    val appearance = requireNotNull(data.appearance)
                    writeUTF(appearance.dada?.encode().orEmpty())
                    writeBoolean(appearance.widgets.monet)
                    writeBoolean(appearance.widgets.showIcons)
                    if (version.hasWidgetContent()) writeUTF(appearance.widgets.encode())
                } else data.appearance?.dada?.let { writeUTF(it.encode()) }
                if (version.hasRules()) {
                    writeRules(data.rules, data.school)
                    data.workspace?.let { field(WorkspaceCodec.encode(it), WorkspaceCodec.MAX_BYTES) }
                    if (version.hasOptionalReminders()) writeBoolean(data.reminders != null)
                    data.reminders?.let { field(ReminderCodec.encodeSettings(it).toString(), MAX_REMINDER_SETTINGS) }
                    writeBoolean(images != null)
                }
                images?.header(this)
            }
        } catch (failure: BackupFailure) {
            throw failure
        } catch (_: java.io.IOException) {
            throw BackupFailure("本地缓存不完整，请刷新后重新导出")
        } catch (_: RuntimeException) {
            throw BackupFailure("当前数据无法导出，可能超出备份格式限制")
        }
        val random = SecureRandom()
        val salt = ByteArray(SALT).also(random::nextBytes)
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        val header = envelope + salt + nonce
        if (buffer.size() > MAX_BYTES - header.size - TAG) throw BackupFailure("备份文件超过 16 MB 限制")
        return buffer.encrypt(cipher(Cipher.ENCRYPT_MODE, password, salt, nonce, envelope), header)
    }

    private fun DataOutputStream.writeTableLayer(tables: ExamTables) {
        val bytes = tables.encode()
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataOutputStream.writeData(data: AccountBackup, tables: Boolean) {
        field(data.owner)
        if (tables) writeTableLayer(data.examTables)
        field(data.room)
        writeInt(data.readings.size)
        data.readings.forEach {
            field(it.roomId)
            field(it.date)
            writeDouble(it.yesterdayUsage)
            writeBoolean(it.balance != null)
            it.balance?.let(::writeDouble)
        }
        writeInt(data.transactions.size)
        data.transactions.forEach {
            field(it.txId)
            field(it.time)
            field(it.merchant)
            writeDouble(it.amount)
            field(it.type)
        }
        writeInt(data.balances.size)
        data.balances.forEach {
            field(it.date)
            writeDouble(it.balance)
        }
        writeCourses(data.courses)
        writeInt(if (data.study == null) 0 else 2)
        data.study?.let {
            field(it.account)
            field(it.password)
        }
        writeAcademic(data.academic)
        writeAppearance(data.appearance)
    }

    private fun DataOutputStream.writeAcademic(rows: List<AcademicRow>) {
        writeInt(rows.size)
        rows.forEach {
            field(it.key, 32)
            writeLong(it.fetchedAt)
            writeInt(it.payload.size)
            write(it.payload)
        }
    }

    private fun DataOutputStream.writeCourses(courses: List<CourseBackup>) {
        writeInt(courses.size)
        courses.forEach {
            field(it.term)
            writeLong(it.fetchedAt)
            field(it.payload, SchedulePayload.MAX_BYTES)
        }
    }

    private fun DataOutputStream.writeRules(rules: List<ScheduleRule>, school: SchoolId) {
        val slots = ScheduleRuleCodec.storageSlots(school)
        writeInt(rules.size)
        for (rule in rules) {
            val bytes = ScheduleRuleCodec.encode(rule, slots)
            writeInt(bytes.size)
            write(bytes)
        }
    }

    fun decode(
        source: InputStream,
        password: CharArray,
        owner: String,
        destination: File? = null,
        checkActive: () -> Unit = {},
        onImages: (WallpaperFiles) -> Unit = {},
    ) = decodeForSchool(source, password, owner, SchoolId.Sdju, destination, checkActive, onImages)

    fun decodeForSchool(
        source: InputStream,
        password: CharArray,
        owner: String,
        school: SchoolId,
        destination: File? = null,
        checkActive: () -> Unit = {},
        onImages: (WallpaperFiles) -> Unit = {},
    ): AccountBackup {
        val input = DataInputStream(source)
        try {
            val version = ByteArray(magic.size).also { input.readFully(it) }
            val bytes = if (version.hasLengthPrefix()) {
                val size = input.readInt()
                if (size !in (magic.size + SALT + NONCE + TAG + 1)..MAX_BYTES) {
                    throw BackupFailure("备份数据长度无效")
                }
                version.copyOf(size).also { input.readFully(it, version.size, size - version.size) }
            } else LimitedBytes().also {
                it.write(version)
                input.copyTo(it)
            }.toByteArray()
            val (data, attachment) = decodeData(bytes, password, owner, school)
            if (attachment != null) {
                attachment.use { it.read(input, destination, checkActive)?.let(onImages) }
            } else if (version.hasLengthPrefix() && input.read() != -1) {
                throw BackupFailure("备份末尾包含多余数据")
            }
            return data
        } catch (_: EOFException) {
            throw BackupFailure("备份文件不完整，请重新导出")
        }
    }

    private fun decodeData(
        bytes: ByteArray,
        password: CharArray,
        owner: String,
        school: SchoolId,
    ): Pair<AccountBackup, WallpaperAttachment?> {
        val offset = magic.size + SALT + NONCE
        val envelope = bytes.copyOf(magic.size)
        val tables = envelope.contentEquals(withTables)
        if (bytes.size <= offset + TAG || !envelope.copyOf(magic.size - 1).contentEquals(magic.copyOf(magic.size - 1)) ||
            envelope.last().toInt() !in 1..20) {
            throw BackupFailure("文件不完整或备份版本不支持")
        }
        val salt = bytes.copyOfRange(magic.size, magic.size + SALT)
        val nonce = bytes.copyOfRange(magic.size + SALT, offset)
        val plain = cipher(Cipher.DECRYPT_MODE, password, salt, nonce, envelope)
            .doFinal(bytes, offset, bytes.size - offset)
        try {
            return DataInputStream(ByteArrayInputStream(plain)).run {
                val version = if (!tables) envelope else magic.copyOf().also {
                    it[it.lastIndex] = readByte().also { tag -> require(tag.toInt() in 4..19) }
                }
                val scoped = version.hasSchool()
                val old = version.contentEquals(legacy)
                val hasImages = version.contentEquals(withImages)
                val hasRules = version.hasRules()
                val hasAppearance = hasRules || hasImages || version.contentEquals(magic)
                val hasAcademic = hasAppearance || version.contentEquals(v3)
                // Authenticate first, then verify both identifiers before reading any other account data.
                val savedSchool = if (scoped) {
                    SchoolId(field(MAX_SCHOOL_BYTES)).also { require(it != SchoolId.Sdju) }
                } else SchoolId.Sdju
                val savedOwner = field()
                checkBackupOwner(savedOwner, savedSchool, owner, school)
                val examTables = if (tables) {
                    val length = readInt()
                    require(length in 1..minOf(available(), ExamTables.MAX_BYTES))
                    ExamTables.decode(ByteArray(length).also { readFully(it) })
                } else ExamTables.EMPTY
                val data = if (scoped) AccountBackup(
                    owner = savedOwner, examTables = examTables, school = savedSchool,
                    room = "", readings = emptyList(), transactions = emptyList(), balances = emptyList(),
                    courses = readCourses(), rules = readRules(savedSchool),
                    academic = if (version.contentEquals(schoolAcademic)) {
                        readAcademic().also { require(it.isNotEmpty()) }
                    } else emptyList(),
                ) else AccountBackup(
                    owner = savedOwner, examTables = examTables,
                    room = field(),
                    readings = rows { ElecReading(field(), field(), readDouble(), if (readBoolean()) readDouble() else null) },
                    transactions = rows { CardTx(field(), field(), field(), readDouble(), field()) },
                    balances = rows { BalanceSnapshot(field(), readDouble()) },
                    courses = readCourses(),
                    study = if (old) null else when (readInt()) {
                        0 -> null
                        2 -> StudyCredentials(field(), field())
                        else -> throw BackupFailure("学习通账号数据无效")
                    },
                    // Old cookies are not passwords. Consume the fields without restoring a session.
                    legacyStudy = old && rows(4) { field() }.also { values ->
                        require(values.isEmpty() || (values.size == 4 && values.any(String::isNotBlank)))
                        require(values.all { value -> value.all { it.code in 32..126 } })
                    }.isNotEmpty(),
                    academic = if (hasAcademic) readAcademic() else emptyList(),
                    appearance = when {
                        version.hasWidgets() -> requireNotNull(readAppearance()).copy(
                            dada = readUTF().takeIf { it.isNotEmpty() }?.let { DadaStyle.decode(it) },
                            widgets = WidgetAppearance(
                                monet = readBoolean(), showIcons = readBoolean(),
                                changes = if (version.hasWidgetContent()) WidgetOption.decode(readUTF()) else emptySet(),
                            ),
                        )
                        version.contentEquals(withDada) -> requireNotNull(readAppearance()).copy(dada = DadaStyle.decode(readUTF()))
                        hasAppearance -> readAppearance()
                        else -> null
                    },
                    rules = if (hasRules) readRules(savedSchool) else emptyList(),
                    workspace = if (version.hasWorkspace()) {
                        WorkspaceCodec.decodeBackup(field(WorkspaceCodec.MAX_BYTES))
                    } else null,
                    reminders = when {
                        version.requiresReminders() -> readReminders()
                        version.hasOptionalReminders() && readBoolean() -> readReminders()
                        else -> null
                    },
                )
                // Check both inner formats together to prevent an older envelope from claiming new features.
                require(data.hasTables == tables)
                if (version.hasWorkspace()) require(version.contentEquals(data.version(images = false)))
                validate(data)
                val attachment = if (hasImages || (hasRules && readBoolean())) WallpaperAttachment.parse(this) else null
                if (tables) require(version.contentEquals(data.version(images = attachment != null)))
                require(available() == 0)
                data to attachment
            }
        } catch (failure: BackupFailure) {
            throw failure
        } catch (_: Exception) {
            throw BackupFailure("备份内容无效或已损坏")
        } finally {
            plain.fill(0)
        }
    }

    private fun DataInputStream.readCourses() = rows(MAX_COURSES) {
        CourseBackup(field(), readLong(), field(SchedulePayload.MAX_BYTES))
    }

    private fun DataInputStream.readRules(school: SchoolId) = rows {
        val length = readInt()
        require(length in 1..minOf(ScheduleRuleCodec.MAX_BYTES, available()))
        ScheduleRuleCodec.decode(ByteArray(length).also { readFully(it) }, ScheduleRuleCodec.storageSlots(school))
    }

    private fun DataInputStream.readAcademic() = rows(AcademicRow.MAX_ROWS) {
        val key = field(32)
        val time = readLong()
        val length = readInt()
        require(length in 1..minOf(AcademicRow.MAX_BYTES, available()))
        AcademicRow(key, time, ByteArray(length).also { readFully(it) })
    }

    private fun DataInputStream.readReminders(): ReminderSettings {
        val raw = field(MAX_REMINDER_SETTINGS)
        // Base settings and three rules, then one list and three containers per routine.
        require('\u0000' !in raw && raw.count { it == '{' || it == '[' } <= 6 + 3 * Routine.MAX_RULES)
        val input = JSONTokener(raw)
        val settings = requireNotNull(ReminderCodec.decodeSettings(JSONObject(input)))
        require(input.nextClean() == '\u0000')
        return settings
    }

    private fun DataOutputStream.field(value: String, limit: Int = 65536) {
        val bytes = value.toByteArray()
        require(bytes.size <= limit)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.field(limit: Int = 65536): String {
        val length = readInt()
        require(length in 0..minOf(limit, available()))
        return ByteArray(length).also { readFully(it) }.decodeToString(throwOnInvalidSequence = true)
    }

    private inline fun <T> DataInputStream.rows(limit: Int = MAX_ROWS, readRow: () -> T): List<T> {
        val count = readInt()
        require(count in 0..minOf(limit, available() / 4))
        return List(count) { readRow() }
    }

    private fun validate(data: AccountBackup) {
        data.checkContents()
        require(data.owner.isNotBlank() && data.size <= MAX_ROWS && data.courses.size <= MAX_COURSES)
        require(data.room.isEmpty() || (roomNumber.matches(data.room) && data.readings.any { it.roomId == data.room }))
        data.readings.forEach {
            LocalDate.parse(it.date)
            require(it.yesterdayUsage.isFinite() && it.balance?.isFinite() != false && it.roomId.length <= 64)
        }
        data.transactions.forEach {
            require(it.txId.isNotBlank() && it.amount.isFinite() && it.time.length == 16 && it.time[10] == ' ')
            LocalDate.parse(it.time.take(10))
            LocalTime.parse(it.time.takeLast(5))
        }
        data.balances.forEach {
            LocalDate.parse(it.date)
            require(it.balance.isFinite())
        }
        require(data.workspace == null || data.appearance != null)
        require(data.reminders == null || data.workspace != null)
        data.appearance?.dada?.let { require(DadaStyle.decode(it.encode()) == it) }
        require(data.rules.distinctBy { it.id }.size == data.rules.size)
        data.courses.forEach { require(it.term.isNotBlank() && it.fetchedAt > 0 && it.payload.isNotBlank()) }
    }
}
