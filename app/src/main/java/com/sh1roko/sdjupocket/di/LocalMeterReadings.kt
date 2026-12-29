package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.contracts.electricity.ElectricityLocal
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.model.ElecReading
import java.time.LocalDate

/** A bounded, offline-only projection for widgets and low-power reminders. */
internal class LocalMeterReadings(
    private val session: SessionStore,
    private val database: () -> AppDatabase,
    private val selectedRoom: () -> String,
    private val checkOwner: () -> Unit,
) : ElectricityLocal {
    private inline fun <T> read(room: String, query: AppDatabase.(Long) -> T): T? {
        checkOwner()
        if (room.isBlank() || room != selectedRoom() || !session.isLoggedIn) return null
        val owner = session.loginName.takeIf { it.isNotBlank() } ?: return null
        val db = database()
        val id = db.findAccount(owner)?.id ?: return null
        checkOwner()
        val result = db.query(id)
        checkOwner()
        return result.takeIf { session.loginName == owner && selectedRoom() == room }
    }

    override fun latest(room: String, today: LocalDate): ElecReading? =
        read(room) { id -> latestElecReading(id, room, today.toString()) }

    override fun recent(room: String, today: LocalDate): List<ElecReading> =
        read(room) { id -> elecReadings(id, room, today.minusDays(1).toString(), today.toString()) }.orEmpty()
}
