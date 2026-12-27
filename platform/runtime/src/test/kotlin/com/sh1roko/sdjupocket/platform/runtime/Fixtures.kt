package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.platform.api.*

internal val v1 = Version(1, 0, 0)
internal val v2 = Version(2, 0, 0)
internal fun offer(id: String) = Offer(Key(id, String::class), v1)
internal fun Offer<String>.need() = Need(key, VersionRange(v1, v2))
internal val title = offer("notice.title")
internal val reader = offer("notice.reader")
internal val view = offer("notice.view")

internal fun module(
    id: String,
    provides: List<Offer<*>> = emptyList(),
    requires: List<Need<*>> = emptyList(),
    optional: List<Need<*>> = emptyList(),
    scope: Scope = Scope.APP,
    create: (Inputs) -> ModuleSession = { error("Unexpected activation of $id") },
) = object : PocketModule {
    override val descriptor = Descriptor(id, v1, scope, provides, requires, optional)
    override fun create(inputs: Inputs) = create(inputs)
}

internal fun session(
    onStop: suspend () -> Unit = {},
    onStart: suspend Outputs.() -> Unit,
) = object : ModuleSession {
    override suspend fun start(outputs: Outputs) = outputs.onStart()
    override suspend fun stop() = onStop()
}
