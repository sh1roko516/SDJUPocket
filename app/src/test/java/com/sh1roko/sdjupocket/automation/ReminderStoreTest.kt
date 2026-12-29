package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.automation.ReminderKind.COURSE
import com.sh1roko.sdjupocket.automation.ReminderKind.ELECTRICITY
import com.sh1roko.sdjupocket.school.SchoolId
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReminderStoreTest {
    private val disk = mutableMapOf<String, String>()
    private var full = false
    private fun open() = ReminderStore(disk::get, { key, value ->
        if (full) throw IOException("full")
        disk[key] = value
    }, { disk.remove(it) })

    private val owner = "private-owner"
    private val at = 1_790_000_000_000L
    private val rule = ReminderRule(enabled = true, threshold = 12.5, hysteresis = 1.5)
    private val settings = ReminderSettings().withRule(ELECTRICITY, rule).withRule(COURSE, rule)
    private val inputs = ReminderInputs(
        courses = listOf(ReminderItem("private-course", at + 1000)),
        power = PowerReading(27.125, at, "private-room"),
    )

    @Test fun executionSurvivesRestartWithoutBusinessDataOrCrossAccountDelivery() {
        val store = open()
        val state = store.saveSettings(owner, settings)
        val result = ReminderEngine.evaluate(owner, state, inputs, at) { true }
        store.save(owner, result.state)
        val raw = disk.values.single()
        assertFalse(disk.keys.single().contains(owner))
        for (field in listOf(owner, "private-course", "private-room", "27.125")) assertFalse(field in raw)
        assertEquals(result.state, open().read(owner))
        assertFalse(open().read("B").settings.active)
        assertThrows(IllegalArgumentException::class.java) { store.save("B", result.state) }
        val restarted = ReminderEngine.evaluate(owner, open().read(owner), inputs, at + 1) { error("replayed") }
        assertEquals(ReminderReason.DUPLICATE, restarted.records[COURSE]?.reason)
        store.saveSettings("B", settings)
        store.clear(owner)
        assertFalse(open().read(owner).settings.active)
        assertTrue(open().read("B").settings.active)
    }

    @Test fun interruptedDispatchKeepsOnlyPostedTokensAndCountsThemAgainstTheBudget() {
        val store = open()
        val initial = store.saveSettings(owner, settings.withRule(COURSE, rule.copy(dailyLimit = 2)))
        val events = inputs.copy(courses = List(3) { ReminderItem("lesson-$it", at + 1000 + it) })
        val pending = initial.forSchool(SchoolId("other"))
        val failure = CancellationException("school changed")
        var posts = 0
        assertSame(failure, assertThrows(CancellationException::class.java) {
            ReminderReceipts.run(initial, at, { store.save(owner, it) }) { receipts ->
                ReminderEngine.evaluate(owner, pending, events, at, receipts = receipts) {
                    if (posts == 1) throw failure
                    posts++
                    true
                }
            }
        })
        val recovered = open().read(owner)
        assertEquals(initial.courseSchool, recovered.courseSchool)
        assertEquals(initial.last, recovered.last)
        assertEquals(1, recovered.deliveries.size)
        assertEquals(at, recovered.evaluatedAt)
        val resumed = ReminderEngine.evaluate(owner, recovered, events, at + 1) {
            assertEquals("lesson-1", it.item!!.id)
            posts++
            true
        }
        assertEquals(2, posts)
        assertEquals(2, resumed.state.deliveries.size)
        assertTrue(open().read("other").deliveries.isEmpty())
    }

    @Test fun invalidationBeforeFinalSaveConsumesOnlyAnActuallyDeliveredPowerCrossing() {
        val store = open()
        val initial = store.saveSettings(owner, settings)
        val first = ReminderEngine.evaluate(owner, initial, inputs, at) { true }
        store.save(owner, first.state)
        val low = inputs.copy(power = inputs.power!!.copy(value = 1.0, measuredAt = at + 1))
        assertThrows(IllegalArgumentException::class.java) {
            ReminderReceipts.run(first.state, at + 1, { store.save(owner, it) }) { receipts ->
                ReminderEngine.evaluate(owner, first.state, low, at + 1, receipts = receipts) {
                    assertEquals(ELECTRICITY, it.kind)
                    true
                }
                throw IllegalArgumentException("obsolete revision")
            }
        }
        val recovered = open().read(owner)
        assertEquals(first.state.last, recovered.last)
        assertEquals(2, recovered.deliveries.size)
        assertFalse(recovered.power!!.armed)
        assertNull(recovered.power.pendingAt)
        val steady = ReminderEngine.evaluate(owner, recovered, low, at + 2) { error("crossing replayed") }
        val reset = low.copy(power = low.power!!.copy(value = rule.threshold + rule.hysteresis, measuredAt = at + 3))
        val armed = ReminderEngine.evaluate(owner, steady.state, reset, at + 3) { error("recovery alerted") }
        assertTrue(armed.state.power!!.armed)
        val again = low.copy(power = low.power.copy(measuredAt = at + 4))
        val sent = ReminderEngine.evaluate(owner, armed.state, again, at + 4) { it.kind == ELECTRICITY }
        assertEquals(ReminderReason.SENT, sent.records[ELECTRICITY]?.reason)
        assertEquals(2, sent.state.deliveries.values.count { it.kind == ELECTRICITY })
    }

    @Test fun failedOrPreviewedActionsDoNotCheckpointAndAccountRevocationCannotBeBypassed() {
        val store = open()
        val initial = store.saveSettings(owner, settings)
        var attempts = 0
        val interrupted = CancellationException("interrupted")
        for (preview in listOf(true, false)) {
            assertSame(interrupted, assertThrows(CancellationException::class.java) {
                ReminderReceipts.run(initial, at, { attempts++ }) { receipts ->
                    ReminderEngine.evaluate(owner, initial, inputs, at, preview = preview, receipts = receipts) { false }
                    throw interrupted
                }
            })
        }
        assertEquals(0, attempts)
        val revoked = CancellationException("signed out")
        assertSame(interrupted, assertThrows(CancellationException::class.java) {
            ReminderReceipts.run(initial, at, { throw revoked }) { receipts ->
                ReminderEngine.evaluate(owner, initial, inputs, at, receipts = receipts) { true }
                throw interrupted
            }
        })
        assertSame(revoked, interrupted.suppressed.single())
        assertEquals(initial, open().read(owner))
        ReminderReceipts.run(initial, at, { error("extra write") }) { receipts ->
            ReminderEngine.evaluate(owner, initial, inputs, at, receipts = receipts) { true }
                .also { store.save(owner, it.state) }
        }
        assertEquals(1, open().read(owner).deliveries.size)
    }

    @Test fun malformedFutureAndWrongOwnerFilesRemainInactiveAndAreNotOverwrittenOnRead() {
        val state = open().saveSettings(owner, settings)
        val key = state.ownerScope
        val raw = disk.getValue(key)
        for (bad in listOf(
            "{",
            JSONObject(raw).put("schema", 2).toString(),
            JSONObject(raw).put("scope", reminderDigest("B")).toString(),
            JSONObject(raw).put("evaluatedAt", "0").toString(),
            " ".repeat(ReminderCodec.MAX_BYTES) + raw,
        )) {
            disk[key] = bad
            assertFalse(open().read(owner).settings.active)
            assertEquals(bad, disk[key])
        }
        disk[key] = raw
        full = true
        assertThrows(IOException::class.java) { open().saveSettings(owner, settings.copy(paused = true)) }
        assertEquals(state, open().read(owner))
    }

    @Test fun backupCarriesOnlyRulesAndRequiresExplicitReactivation() {
        val quiet = rule.copy(quietStart = 1330, quietEnd = 420, dailyLimit = 2)
        val json = ReminderCodec.encodeSettings(settings.withRule(ELECTRICITY, quiet))
        assertEquals(setOf("schema", "paused", "rules"), json.keys().asSequence().toSet())
        val restored = ReminderCodec.decodeSettings(JSONObject(json.toString()))!!
        assertFalse(restored.active)
        assertEquals(quiet.copy(enabled = false), restored.rule(ELECTRICITY))
        assertEquals(rule.copy(enabled = false), restored.rule(COURSE))
        assertTrue(restored.rules.values.none { it.enabled })
    }

    @Test fun invalidRulesAndCoercedBackupTypesAreRejected() {
        for ((key, value) in listOf(
            "enabled" to "true", "threshold" to 0, "hysteresis" to -1,
            "dailyLimit" to 0, "dailyLimit" to 1.5, "dailyLimit" to 51,
            "quietStart" to 480, "quietEnd" to 1440,
        )) {
            val json = ReminderCodec.encodeSettings(settings)
            json.getJSONObject("rules").getJSONObject("ELECTRICITY").put(key, value)
            assertNull(ReminderCodec.decodeSettings(json))
        }
        for (invalid in listOf(
            rule.copy(threshold = Double.NaN), rule.copy(hysteresis = Double.POSITIVE_INFINITY),
            rule.copy(quietStart = 60, quietEnd = 60), rule.copy(quietStart = -1, quietEnd = 60),
        )) {
            assertFalse(invalid.valid)
            assertThrows(IllegalArgumentException::class.java) {
                open().saveSettings(owner, settings.withRule(ELECTRICITY, invalid))
            }
        }
        assertTrue(disk.isEmpty())
    }

    @Test fun editingQuietHoursCanReleaseAPendingWarningButDisablingResetsIt() {
        val store = open()
        val start = java.time.Instant.ofEpochMilli(at).atZone(ReminderEngine.DEFAULT_ZONE).hour * 60
        val quiet = rule.copy(quietStart = start, quietEnd = (start + 120) % 1440)
        val initial = store.saveSettings(owner, settings.withRule(ELECTRICITY, quiet))
        val high = ReminderEngine.evaluate(owner, initial, inputs, at) { true }
        val low = inputs.copy(power = inputs.power!!.copy(value = 9.0, measuredAt = at + 1))
        val blocked = ReminderEngine.evaluate(owner, high.state, low, at + 1) { error("quiet") }
        store.save(owner, blocked.state)
        val edited = store.saveSettings(owner, settings)
        assertNotNull(edited.power?.pendingAt)
        val result = ReminderEngine.evaluate(owner, edited, low, at + 2) { it.kind == ELECTRICITY }
        assertEquals(ReminderReason.SENT, result.records[ELECTRICITY]?.reason)
        for (change in listOf(
            settings.copy(paused = true),
            settings.withRule(ELECTRICITY, rule.copy(enabled = false)),
            settings.withRule(ELECTRICITY, rule.copy(threshold = 15.0)),
        )) {
            store.save(owner, blocked.state)
            val changed = store.saveSettings(owner, change)
            assertNull(changed.power)
            assertEquals(blocked.state.deliveries, changed.deliveries)
            val active = store.saveSettings(owner, settings)
            ReminderEngine.evaluate(owner, active, low, at + 2) { error("replayed") }
        }
    }
}
