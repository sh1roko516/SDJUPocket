package com.sh1roko.sdjupocket.ui.screen.campus

import android.Manifest
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.annotation.RequiresPermission
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

@RequiresPermission(anyOf = [Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION])
internal suspend fun findCampusLocation(context: Context, precise: Boolean): Location? = coroutineScope {
    val manager = context.getSystemService(LocationManager::class.java) ?: return@coroutineScope null
    val providers = listOf("fused", LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .filter { (precise || it != LocationManager.GPS_PROVIDER) && it in manager.getProviders(true) }
    if (providers.isEmpty()) return@coroutineScope null

    val results = Channel<Location?>(providers.size)
    val requests = providers.map { provider ->
        launch {
            results.send(awaitLocation(context, manager, provider))
        }
    }
    var best: Location? = null
    try {
        withTimeoutOrNull(16_000L) {
            repeat(providers.size) {
                val fix = results.receive() ?: return@repeat
                val previous = best
                if (previous == null || fix.accuracy < previous.accuracy) best = fix
                if (!precise || fix.accuracy <= 65f) return@withTimeoutOrNull
            }
        }
        best
    } finally {
        requests.forEach { it.cancel() }
        results.cancel()
    }
}

@RequiresPermission(anyOf = [Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION])
private suspend fun awaitLocation(context: Context, manager: LocationManager, provider: String): Location? =
    suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        try {
            LocationManagerCompat.getCurrentLocation(
                manager, provider, signal, ContextCompat.getMainExecutor(context),
            ) { fix -> if (continuation.isActive) continuation.resume(fix) }
        } catch (_: SecurityException) {
            if (continuation.isActive) continuation.resume(null)
        } catch (_: IllegalArgumentException) {
            if (continuation.isActive) continuation.resume(null)
        }
    }
