package com.sh1roko.sdjupocket.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.local.CardEffect
import com.sh1roko.sdjupocket.data.local.CardTuning
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.ThemeColorMode
import com.sh1roko.sdjupocket.data.local.ThemeMode
import com.sh1roko.sdjupocket.data.local.UserSettings
import com.sh1roko.sdjupocket.data.local.WallpaperCropRect
import com.sh1roko.sdjupocket.data.local.WallpaperImage
import com.sh1roko.sdjupocket.data.local.WallpaperStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 安全页 UI 状态（PIN 与生物识别）。 */
data class SecurityUiState(
    val pinEnabled: Boolean = false,
    /** 是否正在录入 PIN（null=未进入录入流程） */
    val pinMode: PinMode? = null,
    val biometricUnlock: Boolean = false,
    /** 生物识别是否可用（无硬件 / 未录入 / 宿主不支持都为 false） */
    val biometricAvailable: Boolean = false,
    val message: String? = null,
    val busy: Boolean = false,
)

/** PIN 页当前动作模式。 */
enum class PinMode { Create, ConfirmCreate, VerifyToDisable, VerifyToChange, VerifyToUse }

data class WallpaperUiState(val busy: Boolean = false, val error: String? = null)

/**
 * 设置页 MVVM：外观 / 安全 / 账号相关状态都在这里。
 * 所有写磁盘操作都通过 [SettingsStore] 的 StateFlow 回流到 UI。
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val store = SettingsStore.get(application)

    val settings: StateFlow<UserSettings> = store.settings
    val pinEnabled: StateFlow<Boolean> = store.pinEnabled
    val screenshotProtection get() = store.screenshotProtection

    fun setScreenshotProtection(enabled: Boolean) = store.setScreenshotProtection(enabled)

    val wallpaper: StateFlow<WallpaperImage?> = store.wallpaper.image
    /** 正在进行的壁纸裁剪；非空时外观页显示裁剪界面 */
    val wallpaperCrop = store.wallpaper.crop
    /** 当前壁纸是否留有原图（有才可以不重新选图直接调整区域） */
    val wallpaperHasSource = store.wallpaper.hasSource
    private val _wallpaperStatus = MutableStateFlow(WallpaperUiState())
    val wallpaperStatus = _wallpaperStatus.asStateFlow()

    private val _security = MutableStateFlow(
        SecurityUiState(pinEnabled = store.isPinEnabled, biometricUnlock = store.current.biometricUnlock)
    )
    val security: StateFlow<SecurityUiState> = _security.asStateFlow()

    /** 待确认的第一次 PIN（创建流程用），只存在于内存。 */
    private var pendingPin: String? = null

    fun setOverview(layout: OverviewLayout) = store.setOverview(layout)

    fun setThemeMode(mode: ThemeMode) = store.setThemeMode(mode)
    fun setThemeColorMode(mode: ThemeColorMode) = store.setThemeColorMode(mode)
    fun setManualThemeColor(argb: Int) = store.setManualThemeColor(argb)
    fun setWallpaperOpacity(percent: Int?) = store.setWallpaperOpacity(percent)

    fun setCardEffect(effect: CardEffect) = store.setCardEffect(effect)

    fun setCardTuning(tuning: CardTuning) = store.setCardTuning(tuning)

    fun setBlurTopBar(enabled: Boolean) = store.setBlurTopBar(enabled)

    fun setBlurBottomBar(enabled: Boolean) = store.setBlurBottomBar(enabled)

    fun setTopBarBlurRange(value: Int) = store.setTopBarBlurRange(value)
    fun setTopBarBlurStrength(value: Int) = store.setTopBarBlurStrength(value)
    fun setBottomBarBlurRange(value: Int) = store.setBottomBarBlurRange(value)
    fun setBottomBarBlurStrength(value: Int) = store.setBottomBarBlurStrength(value)

    fun setFloatingBottomBar(enabled: Boolean) = store.setFloatingBottomBar(enabled)

    fun setPredictiveBack(enabled: Boolean) = store.setPredictiveBack(enabled)

    fun setSwipeBack(enabled: Boolean) = store.setSwipeBack(enabled)

    fun setFloatingTopBar(enabled: Boolean) = store.setFloatingTopBar(enabled)

    fun setLiquidGlass(enabled: Boolean) = store.setLiquidGlass(enabled)


    fun setBiometricUnlock(enabled: Boolean) = store.setBiometricUnlock(enabled)

    /** 选图后先进入裁剪，确认区域后才替换当前壁纸。 */
    fun setWallpaper(uri: Uri) = changeWallpaper("无法使用这张图片，请选择其他图片") {
        store.wallpaper.import(uri)
    }

    /** 不重新选图，直接调整当前壁纸使用的区域。 */
    fun startWallpaperRecrop() = changeWallpaper("无法读取当前壁纸的原图，请重新选择图片") {
        store.wallpaper.startRecrop()
    }

    fun applyWallpaperCrop(rect: WallpaperCropRect) = changeWallpaper("无法保存壁纸，请重试") {
        store.wallpaper.applyCrop(rect)
    }

    /** 取消裁剪：丢掉刚选的图；如果是在调整当前壁纸，壁纸保持不变。 */
    fun cancelWallpaperCrop() {
        if (_wallpaperStatus.value.busy) return
        _wallpaperStatus.value = WallpaperUiState()
        viewModelScope.launch {
            runCatching { store.wallpaper.cancelCrop() }
        }
    }

    fun clearWallpaper() = changeWallpaper("无法恢复默认背景，请重试") {
        store.wallpaper.clear()
    }

    private fun changeWallpaper(failureMessage: String, action: suspend () -> Unit) {
        if (_wallpaperStatus.value.busy) return
        _wallpaperStatus.value = WallpaperUiState(busy = true)
        viewModelScope.launch {
            var error: String? = null
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: WallpaperStore.ImageTooLargeException) {
                error = "图片超过 64 MB，请选择较小的图片"
            } catch (_: Exception) {
                error = failureMessage
            } finally {
                _wallpaperStatus.value = WallpaperUiState(error = error)
            }
        }
    }

    fun onBiometricAvailabilityChecked(available: Boolean) {
        _security.update { it.copy(biometricAvailable = available) }
    }

    fun onBiometricUnlockChanged(enabled: Boolean) {
        if (enabled && !store.isPinEnabled) {
            _security.update { it.copy(message = "请先设置 PIN，再开启生物识别") }
            return
        }
        store.setBiometricUnlock(enabled)
        _security.update { it.copy(biometricUnlock = enabled, message = null) }
    }

    // ---------------------------------------------------------------- PIN 流程

    /** 进入「设置 PIN」：先创建再确认。 */
    fun startCreatePin() {
        pendingPin = null
        _security.update { it.copy(pinMode = PinMode.Create, message = null) }
    }

    /** 进入「关闭 PIN」：先验证当前 PIN。 */
    fun startDisablePin() {
        pendingPin = null
        _security.update { it.copy(pinMode = PinMode.VerifyToDisable, message = null) }
    }

    /** 进入「修改 PIN」：先验证旧 PIN，再走创建确认流程。 */
    fun startChangePin() {
        pendingPin = null
        _security.update { it.copy(pinMode = PinMode.VerifyToChange, message = null) }
    }

    fun cancelPinFlow() {
        pendingPin = null
        _security.update { it.copy(pinMode = null, message = null) }
    }

    /**
     * PIN 键盘每输入满 4 位调用一次。
     * - Create：暂存，进入 ConfirmCreate；
     * - ConfirmCreate：一致则落盘（PBKDF2 在 Default 线程），不一致重来；
     * - VerifyToDisable：校验通过后清除 PIN。
     */
    fun submitPin(pin: String) {
        val mode = _security.value.pinMode ?: return
        when (mode) {
            PinMode.Create -> {
                pendingPin = pin
                _security.update { it.copy(pinMode = PinMode.ConfirmCreate, message = null) }
            }

            PinMode.ConfirmCreate -> {
                if (pendingPin != pin) {
                    pendingPin = null
                    _security.update {
                        it.copy(pinMode = PinMode.Create, message = "两次输入不一致，请重新设置")
                    }
                    return
                }
                pendingPin = null
                _security.update { it.copy(busy = true, message = null) }
                viewModelScope.launch {
                    withContext(Dispatchers.Default) { store.setPin(pin) }
                    _security.update {
                        it.copy(busy = false, pinEnabled = true, pinMode = null, message = "PIN 已设置")
                    }
                }
            }

            PinMode.VerifyToDisable -> {
                _security.update { it.copy(busy = true, message = null) }
                viewModelScope.launch {
                    val ok = withContext(Dispatchers.Default) { store.verifyPin(pin) }
                    if (ok) {
                        withContext(Dispatchers.Default) { store.clearPin() }
                        _security.update {
                            it.copy(
                                busy = false,
                                pinEnabled = false,
                                biometricUnlock = false,
                                pinMode = null,
                                message = "已关闭 PIN 与生物识别",
                            )
                        }
                    } else {
                        _security.update { it.copy(busy = false, message = "PIN 不正确") }
                    }
                }
            }

            PinMode.VerifyToChange -> {
                _security.update { it.copy(busy = true, message = null) }
                viewModelScope.launch {
                    val ok = withContext(Dispatchers.Default) { store.verifyPin(pin) }
                    if (ok) {
                        pendingPin = null
                        _security.update {
                            it.copy(busy = false, pinMode = PinMode.Create, message = "请输入新的 PIN")
                        }
                    } else {
                        _security.update { it.copy(busy = false, message = "PIN 不正确") }
                    }
                }
            }

            PinMode.VerifyToUse -> Unit
        }
    }

    fun consumeMessage() {
        _security.update { it.copy(message = null) }
    }

    /** 生物识别回调后同步一次可用性（由 SecurityScreen 首次组合时探测）。 */
    fun refreshPinState() {
        _security.update { it.copy(pinEnabled = store.isPinEnabled) }
    }
}
