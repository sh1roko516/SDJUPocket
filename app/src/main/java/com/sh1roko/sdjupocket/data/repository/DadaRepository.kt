package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.DadaCode
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 达达码：mportal 会话过期时自动静默续期再取码 */
class DadaRepository(
    private val mportalClient: MportalClient,
    private val sessionManager: SessionManager,
) {
    suspend fun fetch(): DadaCode = withContext(Dispatchers.IO) {
        sessionManager.run(SessionManager.Scope.MPORTAL) { mportalClient.fetchDadaCode() }
    }
}
