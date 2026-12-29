package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import com.sh1roko.sdjupocket.data.local.*
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.ui.screen.appearance.ThemeColorPicker
import com.sh1roko.sdjupocket.ui.util.DadaBitmap
import com.sh1roko.sdjupocket.ui.util.DadaRenderer
import com.sh1roko.sdjupocket.ui.viewmodel.paymentOperation
import java.io.File
import java.nio.ByteBuffer
import java.util.Base64
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val shapes = listOf("经典方格", "圆点", "横向胶囊", "纵向胶囊")
private val presets = listOf(
    "经典" to DadaStyle(),
    "海风" to DadaStyle(DadaShape.Horizontal, 0xff1599ad.toInt(), true, 0xff233d9b.toInt()),
    "松林" to DadaStyle(DadaShape.Dots, 0xff087667.toInt(), true, 0xff173d43.toInt()),
    "暮色" to DadaStyle(DadaShape.Vertical, 0xff6446bf.toInt(), true, 0xffac2655.toInt()),
)

@Composable
internal fun DadaStyleScreen(onBack: () -> Unit, active: Boolean) {
    // Separate the ActivityResult registration as well as the editing coroutine on module restart.
    val modules by ServiceLocator.modules.state.collectAsState()
    if (!modules.enabled(Builtin.Payment)) return
    key(modules.activation(Builtin.Payment)) {
        PaymentStyle(onBack, active)
    }
}

