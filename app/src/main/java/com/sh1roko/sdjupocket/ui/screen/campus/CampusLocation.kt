package com.sh1roko.sdjupocket.ui.screen.campus

import android.Manifest
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.annotation.RequiresPermission
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

// Permissions and providers may change after enumeration, even before the first cached fix.
internal inline fun <T> withLocationProviderOrNull(block: () -> T): T? = try {
    block()
} catch (_: SecurityException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

@RequiresPermission(anyOf = [Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION])
internal fun campusLocationUpdates(context: Context, precise: Boolean): Flow<Location?> = callbackFlow {
    val manager = context.getSystemService(LocationManager::class.java)
    if (manager == null) {
        close()
        return@callbackFlow
    }
    val available = manager.allProviders
    val providers = listOf("fused", LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .filter { (precise || it != LocationManager.GPS_PROVIDER) && it in available }

    var best: Location? = null
    val listener = object : LocationListener {
        override fun onLocationChanged(fix: Location) {
            val previous = best
            if (previous != null) {
                val elapsed = fix.elapsedRealtimeNanos - previous.elapsedRealtimeNanos
                if (elapsed < 0 || (elapsed < 10_000_000_000L && fix.accuracy > previous.accuracy + 65f)) return
            }
            best = fix
            trySend(fix)
        }

        override fun onProviderDisabled(provider: String) {
            if (!LocationManagerCompat.isLocationEnabled(manager)) {
                best = null
                trySend(null)
            }
        }

        override fun onProviderEnabled(provider: String) {
            if (best == null) trySend(null)
        }

        @Deprecated("Platform callback for Android 8 and 9")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    val cached = providers.mapNotNull { provider ->
        withLocationProviderOrNull { manager.getLastKnownLocation(provider) }
    }.filter { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos in 0..40_000_000_000L }
        .minByOrNull { it.accuracy }
    cached?.let(listener::onLocationChanged)

    var registered = false
    for (provider in providers) {
        withLocationProviderOrNull {
            manager.requestLocationUpdates(provider, 1_500L, 1f, listener, Looper.getMainLooper())
            registered = true
        }
    }
    if (!registered) {
        close()
        return@callbackFlow
    }
    awaitClose { manager.removeUpdates(listener) }
}

internal fun campusMagneticHeading(context: Context, displayRotation: Int): Flow<Float?> = callbackFlow {
    val manager = context.getSystemService(SensorManager::class.java)
    val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: manager?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    if (manager == null || sensor == null) {
        close()
        return@callbackFlow
    }
    val (axisX, axisY) = when (displayRotation) {
        Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
        Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
        Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
        else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
    }
    val matrix = FloatArray(9)
    val rotated = FloatArray(9)
    val orientation = FloatArray(3)
    var smoothed: Float? = null
    val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE) {
                smoothed = null
                trySend(null)
                return
            }
            SensorManager.getRotationMatrixFromVector(matrix, event.values)
            SensorManager.remapCoordinateSystem(matrix, axisX, axisY, rotated)
            SensorManager.getOrientation(rotated, orientation)
            val azimuth = Math.toDegrees(orientation[0].toDouble()).toFloat()
            if (!azimuth.isFinite()) return
            val previous = smoothed
            val direction = if (previous == null) azimuth else previous + shortestHeadingDelta(previous, azimuth) * 0.24f
            smoothed = direction
            trySend(direction)
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    if (!manager.registerListener(listener, sensor, 100_000)) close()
    awaitClose { manager.unregisterListener(listener) }
}

internal fun shortestHeadingDelta(from: Float, to: Float): Float =
    ((to - from) % 360f + 540f) % 360f - 180f

internal fun trueCampusHeading(location: Location, magneticHeading: Float?): Float? {
    if (magneticHeading == null) {
        return location.bearing.takeIf { location.hasBearing() && location.speed >= 1f }
    }
    val correction = GeomagneticField(location.latitude.toFloat(), location.longitude.toFloat(), location.altitude.toFloat(), location.time)
    return ((magneticHeading + correction.declination) % 360f + 360f) % 360f
}
