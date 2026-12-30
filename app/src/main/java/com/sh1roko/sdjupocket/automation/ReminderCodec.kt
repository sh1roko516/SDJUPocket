package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.school.SchoolId
import org.json.JSONException
import org.json.JSONObject

/** Backups contain only rules. The private file also contains account-scoped execution cursors. */
internal object ReminderCodec {
    const val MAX_BYTES = 256 * 1024
    private const val LEGACY = 1
    private const val WITH_ROUTINES = 2
    private const val MAX_DELIVERIES = 1024
    private val digest = Regex("[0-9a-f]{64}")
    private val ReminderSettings.schema get() = if (routines.isEmpty()) LEGACY else WITH_ROUTINES

    fun encodeSettings(settings: ReminderSettings): JSONObject {
        require(settings.valid)
        val rules = JSONObject()
        for (kind in ReminderKind.entries) {
            val rule = settings.rule(kind)
            rules.put(kind.name, JSONObject().apply {
                put("enabled", rule.enabled)
                put("dailyLimit", rule.dailyLimit)
                rule.quietStart?.let { put("quietStart", it) }
                rule.quietEnd?.let { put("quietEnd", it) }
                put("threshold", rule.threshold)
                put("hysteresis", rule.hysteresis)
            })
        }
        return JSONObject().apply {
            put("schema", settings.schema)
            put("paused", settings.paused)
            put("rules", rules)
            if (settings.routines.isNotEmpty()) put("routines", RoutineCodec.encode(settings.routines))
        }
    }

    /** A restore never grants permission to run, even for a previously enabled rule. */
    fun decodeSettings(json: JSONObject): ReminderSettings? = decode {
        readSettings(json).disabled()
    }

    private fun readSettings(json: JSONObject): ReminderSettings {
        val routines = when (json.int("schema")) {
            LEGACY -> emptyList()
            WITH_ROUTINES -> RoutineCodec.decode(json.getJSONArray("routines"))
            else -> throw IllegalArgumentException()
        }
        require(json.length() == if (routines.isEmpty()) 3 else 4)
        val rules = json.getJSONObject("rules")
        require(rules.length() == ReminderKind.entries.size)
        val simple = ReminderKind.entries.associateWith { kind ->
            val rule = rules.getJSONObject(kind.name)
            require(rule.length() == if (rule.has("quietStart")) 6 else 4)
            ReminderRule(
                enabled = rule.boolean("enabled"),
                quietStart = if (rule.has("quietStart")) rule.int("quietStart") else null,
                quietEnd = if (rule.has("quietEnd")) rule.int("quietEnd") else null,
                dailyLimit = rule.int("dailyLimit"),
                threshold = rule.number("threshold"),
                hysteresis = rule.number("hysteresis"),
            )
        }
        return ReminderSettings(json.boolean("paused"), simple, routines).also { require(it.valid) }
    }

    private fun ReminderRecord.encode() = JSONObject().apply {
        put("at", at)
        put("reason", reason.name)
        put("count", count)
        nextAt?.let { put("nextAt", it) }
    }

    private fun JSONObject.record(through: Long, limit: Int): ReminderRecord {
        val at = long("at")
        val next = if (has("nextAt")) long("nextAt") else null
        val count = int("count")
        require(at in 1L..through && count in 0..limit && (next == null || next > at))
        require(length() == if (next == null) 3 else 4)
        return ReminderRecord(at, ReminderReason.valueOf(requireNotNull(opt("reason") as? String)), count, next)
    }

