package com.sh1roko.sdjupocket.ui.screen.appearance

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.ThemeMode
import com.sh1roko.sdjupocket.data.local.UserSettings
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.LocalCardStyle
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.supportsCardBlur
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

@Composable
fun AppearanceScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(),
) {
    val settings by viewModel.settings.collectAsState()
    val appearance by viewModel.wallpaper.collectAsState()
    val wallpaper = appearance?.bitmap
    val wallpaperStatus by viewModel.wallpaperStatus.collectAsState()
    val crop by viewModel.wallpaperCrop.collectAsState()
    val hasWallpaperSource by viewModel.wallpaperHasSource.collectAsState()
    var paletteOpen by rememberSaveable { mutableStateOf(false) }
    val wallpaperOpacity = settings.wallpaperOpacityPercent(LocalIsDarkTheme.current)
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let(viewModel::setWallpaper)
    }

    SubPageScaffold(title = "外观", onBack = onBack, modifier = modifier) {
        SettingsSection("配色") {
            ThemeModePicker(selectedMode = settings.themeMode, onSelect = viewModel::setThemeMode)
        }
        ThemeColorSettings(
            mode = settings.themeColorMode,
            manualColor = settings.manualThemeColor,
            hasWallpaper = wallpaper != null,
            onModeChange = viewModel::setThemeColorMode,
            onOpenPalette = { paletteOpen = true },
        )
        SettingsSection("全局壁纸") {
            wallpaper?.let { bitmap ->
                Image(
                    bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                    contentDescription = "当前壁纸预览",
                    contentScale = ContentScale.Crop,
                    alpha = wallpaperOpacity / 100f,
                    modifier = Modifier.fillMaxWidth().height(148.dp)
                        .background(MiuixTheme.colorScheme.background),
                )
            }
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (wallpaper == null) {
                    Text(
                        "选择图片作为应用内背景；选图后可缩放、拖动，圈定要使用的区域。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("壁纸不透明度", modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1)
                        Text("$wallpaperOpacity%", style = MiuixTheme.textStyles.footnote1)
                        TopBarAction(
                            label = "恢复默认",
                            enabled = settings.wallpaperOpacity != null && !wallpaperStatus.busy,
                        ) { viewModel.setWallpaperOpacity(null) }
                    }
                    Slider(
                        value = wallpaperOpacity.toFloat(),
                        valueRange = 0f..100f,
                        onValueChange = { viewModel.setWallpaperOpacity(it.roundToInt()) },
                        enabled = !wallpaperStatus.busy,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "壁纸不透明度" },
                    )
                }
                Button(
                    onClick = { photoPicker.launch("image/*") },
                    enabled = !wallpaperStatus.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(when {
                        wallpaperStatus.busy -> "正在处理…"
                        wallpaper == null -> "选择图片"
                        else -> "更换壁纸"
                    })
                }
                if (wallpaper != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (hasWallpaperSource) {
                            Button(
                                onClick = viewModel::startWallpaperRecrop,
                                enabled = !wallpaperStatus.busy,
                                modifier = Modifier.weight(1f),
                            ) { Text("调整区域") }
                        }
                        Button(
                            onClick = viewModel::clearWallpaper,
                            enabled = !wallpaperStatus.busy,
                            modifier = Modifier.weight(1f),
                        ) { Text("恢复默认背景") }
                    }
                    if (!hasWallpaperSource) {
                        Text(
                            "这张壁纸是旧版本设置的；重新选择一次图片后，就能缩放、拖动圈定使用的区域。",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
                wallpaperStatus.error?.let { message ->
                    Text(
                        message,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.error,
                    )
                }
            }
        }
        SettingsSection("卡片") {
            val opacity = (LocalCardStyle.current.opacity * 100).roundToInt()
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("卡片背景不透明度", modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1)
                    Text("$opacity%", style = MiuixTheme.textStyles.footnote1)
                    TopBarAction("恢复默认", enabled = settings.cardOpacity != null) { viewModel.setCardOpacity(null) }
                }
                Slider(
                    value = opacity.toFloat(),
                    valueRange = 0f..100f,
                    onValueChange = { viewModel.setCardOpacity(it.roundToInt()) },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "卡片背景不透明度滑块" },
                )
            }
            SettingsRowDivider()
            SettingSwitchRow(
                title = "卡片背景模糊",
                subtitle = when {
                    !supportsCardBlur -> "需要 Android 13 或更高版本"
                    wallpaper == null -> "添加壁纸后可见"
                    wallpaperOpacity == 0 -> "提高壁纸不透明度后可见"
                    else -> "为页面卡片的背景应用高斯模糊"
                },
                checked = settings.blurCards && supportsCardBlur,
                enabled = supportsCardBlur,
                onCheckedChange = viewModel::setBlurCards,
            )
            if (settings.blurCards && supportsCardBlur) {
                SettingsRowDivider()
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("模糊半径", style = MiuixTheme.textStyles.footnote1)
                        Text("${settings.cardBlurRadiusDp} dp", style = MiuixTheme.textStyles.footnote1)
                    }
                    val range = UserSettings.CARD_BLUR_RADIUS_RANGE_DP
                    Slider(
                        value = settings.cardBlurRadiusDp.toFloat(),
                        valueRange = range.first.toFloat()..range.last.toFloat(),
                        onValueChange = { viewModel.setCardBlurRadius(it.roundToInt()) },
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "卡片模糊半径" },
                    )
                }
            }
        }
        SettingsSection("返回手势") {
            SettingSwitchRow(
                title = "预测性返回手势",
                subtitle = "使用系统返回手势，从屏幕左右边缘向内滑动预览上一页",
                checked = settings.predictiveBack,
                onCheckedChange = viewModel::setPredictiveBack,
            )
            SettingsRowDivider()
            SettingSwitchRow(
                title = "横移返回手势",
                subtitle = "在详情页内向右滑动返回上一级",
                checked = settings.swipeBack,
                onCheckedChange = viewModel::setSwipeBack,
            )
        }

        // 顶栏和底栏的选项一一对应：各自是「模糊」或「悬浮」二选一，液态玻璃同时作用于两个悬浮栏。
        SettingsSection("顶栏与底栏") {
            if (!settings.floatingTopBar) {
                SettingSwitchRow(
                    title = "模糊顶栏",
                    subtitle = "模糊主页面顶栏下方的内容",
                    checked = settings.blurTopBar,
                    onCheckedChange = viewModel::setBlurTopBar,
                )
                if (settings.blurTopBar) {
                    BarBlurSliders(
                        label = "顶栏",
                        range = settings.topBarBlurRange,
                        strength = settings.topBarBlurStrength,
                        onRangeChange = viewModel::setTopBarBlurRange,
                        onStrengthChange = viewModel::setTopBarBlurStrength,
                    )
                }
                SettingsRowDivider()
            }
            SettingSwitchRow(
                title = "悬浮顶栏",
                checked = settings.floatingTopBar,
                onCheckedChange = viewModel::setFloatingTopBar,
            )
            SettingsRowDivider()
            if (!settings.floatingBottomBar) {
                SettingSwitchRow(
                    title = "模糊底栏",
                    subtitle = "模糊底部导航栏下方的内容",
                    checked = settings.blurBottomBar,
                    onCheckedChange = viewModel::setBlurBottomBar,
                )
                if (settings.blurBottomBar) {
                    BarBlurSliders(
                        label = "底栏",
                        range = settings.bottomBarBlurRange,
                        strength = settings.bottomBarBlurStrength,
                        onRangeChange = viewModel::setBottomBarBlurRange,
                        onStrengthChange = viewModel::setBottomBarBlurStrength,
                    )
                }
                SettingsRowDivider()
            }
            SettingSwitchRow(
                title = "悬浮底栏",
                checked = settings.floatingBottomBar,
                onCheckedChange = viewModel::setFloatingBottomBar,
            )
            if (settings.floatingTopBar || settings.floatingBottomBar) {
                SettingsRowDivider()
                SettingSwitchRow(
                    title = "液态玻璃效果",
                    subtitle = "同时作用于悬浮顶栏和悬浮底栏",
                    checked = settings.liquidGlass,
                    onCheckedChange = viewModel::setLiquidGlass,
                )
            }
        }
    }
    if (paletteOpen) {
        ThemeColorPicker(
            initialColor = settings.manualThemeColor,
            onDismiss = { paletteOpen = false },
            onApply = { color ->
                viewModel.setManualThemeColor(color)
                paletteOpen = false
            },
        )
    }
    crop?.let { session ->
        WallpaperCropDialog(
            preview = remember(session.preview) { session.preview.asImageBitmap() },
            busy = wallpaperStatus.busy,
            error = wallpaperStatus.error,
            onCancel = viewModel::cancelWallpaperCrop,
            onConfirm = viewModel::applyWallpaperCrop,
        )
    }
}

