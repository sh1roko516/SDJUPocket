package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.school.SchoolId
import org.json.JSONException
import org.json.JSONObject

/** Backups contain only rules. The private file also contains account-scoped execution cursors. */
internal object ReminderCodec {
    const val MAX_BYTES = 256 * 1024
    private const val VERSION = 1
    private const val MAX_DELIVERIES = 1024
    private val digest = Regex("[0-9a-f]{64}")

    fun encodeSettings(settings: ReminderSettings): JSONObject {
        val rules = JSONObject()
        for (kind in ReminderKind.entries) {
            val rule = settings.rule(kind)
            require(rule.valid)
            rules.put(kind.name, JSONObject().apply {
                put("enabled", rule.enabled)
                put("dailyLimit", rule.dailyLimit)
                rule.quietStart?.let { put("quietStart", it) }
                rule.quietEnd?.let { put("quietEnd", it) }
                put("threshold", rule.threshold)
                put("hysteresis", rule.hysteresis)
            })
        }
        return JSONObject().put("schema", VERSION).put("paused", settings.paused).put("rules", rules)
    }

    /** A restore never grants permission to run, even for a previously enabled rule. */
    fun decodeSettings(json: JSONObject): ReminderSettings? = decode {
        readSettings(json, restoring = true)
    }

    private fun readSettings(json: JSONObject, restoring: Boolean): ReminderSettings {
        require(json.opt("schema") == VERSION)
        val rules = json.getJSONObject("rules")
        require(rules.length() == ReminderKind.entries.size)
        return ReminderSettings(json.boolean("paused"), ReminderKind.entries.associateWith { kind ->
            val rule = rules.getJSONObject(kind.name)
            ReminderRule(
                enabled = rule.boolean("enabled") && !restoring,
                quietStart = if (rule.has("quietStart")) rule.int("quietStart") else null,
                quietEnd = if (rule.has("quietEnd")) rule.int("quietEnd") else null,
                dailyLimit = rule.int("dailyLimit"),
                threshold = rule.number("threshold"),
                hysteresis = rule.number("hysteresis"),
            ).also { require(it.valid) }
        })
    }

    fun encodeState(state: ReminderState): String {
        require(state.ownerScope.matches(digest) && state.deliveries.size <= MAX_DELIVERIES)
        val last = JSONObject()
        for ((kind, record) in state.last) {
            last.put(kind.name, JSONObject().apply {
                put("at", record.at)
                put("reason", record.reason.name)
                put("count", record.count)
                record.nextAt?.let { put("nextAt", it) }
            })
        }
        val sent = JSONObject()
        for ((token, delivery) in state.deliveries) {
            require(token.matches(digest))
            sent.put(token, JSONObject().put("kind", delivery.kind.name).put("at", delivery.sentAt))
        }
        return JSONObject().apply {
            put("schema", VERSION)
            put("scope", state.ownerScope)
            put("settings", encodeSettings(state.settings))
            put("evaluatedAt", state.evaluatedAt)
            put("last", last)
            if (state.courseSchool != SchoolId.Sdju) put("courseSchool", state.courseSchool.value)
            put("sent", sent)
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
        require(json.opt("schema") == VERSION && json.opt("scope") == scope)
        val through = json.long("evaluatedAt")
        require(through >= 0)
        val last = json.getJSONObject("last")
        val records = last.keys().asSequence().associate { key ->
            val record = last.getJSONObject(key)
            val at = record.long("at")
            val next = if (record.has("nextAt")) record.long("nextAt") else null
            val count = record.int("count")
            require(at in 1L..through && count in 0..50 && (next == null || next > at))
            ReminderKind.valueOf(key) to ReminderRecord(at, ReminderReason.valueOf(record.getString("reason")), count, next)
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
        ReminderState(readSettings(json.getJSONObject("settings"), restoring = false), records, scope, through, deliveries, power, school)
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
