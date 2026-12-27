package com.sh1roko.sdjupocket.ui.screen.campus

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.map.Campus
import com.sh1roko.sdjupocket.data.map.CampusMapResult
import com.sh1roko.sdjupocket.data.map.CampusMapStore
import com.sh1roko.sdjupocket.data.map.CampusPlaceLayer
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.TopBarMenu
import com.sh1roko.sdjupocket.ui.component.busyShine
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONException
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal sealed interface CampusMapState {
    data object Loading : CampusMapState
    data object Failed : CampusMapState
    data class Ready(val result: CampusMapResult, val places: CampusPlaceLayer? = null) : CampusMapState
}

internal class CampusMapViewModel(application: Application) : AndroidViewModel(application) {
    private val store = CampusMapStore(application)
    private val mutableStates = MutableStateFlow<Map<Campus, CampusMapState>>(emptyMap())
    private val inFlight = HashSet<Campus>()
    val states = mutableStates.asStateFlow()

    init {
        Campus.entries.forEach(::load)
    }

    fun load(campus: Campus) {
        if (!inFlight.add(campus)) return
        val previous = states.value[campus] as? CampusMapState.Ready
        if (previous == null) mutableStates.update { it + (campus to CampusMapState.Loading) }
        viewModelScope.launch {
            try {
                val result = previous?.result?.takeIf { it.savedOffline } ?: store.load(campus).also { loaded ->
                    mutableStates.update { it + (campus to CampusMapState.Ready(loaded, previous?.places)) }
                }
                if (previous?.places?.savedOffline == true) return@launch
                val places = store.loadPlaces(campus) ?: return@launch
                mutableStates.update { it + (campus to CampusMapState.Ready(result, places)) }
            } catch (_: IOException) {
                showFailureIfNoMap(campus)
            } catch (_: JSONException) {
                showFailureIfNoMap(campus)
            } finally {
                inFlight.remove(campus)
            }
        }
    }

    private fun showFailureIfNoMap(campus: Campus) {
        mutableStates.update { if (it[campus] is CampusMapState.Ready) it else it + (campus to CampusMapState.Failed) }
    }
}

private enum class LocationAccess { None, Approximate, Precise }

