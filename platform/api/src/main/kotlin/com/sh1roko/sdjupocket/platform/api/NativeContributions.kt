package com.sh1roko.sdjupocket.platform.api

/** A trusted, compiled-in reader. Catalog and runtime must use the same declared offer. */
class AccountReader<T : Any>(
    val module: PocketModule,
    val offer: Offer<T>,
    val title: String,
) {
    init {
        val descriptor = module.descriptor
        require(descriptor.scope == Scope.ACCOUNT && offer in descriptor.provides)
        require(title.isNotBlank())
    }
}

/**
 * Metadata for a reader-backed More page. Icon resolution and rendering are both deferred.
 * Only the app assigns the navigation destination and section. Neither the platform nor
 * the persisted workspace knows about a particular UI toolkit or a window's lifetime.
 */
class ReaderPage<out Icon : Any, out Content : Any>(
    val reader: AccountReader<*>,
    val key: String,
    val title: String,
    val subtitle: String,
    val position: Int,
    val icon: () -> Icon,
    val action: String? = null,
    val content: Content,
) {
    init {
        require(title.isNotBlank() && localKey.matches(key))
        if (action != null) {
            require(localKey.matches(action) && action != key && action != "entry.$key")
            require("${reader.module.descriptor.id}/$action".length <= 96)
        }
    }

    private companion object {
        val localKey = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)*")
    }
}
