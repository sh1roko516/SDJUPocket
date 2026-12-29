package com.sh1roko.sdjupocket.ui.screen.campus

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.runtime.key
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.map.Campus
import com.sh1roko.sdjupocket.data.map.CampusMapResult
import com.sh1roko.sdjupocket.data.map.CampusPlaceLayer
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.TopBarMenu
import com.sh1roko.sdjupocket.ui.component.busyShine
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val directions = listOf("北", "东北", "东", "东南", "南", "西南", "西", "西北")

internal sealed interface CampusMapState {
    data object Loading : CampusMapState
    data object Failed : CampusMapState
    data class Ready(
        val result: CampusMapResult,
        val places: CampusPlaceLayer? = null,
        val syncing: Boolean = false,
    ) : CampusMapState
}

internal class CampusMapViewModel : ViewModel() {
    private val source = ServiceLocator.campusMap
    private val modules = ServiceLocator.modules
    private val activation = modules.current.activation(Builtin.MapView)
    private val mutableStates = MutableStateFlow<Map<Campus, CampusMapState>>(emptyMap())
    private val inFlight = HashSet<Campus>()
    val states = mutableStates.asStateFlow()
    private var releaseWhenIdle = false

    init {
        // The module owner outlives the route. Keep meshes for quick returns, but release
        // them after the last observer leaves without interrupting the first offline sync.
        viewModelScope.launchFor(modules, Builtin.MapView) {
            mutableStates.subscriptionCount.collectLatest { count ->
                releaseWhenIdle = false
                if (count == 0) {
                    delay(30_000L)
                    releaseWhenIdle = true
                    releaseUnusedMaps()
                }
            }
        }
    }

    private fun releaseUnusedMaps() {
        if (releaseWhenIdle && inFlight.isEmpty() && mutableStates.subscriptionCount.value == 0) {
            mutableStates.value = emptyMap()
        }
    }

    private fun current() = source.current() && modules.current.let {
        it.enabled(Builtin.MapView) && it.activation(Builtin.MapView) === activation
    }

    fun load(campus: Campus) {
        val previous = states.value[campus] as? CampusMapState.Ready
        if (previous?.result?.savedOffline == true && previous.places?.savedOffline == true) return
        if (!current() || !inFlight.add(campus)) return
        mutableStates.update { it + (campus to (previous?.copy(syncing = true) ?: CampusMapState.Loading)) }
        viewModelScope.launchFor(modules, Builtin.MapView) {
            if (!current()) return@launchFor
            var ready = previous
            try {
                val result = previous?.result?.takeIf { it.savedOffline } ?: source.read { this.load(campus) }
                // Publish the visible map before requesting another campus or its points of interest.
                val base = CampusMapState.Ready(result, previous?.places)
                ready = base
                mutableStates.update { it + (campus to base.copy(syncing = true)) }
                prefetchOthers()
                val places = previous?.places?.takeIf { it.savedOffline } ?: source.read { loadPlaces(campus) }
                ready = CampusMapState.Ready(result, places ?: previous?.places)
            } catch (_: IOException) {
                // An unavailable point layer must not hide an otherwise usable map.
            } finally {
                inFlight.remove(campus)
                if (current()) {
                    mutableStates.update { it + (campus to (ready ?: CampusMapState.Failed)) }
                    if (ready == null) prefetchOthers()
                    releaseUnusedMaps()
                }
            }
        }
    }

    private fun prefetchOthers() {
        Campus.entries.filterNot { it in states.value }.forEach(::load)
    }
}

@Composable
internal fun CampusMapScreen(onBack: () -> Unit, active: Boolean, viewModel: CampusMapViewModel = viewModel()) {
    val context = LocalContext.current
    val modules by ServiceLocator.modules.state.collectAsState()
    if (!modules.enabled(Builtin.MapView)) return
    val states by key(viewModel) { viewModel.states.collectAsState() }
    var campus by rememberSaveable { mutableStateOf(Campus.Lingang) }
    LaunchedEffect(viewModel, active, campus) {
        if (active) viewModel.load(campus)
    }

    val locationEnabled = modules.enabled(Builtin.MapLocation)
    val activation = modules.activation(Builtin.MapLocation)
    val location = if (locationEnabled) rememberCampusLocation(activation, viewModel, active) else null

    fun openSettings(intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, "请在系统设置中检查定位服务和应用权限", Toast.LENGTH_SHORT).show()
        }
    }

    val ready = states[campus] as? CampusMapState.Ready
    val currentFix = location?.fix
    val pos = currentFix?.let { campus.project(it.longitude, it.latitude) }
    val marker = pos?.takeIf { ready?.result?.map?.bounds?.distanceTo(it) == 0f }
    val locatedCampus = if (currentFix != null && marker == null) {
        states.entries.firstOrNull { (candidate, state) ->
            candidate != campus && state is CampusMapState.Ready &&
                state.result.map.bounds.distanceTo(candidate.project(currentFix.longitude, currentFix.latitude)) == 0f
        }?.key
    } else null
    val magneticHeading = rememberCampusHeading(activation, marker != null)
    val heading = remember(currentFix, magneticHeading) {
        val declination = currentFix?.campusDeclination() ?: 0f
        derivedStateOf { currentFix?.let { trueCampusHeading(it, magneticHeading.value, declination) } }
    }
    val cardinalDirection by remember(heading) {
        derivedStateOf(structuralEqualityPolicy()) {
            heading.value?.let {
                directions[(it / 45f).roundToInt() % directions.size]
            }
        }
    }
    val stateDescription = when {
        location == null -> ""
        location.access == LocationAccess.None -> "允许位置权限即可显示当前位置"
        !location.enabled -> "请在系统设置中开启定位"
        location.unavailable -> "暂时无法获取设备位置"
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
                            locationEnabled = locationEnabled,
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
                    modifier = Modifier.busyShine(location?.searching == true),
                    style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurface,
                )
            }
            if (location?.access == LocationAccess.None && location.askedPermission) {
                if (location.openAppSettings) {
                    TopBarAction("权限设置") {
                        openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    }
                } else {
                    TopBarAction("允许定位", onClick = location.requestPermission)
                }
            } else if (location != null && location.access != LocationAccess.None && !location.enabled) {
                TopBarAction("定位设置") { openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            } else if (location?.unavailable == true) {
                TopBarAction("重新定位", onClick = location.retry)
            }
            if (ready != null) {
                val note = when {
                    ready.syncing -> "正在同步离线地图"
                    !ready.result.savedOffline -> "底图未保存 · 点此重试"
                    ready.places?.savedOffline == true -> "底图及地点已离线保存"
                    else -> "底图已离线保存 · 点此同步地点"
                }
                Text(
                    "$note · 底图 © 上海电机学院",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = when {
                        ready.syncing -> Modifier.busyShine(true)
                        ready.result.savedOffline && ready.places?.savedOffline == true -> Modifier
                        else -> Modifier.clickable(onClickLabel = "重新同步离线地图") {
                            viewModel.load(campus)
                        }.heightIn(min = 48.dp)
                    },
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
