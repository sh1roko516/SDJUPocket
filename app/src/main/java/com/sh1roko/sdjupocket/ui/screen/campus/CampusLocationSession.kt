package com.sh1roko.sdjupocket.ui.screen.campus

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import kotlinx.coroutines.flow.collectLatest

internal enum class LocationAccess { None, Approximate, Precise }

private fun Context.readLocationAccess(): LocationAccess = when {
    ContextCompat.checkSelfPermission(this, ACCESS_FINE_LOCATION) == PERMISSION_GRANTED -> LocationAccess.Precise
    ContextCompat.checkSelfPermission(this, ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED -> LocationAccess.Approximate
    else -> LocationAccess.None
}

internal class CampusLocationSession(
    val access: LocationAccess,
    val enabled: Boolean,
    val unavailable: Boolean,
    val fix: Location?,
    val askedPermission: Boolean,
    val openAppSettings: Boolean,
    val requestPermission: () -> Unit,
    val retry: () -> Unit,
) {
    val searching get() = access != LocationAccess.None && enabled && !unavailable && fix == null
}

private fun canLocate(activation: Any) = ServiceLocator.modules.current.let {
    it.enabled(Builtin.MapLocation) && it.activation(Builtin.MapLocation) === activation
}

/** Only composed for a live, location-enabled page. Never save a fix in the map or its view model. */
@SuppressLint("MissingPermission")
@Composable
internal fun rememberCampusLocation(activation: Any, owner: CampusMapViewModel, active: Boolean): CampusLocationSession? {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    // Keep the permission result registration stable through rotation and a cancelled back gesture.
    var asked by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var resumed by remember(activation, owner) { mutableStateOf(false) }
    var access by remember { mutableStateOf(context.readLocationAccess()) }
    var enabled by remember { mutableStateOf(context.locationEnabled()) }
    var unavailable by remember { mutableStateOf(false) }
    var fix by remember(activation, owner) { mutableStateOf<Location?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (canLocate(activation)) {
            settings = context.readLocationAccess() == LocationAccess.None &&
                activity?.shouldShowRequestPermissionRationale(ACCESS_COARSE_LOCATION) == false
            attempt++
        }
    }
    fun request() {
        if (!active || !resumed || !canLocate(activation)) return
        asked = true
        permission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
    }

    if (!active) return null
    LifecycleResumeEffect(activation, owner, attempt) {
        resumed = true
        val granted = context.readLocationAccess()
        access = granted
        unavailable = false
        val job = if (granted == LocationAccess.None) null else scope.launchFor(ServiceLocator.modules, Builtin.MapLocation) {
            if (!canLocate(activation)) return@launchFor
            campusLocationModes(context).collectLatest { running ->
                fix = null
                enabled = running
                unavailable = false
                if (!running || !canLocate(activation)) return@collectLatest
                campusLocationUpdates(context, granted == LocationAccess.Precise).collect { update ->
                    if (context.readLocationAccess() != granted) {
                        fix = null
                        attempt++
                    } else if (canLocate(activation)) {
                        fix = update
                    }
                }
                // No location provider accepted this request. The map remains usable.
                fix = null
                if (context.readLocationAccess() != granted) attempt++ else unavailable = true
            }
        }
        onPauseOrDispose {
            resumed = false
            job?.cancel()
            fix = null
        }
    }
    LaunchedEffect(resumed, access) {
        if (resumed && access == LocationAccess.None && !asked) request()
    }
    return CampusLocationSession(access, enabled, unavailable, fix, asked, settings, ::request) { attempt++ }
}

@Composable
internal fun rememberCampusHeading(activation: Any, visible: Boolean): State<Float?> {
    val heading = remember(activation) { mutableStateOf<Float?>(null) }
    // Orientation updates cannot move a hidden marker. Avoid keeping the sensor on while off campus.
    if (visible) {
        val context = LocalContext.current
        val view = LocalView.current
        val configuration = LocalConfiguration.current
        val rotation = remember(view, configuration) { view.display?.rotation ?: 0 }
        val scope = rememberCoroutineScope()
        LifecycleResumeEffect(context, rotation, activation) {
            val job = scope.launchFor(ServiceLocator.modules, Builtin.MapLocation) {
                if (!canLocate(activation)) return@launchFor
                campusMagneticHeading(context, rotation).collect { heading.value = it }
            }
            onPauseOrDispose {
                job.cancel()
                heading.value = null
            }
        }
    }
    return heading
}