@SuppressLint("MissingPermission")
@Composable
internal fun CampusMapScreen(onBack: () -> Unit, active: Boolean, viewModel: CampusMapViewModel = viewModel()) {
    val context = LocalContext.current
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val displayRotation = remember(view, configuration) { view.display?.rotation ?: 0 }
    val manager = remember(context) { context.getSystemService(LocationManager::class.java) }
    val states by viewModel.states.collectAsState()
    var campus by rememberSaveable { mutableStateOf(Campus.Lingang) }
    var askedPermission by rememberSaveable { mutableStateOf(false) }
    var access by remember { mutableStateOf(context.readLocationAccess()) }
    var resumed by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(false) }
    var fix by remember { mutableStateOf<Location?>(null) }
    val magneticHeading = remember { mutableStateOf<Float?>(null) }
    val activity = LocalActivity.current
    var openAppSettings by rememberSaveable { mutableStateOf(false) }
    fun openSettings(intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, "请在系统设置中检查定位服务和应用权限", Toast.LENGTH_SHORT).show()
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = context.readLocationAccess()
        openAppSettings = access == LocationAccess.None &&
            activity?.shouldShowRequestPermissionRationale(ACCESS_COARSE_LOCATION) == false
    }
    fun requestLocationPermission() {
        askedPermission = true
        permission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
    }

    if (active) {
        LifecycleResumeEffect(context) {
            resumed = true
            access = context.readLocationAccess()
            enabled = manager != null && LocationManagerCompat.isLocationEnabled(manager)
            onPauseOrDispose { resumed = false }
        }
    }

    LaunchedEffect(active, resumed, access) {
        if (!active || !resumed) return@LaunchedEffect
        if (access == LocationAccess.None) {
            fix = null
            if (!askedPermission) requestLocationPermission()
        } else {
            campusLocationUpdates(context, access == LocationAccess.Precise).collect { update ->
                enabled = manager != null && LocationManagerCompat.isLocationEnabled(manager)
                fix = update
            }
        }
    }
    LaunchedEffect(active, resumed, access, displayRotation) {
        magneticHeading.value = null
        if (active && resumed && access != LocationAccess.None) {
            campusMagneticHeading(context, displayRotation).collect { magneticHeading.value = it }
        }
    }

    val ready = states[campus] as? CampusMapState.Ready
    val currentFix = fix.takeIf { enabled && access != LocationAccess.None }
    val pos = currentFix?.let { campus.project(it.longitude, it.latitude) }
    val marker = pos?.takeIf { ready?.result?.map?.bounds?.distanceTo(it) == 0f }
    val locatedCampus = if (currentFix != null && marker == null) {
        states.entries.firstOrNull { (candidate, state) ->
            candidate != campus && state is CampusMapState.Ready &&
                state.result.map.bounds.distanceTo(candidate.project(currentFix.longitude, currentFix.latitude)) == 0f
        }?.key
    } else null
    val heading = remember(currentFix) {
        derivedStateOf { currentFix?.let { trueCampusHeading(it, magneticHeading.value) } }
    }
    val cardinalDirection by remember(heading) {
        derivedStateOf(structuralEqualityPolicy()) {
            heading.value?.let {
                val directions = listOf("北", "东北", "东", "东南", "南", "西南", "西", "西北")
                directions[(it / 45f).roundToInt() % directions.size]
            }
        }
    }
    val stateDescription = when {
        access == LocationAccess.None -> "允许位置权限即可显示当前位置"
        !enabled -> "请在系统设置中开启定位"
        currentFix == null -> "正在获取设备位置…"
        ready != null && marker == null -> "当前位置在${campus.title}地图范围外"
        marker != null -> {
            val direction = cardinalDirection?.let { " · 朝向$it" }.orEmpty()
            "已定位，精度约 ${currentFix.accuracy.roundToInt()} 米$direction"
        }
        else -> ""
    }

    InkScaffold(
        title = "校园地图",
        onBack = onBack,
        actions = { CampusMenu(campus) { campus = it } },
    ) { insets ->
        // Keep the map viewport and its controls entirely between the bars.
        Column(
            Modifier.fillMaxSize().padding(insets).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp))
                    .background(MiuixTheme.colorScheme.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (ready != null) {
                    Box(Modifier.fillMaxSize().resultEntrance(campus, rise = 0.dp)) {
                        CampusMapCanvas(
                            campusTitle = campus.title,
                            map = ready.result.map,
                            places = ready.places?.places.orEmpty(),
                            position = marker,
                            accuracy = currentFix?.accuracy ?: 0f,
                            heading = heading,
                            onSwitchToLocatedCampus = locatedCampus?.let { destination -> { campus = destination } },
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (states[campus] == CampusMapState.Failed) {
                            Text("暂时无法加载${campus.title}地图，请联网后重试", textAlign = TextAlign.Center)
                            Button(onClick = { viewModel.load(campus) }) { Text("重试") }
                        } else {
                            LoadingHint("正在加载${campus.title}地图")
                        }
                    }
                }
            }
            if (stateDescription.isNotEmpty()) {
                Text(
                    stateDescription,
                    modifier = Modifier.busyShine(access != LocationAccess.None && enabled && currentFix == null),
                    style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurface,
                )
            }
            if (access == LocationAccess.None && askedPermission) {
                if (openAppSettings) {
                    TopBarAction("权限设置") {
                        openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    }
                } else {
                    TopBarAction("允许定位", onClick = ::requestLocationPermission)
                }
            } else if (access != LocationAccess.None && !enabled) {
                TopBarAction("定位设置") { openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            }
            if (ready != null) {
                val note = when {
                    !ready.result.savedOffline -> "未能保存离线底图"
                    ready.places?.savedOffline == true -> "底图及地点已离线保存"
                    else -> "底图已离线保存 · 点此同步地点"
                }
                Text(
                    "$note · 底图 © 上海电机学院",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = if (ready.result.savedOffline && ready.places?.savedOffline == true) Modifier
                    else Modifier.clickable(onClickLabel = "重新同步离线地图") { viewModel.load(campus) }.heightIn(min = 48.dp),
                )
            }
        }
    }
}

@Composable
private fun CampusMenu(selectedCampus: Campus, onSelect: (Campus) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var height by remember { mutableIntStateOf(0) }
    Box(Modifier.onSizeChanged { height = it.height }) {
        TopBarAction("${selectedCampus.title} ▾") { expanded = true }
        TopBarMenu(expanded, height, onDismiss = { expanded = false }) {
            Card(modifier = Modifier.width(164.dp), insideMargin = PaddingValues(vertical = 4.dp)) {
                Campus.entries.forEach { item ->
                    SettingsRow(
                        title = item.title,
                        modifier = Modifier.semantics { selected = item == selectedCampus },
                        onClick = {
                            onSelect(item)
                            expanded = false
                        },
                        trailing = {
                            if (item == selectedCampus) {
                                Text("✓", color = MiuixTheme.colorScheme.primary)
                            }
                        },
                    )
                }
            }
        }
    }
}

private fun Context.readLocationAccess(): LocationAccess = when {
    ContextCompat.checkSelfPermission(this, ACCESS_FINE_LOCATION) == PERMISSION_GRANTED -> LocationAccess.Precise
    ContextCompat.checkSelfPermission(this, ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED -> LocationAccess.Approximate
    else -> LocationAccess.None
}
