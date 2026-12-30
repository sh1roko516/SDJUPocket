package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglClient
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Token ownership lives below both the session manager and the schedule repository. */
internal interface JwglSession {
    fun valid(): Boolean
    fun token(generation: Long): String
    suspend fun refresh(username: String, password: String, generation: Long, visit: SchoolSources.Visit<*>)
    fun clear()
}

internal class CachedJwglSession(
    private val session: SessionStore,
    private val cache: JwglCacheStore,
    private val client: JwglClient,
) : JwglSession {
    override fun valid() = session.loginName.isNotBlank() && cache.tokenOwner == session.loginName &&
        cache.idToken.isNotBlank() && cache.idTokenExpiresAt > System.currentTimeMillis()

    override fun token(generation: Long) = session.accounts.commit(generation) {
        if (!valid()) throw ScheduleAuthExpiredException("教务登录态无效")
        cache.idToken
    }

    override suspend fun refresh(username: String, password: String, generation: Long, visit: SchoolSources.Visit<*>) {
        visit.checkSdjuSession()
        val token = client.fetchIdToken(username, password)
        currentCoroutineContext().ensureActive()
        session.accounts.commit(generation) {
            visit.commit {
                check(username == session.username && session.loginName.isNotBlank())
                cache.saveToken(token, client.expiresAtMillis(token), session.loginName)
            }
        }
    }

    override fun clear() = cache.clearToken()
}
