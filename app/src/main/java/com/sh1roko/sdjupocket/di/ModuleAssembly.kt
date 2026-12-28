package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.platform.api.*
import com.sh1roko.sdjupocket.platform.runtime.ModuleRuntime

/** Host composition root. The caller owns the runtime and closes it with its application scope. */
internal fun assembleModules(builtIns: List<PocketModule> = emptyList()): ModuleRuntime =
    ModuleRuntime(builtIns)

internal fun <T : Any> provider(offer: Offer<T>, factory: () -> T) = object : PocketModule {
    override val descriptor = Descriptor(
        id = "host." + offer.key.id, version = offer.version, scope = Scope.ACCOUNT, provides = listOf(offer),
    )

    override fun create(inputs: Inputs) = object : ModuleSession {
        override suspend fun start(outputs: Outputs) = outputs.bind(offer, factory())
        override suspend fun stop() = Unit
    }
}