@Composable
private fun BarBlurSliders(
    label: String,
    range: Int,
    strength: Int,
    onRangeChange: (Int) -> Unit,
    onStrengthChange: (Int) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("模糊范围", style = MiuixTheme.textStyles.footnote1)
            Text("${range}%", style = MiuixTheme.textStyles.footnote1)
        }
        Slider(
            value = range.toFloat(),
            valueRange = UserSettings.BAR_BLUR_RANGE.first.toFloat()..UserSettings.BAR_BLUR_RANGE.last.toFloat(),
            onValueChange = { onRangeChange(it.roundToInt()) },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${label}模糊范围" },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("模糊强度", style = MiuixTheme.textStyles.footnote1)
            Text("${strength}%", style = MiuixTheme.textStyles.footnote1)
        }
        Slider(
            value = strength.toFloat(),
            valueRange = UserSettings.BAR_BLUR_STRENGTH.first.toFloat()..UserSettings.BAR_BLUR_STRENGTH.last.toFloat(),
            onValueChange = { onStrengthChange(it.roundToInt()) },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${label}模糊强度" },
        )
    }
}

@Composable
private fun ThemeModePicker(selectedMode: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth()
            .selectableGroup()
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (mode in ThemeMode.entries) {
            val selected = mode == selectedMode
            Box(
                modifier = Modifier.weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .then(if (selected) Modifier.background(colors.primary.copy(alpha = 0.20f)) else Modifier)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(mode) })
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when (mode) {
                        ThemeMode.System -> "跟随系统"
                        ThemeMode.Light -> "浅色"
                        ThemeMode.Dark -> "深色"
                    },
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
