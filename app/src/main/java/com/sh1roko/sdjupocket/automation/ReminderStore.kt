package com.sh1roko.sdjupocket.automation

import android.content.Context
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.io.File
import java.io.FileNotFoundException

/** IO only. The host serializes read/evaluate/save with rule edits and sign-out. */
internal class ReminderStore(
    private val readText: (String) -> String?,
    private val writeText: (String, String) -> Unit,
    private val remove: (String) -> Unit,
) {
    fun read(owner: String): ReminderState {
        val scope = key(owner)
        return readText(scope)?.let { ReminderCodec.decodeState(it, scope) }
            ?: ReminderState(ownerScope = scope)
    }

    fun save(owner: String, state: ReminderState) {
        val scope = key(owner)
        require(scope == state.ownerScope)
        writeText(scope, ReminderCodec.encodeState(state))
    }

    fun saveSettings(owner: String, settings: ReminderSettings): ReminderState {
        val previous = read(owner)
        val old = previous.settings.rule(ReminderKind.ELECTRICITY)
        val rule = settings.rule(ReminderKind.ELECTRICITY)
        val keepPower = !settings.paused && rule.enabled && old.enabled &&
            old.threshold == rule.threshold && old.hysteresis == rule.hysteresis
        val routines = settings.routines.associateBy { it.id }
        val unchanged = settings.paused == previous.settings.paused
        // Keep sent tokens and the daily budget even after a disable/enable cycle.
        val updated = previous.copy(
            settings = settings,
            power = previous.power.takeIf { keepPower },
            last = previous.last.filterKeys { kind ->
                unchanged && settings.rule(kind) == previous.settings.rule(kind)
            },
            routineRecords = previous.routineRecords.filterKeys { id ->
                unchanged && routines[id] in previous.settings.routines
            },
            // Editing a rule invalidates the projection but must not repeat today's action.
            routineRuns = previous.routineRuns.filterKeys(routines::containsKey),
        )
        save(owner, updated)
        return updated
    }

    fun clear(owner: String) = remove(key(owner))

    private fun key(owner: String): String {
        require(owner.isNotBlank())
        return reminderDigest(owner)
    }

    companion object {
        fun create(context: Context, publish: (() -> Unit) -> Unit = { it() }): ReminderStore {
            val directory = File(context.noBackupFilesDir, "reminders-v1")
            fun file(scope: String) = File(directory, scope)
            return ReminderStore(
                readText = { scope ->
                    try {
                        file(scope).inputStream().use { input ->
                            if (input.channel.size() > ReminderCodec.MAX_BYTES) null
                            else input.readBytes().toString(Charsets.UTF_8)
                        }
                    } catch (_: FileNotFoundException) {
                        null
                    }
                },
                writeText = { scope, text ->
                    val target = file(scope)
                    if (!directory.isDirectory && !directory.mkdirs()) throw java.io.IOException()
                    val staging = file("$scope.tmp")
                    try {
                        staging.outputStream().use { out ->
                            out.write(text.toByteArray())
                            out.fd.sync()
                        }
                        publish { Files.move(staging.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING) }
                    } finally {
                        staging.delete()
                    }
                },
                remove = { scope -> file(scope).delete() },
            )
        }
    }
}