    fun encodeState(state: ReminderState): String {
        require(state.ownerScope.matches(digest) && state.deliveries.size <= MAX_DELIVERIES)
        val ids = state.settings.routines.map { it.id }
        require(ids.containsAll(state.routineRecords.keys) && ids.containsAll(state.routineRuns.keys))
        val last = JSONObject()
        for ((kind, record) in state.last) last.put(kind.name, record.encode())
        val sent = JSONObject()
        for ((token, delivery) in state.deliveries) {
            require(token.matches(digest))
            sent.put(token, JSONObject().put("kind", delivery.kind.name).put("at", delivery.sentAt))
        }
        return JSONObject().apply {
            put("schema", state.settings.schema)
            put("scope", state.ownerScope)
            put("settings", encodeSettings(state.settings))
            put("evaluatedAt", state.evaluatedAt)
            put("last", last)
            if (state.courseSchool != SchoolId.Sdju) put("courseSchool", state.courseSchool.value)
            put("sent", sent)
            if (ids.isNotEmpty()) {
                val records = JSONObject()
                for ((id, record) in state.routineRecords) records.put(id, record.encode())
                put("routineRecords", records)
                put("routineRuns", JSONObject(state.routineRuns))
            }
            state.power?.let { cursor ->
                require(cursor.sourceKey.matches(digest))
                put("power", JSONObject().apply {
                    put("sourceKey", cursor.sourceKey)
                    put("measuredAt", cursor.measuredAt)
                    put("armed", cursor.armed)
                    put("crossings", cursor.crossings)
                    cursor.pendingAt?.let { put("pendingAt", it) }
                })
            }
        }.toString().also { require(it.toByteArray().size <= MAX_BYTES) }
    }

    fun decodeState(raw: String, scope: String): ReminderState? = decode {
        require(raw.toByteArray().size <= MAX_BYTES && scope.matches(digest))
        val json = JSONObject(raw)
        require(json.opt("scope") == scope)
        val settings = readSettings(json.getJSONObject("settings"))
        require(json.int("schema") == settings.schema)
        val through = json.long("evaluatedAt")
        require(through >= 0)
        val ids = settings.routines.map { it.id }
        val routineRecords = if (ids.isEmpty()) emptyMap() else {
            val rows = json.getJSONObject("routineRecords")
            require(rows.length() <= ids.size)
            rows.keys().asSequence().associateWith { id ->
                require(id in ids)
                rows.getJSONObject(id).record(through, 1)
            }
        }
        val routineRuns = if (ids.isEmpty()) emptyMap() else {
            val runs = json.getJSONObject("routineRuns")
            require(runs.length() <= ids.size)
            runs.keys().asSequence().associateWith { id ->
                require(id in ids)
                runs.long(id).also { require(it in 1L..through) }
            }
        }
        val fields = if (ids.isEmpty()) 6 else 8
        require(json.length() == fields + listOf("power", "courseSchool").count(json::has))
        val last = json.getJSONObject("last")
        val records = last.keys().asSequence().associate { key ->
            ReminderKind.valueOf(key) to last.getJSONObject(key).record(through, 50)
        }
        val sent = json.getJSONObject("sent")
        require(sent.length() <= MAX_DELIVERIES)
        val deliveries = sent.keys().asSequence().associateWith { token ->
            val delivery = sent.getJSONObject(token)
            val at = delivery.long("at")
            require(token.matches(digest) && at in 1L..through)
            ReminderDelivery(ReminderKind.valueOf(delivery.getString("kind")), at)
        }
        val power = if (json.has("power")) {
            val cursor = json.getJSONObject("power")
            val key = cursor.getString("sourceKey")
            val measured = cursor.long("measuredAt")
            val armed = cursor.boolean("armed")
            val crossings = cursor.long("crossings")
            val pending = if (cursor.has("pendingAt")) cursor.long("pendingAt") else null
            require(key.matches(digest) && measured in 1L..through && crossings in 0L until Long.MAX_VALUE)
            require(pending == null || (!armed && crossings > 0 && pending in 1L..measured))
            PowerCursor(key, measured, armed, pending, crossings)
        } else null
        val school = if (json.has("courseSchool")) {
            SchoolId(requireNotNull(json.opt("courseSchool") as? String))
        } else SchoolId.Sdju
        ReminderState(
            settings, records, scope, through, deliveries, power, school,
            routineRecords = routineRecords, routineRuns = routineRuns,
        )
    }

    // Android's getInt and getBoolean silently coerce strings and fractional values.
    private fun JSONObject.int(key: String) = requireNotNull(opt(key) as? Int)
    private fun JSONObject.boolean(key: String) = requireNotNull(opt(key) as? Boolean)
    private fun JSONObject.number(key: String) = requireNotNull(opt(key) as? Number).toDouble()
    private fun JSONObject.long(key: String): Long = when (val value = requireNotNull(opt(key))) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw IllegalArgumentException()
    }

    private inline fun <T> decode(block: () -> T): T? = try {
        block()
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
