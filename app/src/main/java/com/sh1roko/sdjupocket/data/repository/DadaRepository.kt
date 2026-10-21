package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.DadaCode
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DadaRepository(private val mportalClient: MportalClient) {
    suspend fun fetch(): DadaCode = withContext(Dispatchers.IO) { mportalClient.fetchDadaCode() }
}
