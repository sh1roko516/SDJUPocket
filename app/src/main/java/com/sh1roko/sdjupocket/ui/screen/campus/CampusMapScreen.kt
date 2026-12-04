package com.sh1roko.sdjupocket.ui.screen.campus

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.map.Campus
import com.sh1roko.sdjupocket.data.map.CampusMapResult
import com.sh1roko.sdjupocket.data.map.CampusMapStore
import com.sh1roko.sdjupocket.ui.component.BackAction
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

internal sealed interface CampusMapState {
    data object Loading : CampusMapState
    data object Failed : CampusMapState
    data class Ready(val result: CampusMapResult) : CampusMapState
}

internal class CampusMapViewModel(application: Application) : AndroidViewModel(application) {
    private val store = CampusMapStore(application)
    private val mutableStates = MutableStateFlow<Map<Campus, CampusMapState>>(emptyMap())
    val states = mutableStates.asStateFlow()

    init {
        Campus.entries.forEach(::load)
    }

    fun load(campus: Campus) {
        if (states.value[campus] == CampusMapState.Loading) return
        mutableStates.update { it + (campus to CampusMapState.Loading) }
        viewModelScope.launch {
            val state = try {
                CampusMapState.Ready(store.load(campus))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                CampusMapState.Failed
            }
            mutableStates.update { it + (campus to state) }
        }
    }
}

@Composable
internal fun CampusMapScreen(onBack: () -> Unit, viewModel: CampusMapViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val states by viewModel.states.collectAsState()
    var campus by rememberSaveable { mutableStateOf(Campus.Lingang) }
    var location by remember { mutableStateOf<Location?>(null) }
    var locating by remember { mutableStateOf(false) }
    var locationMessage by remember { mutableStateOf<String?>(null) }
    var focusRequest by remember { mutableIntStateOf(0) }
    val ready = states[campus] as? CampusMapState.Ready
    val currentFix = location
    val pos = currentFix?.let { campus.project(it.longitude, it.latitude) }
    val marker = pos?.takeIf { ready?.result?.map?.bounds?.distanceTo(it) == 0f }

    @SuppressLint("MissingPermission")
    fun locate() {
        val precise = context.hasLocationPermission(ACCESS_FINE_LOCATION)
        if (!precise && !context.hasLocationPermission(ACCESS_COARSE_LOCATION)) {
            locationMessage = "允许位置权限后即可在地图上定位"
            return
        }
        val manager = context.getSystemService(LocationManager::class.java)
        if (manager == null || !LocationManagerCompat.isLocationEnabled(manager)) {
            locationMessage = "请先在系统设置中开启定位"
            return
        }
        locating = true
        locationMessage = null
        location = null
        scope.launch {
            try {
                val fix = findCampusLocation(context, precise)
                location = fix
                if (fix == null) locationMessage = "暂未获取到位置，可前往开阔区域后重试"
                else focusRequest++
            } finally {
                locating = false
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locate()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = pageBackgroundColor(),
        topBar = {
            SmallTopAppBar(
                title = "校园地图",
                color = pageBackgroundColor(),
                navigationIcon = { BackAction(onBack) },
                actions = {
                    TopBarAction(
                        label = if (locating) "定位中" else "定位",
                        enabled = ready != null && !locating,
                    ) {
                        if (context.hasLocationPermission(ACCESS_FINE_LOCATION) || context.hasLocationPermission(ACCESS_COARSE_LOCATION)) {
                            locate()
                        } else {
                            permission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
                        }
                    }
                },
            )
        },
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CampusSelector(campus) { campus = it }
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp))
                    .background(MiuixTheme.colorScheme.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (ready != null) {
                    CampusMapCanvas(
                        campusTitle = campus.title,
                        map = ready.result.map,
                        position = marker,
                        accuracy = currentFix?.accuracy ?: 0f,
                        focusRequest = focusRequest,
                    )
                } else {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (states[campus] == CampusMapState.Failed) {
                            Text("暂时无法加载${campus.title}地图，请联网后重试", textAlign = TextAlign.Center)
                            Button(onClick = { Campus.entries.filter { states[it] == CampusMapState.Failed }.forEach(viewModel::load) }) {
                                Text("重试")
                            }
                        } else {
                            Text("正在加载${campus.title}地图…")
                        }
                    }
                }
            }
            val status = when {
                locating -> "正在获取设备位置…"
                locationMessage != null -> locationMessage
                currentFix != null && ready != null && marker == null -> "当前位置在${campus.title}地图范围外"
                marker != null -> "已定位，精度约 ${currentFix.accuracy.roundToInt()} 米"
                else -> null
            }
            status?.let {
                Text(it, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurface)
            }
            if (ready != null) {
                val note = if (ready.result.savedOffline) "已保存离线地图" else "未能保存离线地图"
                Text(
                    "${campus.title} · $note\n底图 © 上海电机学院可视化位置服务",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                if (!ready.result.savedOffline) {
                    TopBarAction("重试保存") { viewModel.load(campus) }
                }
            }
        }
    }
}

@Composable
private fun CampusSelector(selected: Campus, onSelect: (Campus) -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceContainer).selectableGroup().padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Campus.entries.forEach { campus ->
            val isSelected = selected == campus
            Box(
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) colors.primary.copy(alpha = 0.14f) else colors.surfaceContainer)
                    .selectable(isSelected, role = Role.RadioButton, onClick = { onSelect(campus) })
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(campus.title, style = MiuixTheme.textStyles.body2, color = if (isSelected) colors.primary else colors.onSurface)
            }
        }
    }
}

private fun Context.hasLocationPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PERMISSION_GRANTED
