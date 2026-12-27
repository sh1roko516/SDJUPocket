package com.sh1roko.sdjupocket.data.local

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.core.content.edit
import com.sh1roko.sdjupocket.data.local.db.AppDatabase

/**
 * aTrust / epay 会话状态。
 *
 * Cookie 不再走 OkHttp CookieJar，而是由 [com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore]
 * 手写表（host -> name -> value）管理；这里只存它的序列化快照 + 是否已登录 + 房间号。
 */
class EpaySessionStore(context: Context, private val session: SessionStore, database: () -> AppDatabase) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("sdjupocket_epay", Context.MODE_PRIVATE)

    val owner: String get() = prefs.getString(KEY_OWNER, "").orEmpty()
    val loggedIn: Boolean get() = prefs.getBoolean(KEY_LOGGED_IN, false)

    fun markLoggedIn(account: String) {
        prefs.edit {
            putString(KEY_OWNER, account)
            putBoolean(KEY_LOGGED_IN, true)
            putLong(KEY_LAST_LOGIN_AT, System.currentTimeMillis())
        }
    }

    fun invalidateLogin() {
        prefs.edit {
            remove(KEY_OWNER)
            remove(KEY_LOGGED_IN)
            remove(KEY_LAST_LOGIN_AT)
        }
    }

    /** 手写 cookie 表快照：每行 host<TAB>name<TAB>value */
    var cookieSnapshot: String
        get() = prefs.getString(KEY_COOKIE_SNAPSHOT, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_COOKIE_SNAPSHOT, value) }

    private val rooms = RoomPreferences(
        read = { key -> prefs.getString(key, null) },
        progressOwners = { room -> HistorySyncStore(appContext).electricityOwners(room) },
        readingOwners = { room -> database().electricityOwners(room) },
        persist = { key, value, retireLegacy ->
            prefs.edit {
                if (retireLegacy) remove(RoomPreferences.LEGACY)
                if (key != null) putString(key, value)
            }
        },
    )

    /** The portal account owns this preference even while the separate epay session is being renewed. */
    val roomNo: String get() = currentRoom(migrate = false)

    /** IO only, outside account and module locks. The regular getter never opens the history stores. */
    internal fun readRoomNo(): String = currentRoom(migrate = true)

    private fun currentRoom(migrate: Boolean): String {
        val generation = session.generation
        val owner = session.loginName
        if (owner.isBlank()) return ""
        if (migrate) {
            try {
                rooms.migrate()
            } catch (_: SQLiteException) {
                // Leave the legacy value unresolved. A temporary database failure must not block login.
            }
        }
        val room = rooms.readFor(owner)
        return if (owner == session.loginName && session.generation == generation) room else ""
    }

    internal fun saveRoomNo(value: String, expectedGeneration: Long): Boolean = synchronized(session) {
        val owner = session.loginName
        if (owner.isBlank() || session.generation != expectedGeneration) return false
        rooms.saveFor(owner, value.trim())
        CampusDataChanges.notifyChanged()
        true
    }

    fun clear() {
        prefs.edit {
            remove(KEY_OWNER)
            remove(KEY_LOGGED_IN)
            remove(KEY_LAST_LOGIN_AT)
            remove(KEY_COOKIE_SNAPSHOT)
        }
    }

    private companion object {
        const val KEY_OWNER = "session_owner"
        const val KEY_LOGGED_IN = "logged_in"
        const val KEY_LAST_LOGIN_AT = "last_login_at"
        const val KEY_COOKIE_SNAPSHOT = "cookie_snapshot"
    }
}

/** Legacy room_no was device-wide. Freeze the initial evidence before any new history is added. */
internal class RoomPreferences(
    private val read: (String) -> String?,
    private val progressOwners: (String) -> Set<String>,
    private val readingOwners: (String) -> Set<String>,
    private val persist: (key: String?, value: String, retireLegacy: Boolean) -> Unit,
) {
    private fun key(owner: String) = "room_no:$owner"

    fun readFor(owner: String) = if (owner.isBlank()) "" else read(key(owner)).orEmpty()

    fun saveFor(owner: String, value: String) = synchronized(writes) {
        require(owner.isNotBlank())
        persist(key(owner), value, false)
    }

    fun migrate() {
        val room = read(LEGACY) ?: return
        // History reads can block. A concurrent manual edit or another instance must still be able to win.
        val owner = if (room.length == 6 && room.all { it in '0'..'9' }) {
            (progressOwners(room) + readingOwners(room)).singleOrNull()?.takeIf { it.isNotBlank() }
        } else null
        synchronized(writes) {
            if (read(LEGACY) != room) return
            val target = owner?.let(::key)?.takeIf { read(it) == null }
            // Resolve even ambiguous or unowned legacy values once. Future readings cannot confer ownership.
            persist(target, room, true)
        }
    }

    companion object {
        const val LEGACY = "room_no"
        private val writes = Any()
    }
}
