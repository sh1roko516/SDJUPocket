package com.sh1roko.sdjupocket.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response

/**
 * Keep the owning coroutine (and any session mutex) alive through response consumption.
 * Cancelling the caller aborts this call, including a blocked body read, not other pooled calls.
 * The consumer must return fully materialized data, never an open response or source.
 */
suspend fun <T> Call.consumeCancellable(consume: (Response) -> T): T = withContext(Dispatchers.IO) {
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        if (continuation.isActive) {
            continuation.resumeWith(runCatching { execute().use(consume) })
        }
    }
}
