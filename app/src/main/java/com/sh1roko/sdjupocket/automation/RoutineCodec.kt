package com.sh1roko.sdjupocket.automation

import org.json.JSONArray
import org.json.JSONObject

/** Wire values are closed identifiers and scalar parameters. Never persist an evaluated input. */
internal object RoutineCodec {
    fun encode(routines: List<Routine>) = JSONArray().apply {
        for (rule in routines) put(JSONObject().apply {
            put("id", rule.id)
            put("enabled", rule.enabled)
            put("minute", rule.minute)
            put("days", JSONArray(rule.days.sorted()))
            put("conditions", JSONArray(rule.conditions.map { it.name }.sorted()))
            put("all", rule.all)
            put("threshold", rule.threshold)
            put("action", rule.action.name)
        })
    }

    fun decode(rows: JSONArray): List<Routine> {
        require(rows.length() in 1..Routine.MAX_RULES)
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            require(row.length() == 8)
            Routine(
                id = requireNotNull(row.opt("id") as? String),
                enabled = requireNotNull(row.opt("enabled") as? Boolean),
                minute = requireNotNull(row.opt("minute") as? Int),
                days = row.getJSONArray("days").distinctSet(7) { requireNotNull(it as? Int) },
                conditions = row.getJSONArray("conditions").distinctSet(RoutineCondition.entries.size) {
                    RoutineCondition.valueOf(requireNotNull(it as? String))
                },
                all = requireNotNull(row.opt("all") as? Boolean),
                threshold = requireNotNull(row.opt("threshold") as? Number).toDouble(),
                action = RoutineAction.valueOf(requireNotNull(row.opt("action") as? String)),
            )
        }
    }

    private inline fun <T> JSONArray.distinctSet(max: Int, read: (Any) -> T): Set<T> {
        require(length() in 1..max)
        return buildSet {
            for (index in 0 until length()) require(add(read(get(index))))
        }
    }
}
