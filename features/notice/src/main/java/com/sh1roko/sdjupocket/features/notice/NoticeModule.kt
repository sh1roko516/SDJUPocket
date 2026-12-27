package com.sh1roko.sdjupocket.features.notice

import com.sh1roko.sdjupocket.contracts.notice.NoticeCapabilities
import com.sh1roko.sdjupocket.platform.api.Descriptor
import com.sh1roko.sdjupocket.platform.api.Inputs
import com.sh1roko.sdjupocket.platform.api.ModuleSession
import com.sh1roko.sdjupocket.platform.api.Outputs
import com.sh1roko.sdjupocket.platform.api.PocketModule
import com.sh1roko.sdjupocket.platform.api.Scope

/** Register once per host. An account session only binds services, without reading data or logging in. */
class NoticeModule : PocketModule {
    override val descriptor = with(NoticeCapabilities) {
        Descriptor(
            id = MODULE_ID,
            version = reader.version,
            scope = Scope.ACCOUNT,
            provides = listOf(reader),
            requires = listOf(publicNeed, indexNeed),
            optional = listOf(campusNeed),
        )
    }

    override fun create(inputs: Inputs): ModuleSession {
        val service = with(NoticeCapabilities) {
            NoticeService(inputs.required(publicNeed), inputs.optional(campusNeed), inputs.required(indexNeed))
        }
        return object : ModuleSession {
            override suspend fun start(outputs: Outputs) = outputs.bind(NoticeCapabilities.reader, service)
            override suspend fun stop() = service.close()
        }
    }
}