@Composable
private fun PaymentStyle(onBack: () -> Unit, active: Boolean) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    val settings by store.settings.collectAsState()
    val style = settings.dada ?: DadaStyle()
    val scope = rememberCoroutineScope()
    val operation = remember { paymentOperation() }
    val editing by rememberUpdatedState(active)
    fun save(next: DadaStyle) {
        if (!editing) return
        try {
            operation?.commit(EmptyCoroutineContext) { store.setDada(next) }
        } catch (_: CancellationException) {
            // The owning account or payment module has already changed.
        }
    }
    var picking by rememberSaveable { mutableIntStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && editing && operation != null) scope.launch {
            operation.check(coroutineContext)
            importing = true
            importError = false
            try {
                val tile = withContext(Dispatchers.IO) { importLogo(context, uri, store.wallpaper) }
                save((store.current.dada ?: DadaStyle()).copy(logo = DadaLogo.Image, image = tile))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                importError = true
            } finally {
                importing = false
            }
        }
    }
    val preview by produceState<DadaBitmap?>(null, style) {
        value = withContext(Dispatchers.Default) { DadaRenderer.render(DadaRenderer.DEMO, style) }
    }
    SubPageScaffold("自定义达达码", onBack) {
        Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(192.dp), contentAlignment = Alignment.Center) {
                // These are local demo images. Live payment codes never crossfade.
                Crossfade(preview, animationSpec = tween(180), label = "style preview") { sample ->
                    if (sample != null) Image(sample.bitmap.asImageBitmap(), "样式预览", Modifier.fillMaxSize())
                    else LoadingHint("正在生成预览")
                }
            }
            Text(if (preview?.fallback == true) "该样式识别失败，已回退为黑白码" else "样式预览 · 示例码不可付款",
                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        SettingsSection("样式") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
                presets.forEach { (title, preset) ->
                    val selected = style.copy(shape = preset.shape, ink = preset.ink, end = preset.end, gradient = preset.gradient)
                    val on = style == selected
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .clickable { save(selected) }.padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val end = if (preset.gradient) preset.end else preset.ink
                        val selection = animateFloatAsState(if (on) 1f else 0f, tween(190), label = "code swatch")
                        Box(Modifier.size(40.dp).graphicsLayer {
                            scaleX = 0.9f + selection.value * 0.1f
                            scaleY = scaleX
                        }.border(2.dp,
                            if (on) MiuixTheme.colorScheme.primary else Color.Transparent, CircleShape)
                            .padding(4.dp).background(Brush.linearGradient(listOf(Color(preset.ink), Color(end))), CircleShape))
                        Text(title, color = if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                            style = MiuixTheme.textStyles.footnote1)
                    }
                }
            }
            SettingsRowDivider()
            WindowDropdownPreference(items = shapes, selectedIndex = style.shape.ordinal, title = "码点形状",
                onSelectedIndexChange = { save(style.copy(shape = DadaShape.entries[it])) })
            SettingsRowDivider()
            SettingNavRow(if (style.gradient) "起始色" else "二维码颜色", value = hex(style.ink)) { picking = 1 }
            SettingsRowDivider()
            SettingSwitchRow("渐变色", style.gradient, { save(style.copy(gradient = it)) })
            SettingsReveal(style.gradient) {
                SettingsRowDivider()
                SettingNavRow("结束色", value = hex(style.end)) { picking = 2 }
            }
            SettingsRowDivider()
            SettingSwitchRow("透明背景", style.transparent, { save(style.copy(transparent = it)) },
                subtitle = "移除白底。深色或复杂壁纸可能影响识别，付款时可临时切回黑白码。")
        }
        SettingsSection("中心图标") {
            SettingSwitchRow("启用图标", style.logo != DadaLogo.None, {
                save(style.copy(logo = when {
                    !it -> DadaLogo.None
                    style.image.isNotEmpty() -> DadaLogo.Image
                    else -> DadaLogo.Campus
                }))
            })
            SettingsReveal(style.logo != DadaLogo.None) {
                SettingsRowDivider()
                SettingsRow("电光书页", subtitle = "内置图标", onClick = { save(style.copy(logo = DadaLogo.Campus)) },
                    trailing = { if (style.logo == DadaLogo.Campus) Text("已选", color = MiuixTheme.colorScheme.primary) })
            }
            SettingsRowDivider()
            if (importing) LoadingHint("正在读取图片", Modifier.padding(16.dp))
            else SettingNavRow(if (style.image.isBlank()) "选择图片" else "更换图片",
                subtitle = if (importError) "图片无法读取，请选择其他图片" else "居中裁剪成正方形，只保存缩略图") {
                if (!importing && editing) picker.launch("image/*")
            }
            SettingsReveal(style.image.isNotBlank()) {
                SettingsRowDivider()
                SettingsReveal(style.logo != DadaLogo.Image) {
                    SettingsRow("使用已选图片", onClick = { save(style.copy(logo = DadaLogo.Image)) })
                    SettingsRowDivider()
                }
                SettingsRow("移除自定义图片", onClick = confirmAction(
                    "移除自定义图片？", "将删除应用内保存的图标。正在使用该图标时，二维码将不再显示图标。", "移除",
                ) {
                    save(style.copy(image = "", logo = if (style.logo == DadaLogo.Image) DadaLogo.None else style.logo))
                })
            }
        }
        SettingsSection("消费提醒") {
            SettingSwitchRow("新消费弹窗", style.receipts, { save(style.copy(receipts = it)) },
                subtitle = "优先查询电机一卡通当前付款码的通知。使用融合门户码时改为检查校园卡流水，可能延迟或包含实体卡消费。")
        }
        Text("样式自动保存。浅色会自动加深，启用图标时使用高容错。图标及样式随个性化设置备份。",
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 12.dp), style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
    if (active && picking != 0) {
        ThemeColorPicker(if (picking == 1) style.ink else style.end, onDismiss = { picking = 0 },
            title = "二维码调色板", onApply = {
                val color = DadaRenderer.ink(it)
                save(if (picking == 1) style.copy(ink = color) else style.copy(end = color))
                picking = 0
            })
    }
}

private fun hex(argb: Int) = "#%06X".format(argb and 0xffffff)

internal fun importLogo(context: android.content.Context, uri: Uri, decoder: WallpaperStore): String {
    val file = File.createTempFile("dada-logo-", ".image", context.cacheDir)
    try {
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            file.outputStream().use { output ->
                val buffer = ByteArray(16384)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 24 * 1024 * 1024)
                    output.write(buffer, 0, count)
                }
            }
        }
        val full = decoder.decodeUpright(file, 768)
        val side = minOf(full.width, full.height)
        val square = Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side)
        val edge = DadaStyle.EDGE
        val tile = square.scale(edge, edge)
        val pixels = IntArray(edge * edge)
        tile.getPixels(pixels, 0, edge, 0, 0, edge, edge)
        if (tile !== square) tile.recycle()
        if (square !== full) square.recycle()
        full.recycle()
        require(pixels.any { it ushr 24 > 0 })
        val bytes = ByteBuffer.allocate(pixels.size * 4)
        bytes.asIntBuffer().put(pixels)
        return Base64.getEncoder().encodeToString(bytes.array())
    } finally {
        file.delete()
    }
}
