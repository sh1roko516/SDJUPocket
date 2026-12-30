package com.sh1roko.sdjupocket.automation

/**
 * The engine owns this batch's delivery table. It adds a token only after a successful
 * post. Keep a reference until commit so an interrupted batch can save its receipts
 * without copying the table or syncing a file per notification.
 */
internal class ReminderReceipts private constructor() {
    private var posted: Map<String, ReminderDelivery>? = null
    private var consumed: PowerCursor? = null
    private val completed = mutableMapOf<String, Long>()

    fun acceptedRoutine(id: String, at: Long) {
        completed[id] = at
    }

    fun accepted(deliveries: Map<String, ReminderDelivery>, power: PowerCursor?) {
        posted = deliveries
        if (power != null) consumed = power
    }

    companion object {
        /** Called while the account's reminder operations are still serialized. */
        fun run(
            previous: ReminderState,
            now: Long,
            recover: (ReminderState) -> Unit,
            evaluateAndSave: (ReminderReceipts) -> ReminderResult,
        ): ReminderResult {
            val receipts = ReminderReceipts()
            try {
                return evaluateAndSave(receipts)
            } catch (failure: Exception) {
                if (receipts.posted == null && receipts.completed.isEmpty()) throw failure
                val deliveries = receipts.posted ?: previous.deliveries
                // No stale next check, pending meter event or school projection may escape.
                // A posted power alert must still consume the crossing that produced it.
                val checkpoint = previous.copy(
                    evaluatedAt = now, deliveries = deliveries.toMap(), power = receipts.consumed ?: previous.power,
                    routineRuns = previous.routineRuns + receipts.completed,
                    routineRecords = previous.routineRecords - receipts.completed.keys,
                )
                try {
                    recover(checkpoint)
                } catch (recovery: Exception) {
                    if (recovery !== failure) failure.addSuppressed(recovery)
                }
                throw failure
            }
        }
    }
}
