package com.sh1roko.sdjupocket.core.common

import java.util.concurrent.CancellationException

/** Some images advertise a WebView package even when the system cannot construct its provider.
 * Only guard component creation. A failure later in the operation must keep its original meaning. */
inline fun <T> webViewComponentOrNull(create: () -> T): T? = try {
    create()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: RuntimeException) {
    null
} catch (_: LinkageError) {
    null
}
