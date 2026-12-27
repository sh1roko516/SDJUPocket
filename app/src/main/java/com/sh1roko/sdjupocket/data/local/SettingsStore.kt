package com.sh1roko.sdjupocket.data.local

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** 外观配色方案（跟随系统 / 浅色 / 深色）。 */
enum class ThemeMode {
    System,
    Light,
    Dark,
}

enum class ThemeColorMode { Default, Manual, Wallpaper }

/** 全部用户可调设置项。默认值即「首次安装」的状态。 */
data class UserSettings(
    val overview: OverviewLayout = OverviewLayout(),
    val themeMode: ThemeMode = ThemeMode.System,
    val themeColorMode: ThemeColorMode = ThemeColorMode.Default,
    val manualThemeColor: Int = DEFAULT_MANUAL_COLOR,
    /** 未手动设置时沿用深浅主题各自的默认不透明度。 */
    val wallpaperOpacity: Int? = null,
    val cards: CardEffects = CardEffects(),
    val dada: DadaStyle? = null,
    /** 模糊顶栏（半透明磨砂，低版本降级为半透明）；悬浮顶栏开启时不生效 */
    val blurTopBar: Boolean = false,
    /** 模糊底栏；悬浮底栏开启时不生效 */
    val blurBottomBar: Boolean = false,
    val topBarBlurRange: Int = 100,
    val topBarBlurStrength: Int = 100,
    val bottomBarBlurRange: Int = 100,
    val bottomBarBlurStrength: Int = 100,
    /** 类 Apple 风格悬浮底栏（圆角 + 外边距 + 阴影） */
    val floatingBottomBar: Boolean = false,
    /** 悬浮顶栏（与悬浮底栏同款的胶囊玻璃栏） */
    val floatingTopBar: Boolean = false,
    val predictiveBack: Boolean = true,
    val swipeBack: Boolean = false,
    /** 悬浮栏（顶栏或底栏）的液态玻璃效果（依赖任一悬浮栏） */
    val liquidGlass: Boolean = false,
    /** 生物识别解锁（启动时） */
    val biometricUnlock: Boolean = false,
    val widgets: WidgetAppearance = WidgetAppearance(),
) {
    fun wallpaperOpacityPercent(isDark: Boolean): Int = wallpaperOpacity ?: if (isDark) 24 else 18

    internal companion object {
        val DEFAULT_MANUAL_COLOR = 0xFF3482FF.toInt()
        val BAR_BLUR_RANGE = 50..200
        val BAR_BLUR_STRENGTH = 0..200
    }
}

/**
 * 设置持久化（SharedPreferences + StateFlow）。
 *
 * - 内部维护一个进程级单例（[get]），保证主题 / 底栏等全局开关只有一份状态源；
 * - 所有写操作同时更新内存 StateFlow 与磁盘，Composable 里 collect 即可实时生效；
 * - PIN 使用 PBKDF2WithHmacSHA256 + 随机盐（不自建加密算法），只存盐与派生值，不存明文。
 */
class SettingsStore private constructor(context: Context) {
    val wallpaper = WallpaperStore(context)

    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<UserSettings> = _settings.asStateFlow()

    private val _pinEnabled = MutableStateFlow(prefs.contains(KEY_PIN_HASH))
    val pinEnabled: StateFlow<Boolean> = _pinEnabled.asStateFlow()

    // A decision to allow screenshots is device-local, independent of appearance imports and the PIN.
    private val privacyPrefs by lazy {
        context.applicationContext.getSharedPreferences("sdjupocket_privacy", Context.MODE_PRIVATE)
    }
    private val protection by lazy { MutableStateFlow(privacyPrefs.getBoolean(KEY_SCREEN_PROTECTION, true)) }
    val screenshotProtection: StateFlow<Boolean> by lazy { protection.asStateFlow() }

    fun setScreenshotProtection(enabled: Boolean) {
        privacyPrefs.edit { putBoolean(KEY_SCREEN_PROTECTION, enabled) }
        protection.value = enabled
    }

    /** 当前设置的同步快照（非 Composable 场景用）。 */
    val current: UserSettings get() = _settings.value

    val isPinEnabled: Boolean get() = _pinEnabled.value

    // ---------------------------------------------------------------- 设置项

    fun setWidgetAppearance(style: WidgetAppearance) = update { it.copy(widgets = style) }

    fun setOverview(layout: OverviewLayout) = update { it.copy(overview = layout) }

    fun setDada(style: DadaStyle) = update { it.copy(dada = style) }

    internal fun restoreAppearance(settings: UserSettings) = update {
        settings.copy(biometricUnlock = it.biometricUnlock, dada = settings.dada ?: it.dada)
    }

    fun setThemeMode(mode: ThemeMode) = update { it.copy(themeMode = mode) }

    fun setThemeColorMode(mode: ThemeColorMode) = update { it.copy(themeColorMode = mode) }

    fun setManualThemeColor(argb: Int) = update {
        it.copy(themeColorMode = ThemeColorMode.Manual, manualThemeColor = argb or 0xFF000000.toInt())
    }

    fun setWallpaperOpacity(percent: Int?) = update { it.copy(wallpaperOpacity = percent?.coerceIn(0, 100)) }

    fun setCardEffect(effect: CardEffect) = update { it.copy(cards = it.cards.copy(selected = effect)) }

    fun setCardTuning(tuning: CardTuning) = update { it.copy(cards = it.cards.tune(tuning)) }

    fun setBlurTopBar(enabled: Boolean) = update { it.copy(blurTopBar = enabled) }

    fun setBlurBottomBar(enabled: Boolean) = update { it.copy(blurBottomBar = enabled) }

    fun setTopBarBlurRange(value: Int) = update { it.copy(topBarBlurRange = value.coerceIn(UserSettings.BAR_BLUR_RANGE)) }
    fun setTopBarBlurStrength(value: Int) = update { it.copy(topBarBlurStrength = value.coerceIn(UserSettings.BAR_BLUR_STRENGTH)) }
    fun setBottomBarBlurRange(value: Int) = update { it.copy(bottomBarBlurRange = value.coerceIn(UserSettings.BAR_BLUR_RANGE)) }
    fun setBottomBarBlurStrength(value: Int) = update { it.copy(bottomBarBlurStrength = value.coerceIn(UserSettings.BAR_BLUR_STRENGTH)) }

    /** 关闭悬浮底栏时，若悬浮顶栏也关着则同步关闭液态玻璃，避免出现「玻璃但没有悬浮栏」的悬挂状态。 */
    fun setFloatingBottomBar(enabled: Boolean) = update {
        it.copy(floatingBottomBar = enabled, liquidGlass = liquidGlassIfFloating(enabled, it.floatingTopBar, it.liquidGlass))
    }

    /** 与 [setFloatingBottomBar] 对称：悬浮顶栏和悬浮底栏都关着时才收起液态玻璃。 */
    fun setPredictiveBack(enabled: Boolean) = update { it.copy(predictiveBack = enabled) }

    fun setSwipeBack(enabled: Boolean) = update { it.copy(swipeBack = enabled) }

    fun setFloatingTopBar(enabled: Boolean) = update {
        it.copy(floatingTopBar = enabled, liquidGlass = liquidGlassIfFloating(enabled, it.floatingBottomBar, it.liquidGlass))
    }

    fun setLiquidGlass(enabled: Boolean) = update {
        if (!it.floatingBottomBar && !it.floatingTopBar) it else it.copy(liquidGlass = enabled)
    }

    private fun liquidGlassIfFloating(floatingA: Boolean, floatingB: Boolean, current: Boolean): Boolean =
        if (floatingA || floatingB) current else false

    fun setBiometricUnlock(enabled: Boolean) = update { it.copy(biometricUnlock = enabled) }

    private fun update(transform: (UserSettings) -> UserSettings) {
        val current = _settings.value
        val next = transform(current)
        if (next == current) return
        persist(next)
        _settings.value = next
        if (current.widgets != next.widgets) CampusDataChanges.notifyChanged()
    }

    private fun readCards(): CardEffects {
        val id = prefs.getString(KEY_CARD_EFFECT, null)
        if (id == null) return CardEffects.legacy(
            blur = prefs.getBoolean(KEY_BLUR_CARDS, false),
            opacity = prefs.getInt(KEY_CARD_OPACITY, -1).takeIf { it in 0..100 },
            radius = prefs.getInt(KEY_CARD_BLUR_RADIUS, CardEffect.Gaussian.defaults.radiusDp),
        )
        val selected = CardEffect.entries.firstOrNull { it.id == id } ?: CardEffect.None
        val profiles = CardEffect.entries.filterNot { it == CardEffect.None }.associateWith { effect ->
            val prefix = "card_${effect.id}_"
            val defaults = effect.defaults
            CardTuning(
                opacity = prefs.getInt(prefix + "opacity", -1).takeIf { it in 0..100 },
                radiusDp = prefs.getInt(prefix + "radius", defaults.radiusDp),
                strength = prefs.getInt(prefix + "strength", defaults.strength),
            ).normalized(effect)
        }
        return CardEffects(selected, profiles)
    }

    private fun SharedPreferences.Editor.putCards(cards: CardEffects) {
        val migrating = !prefs.contains(KEY_CARD_EFFECT)
        putString(KEY_CARD_EFFECT, cards.selected.id)
        for (effect in CardEffect.entries) {
            if (effect == CardEffect.None) continue
            val tuning = cards[effect]
            if (!migrating && tuning == current.cards[effect]) continue
            val prefix = "card_${effect.id}_"
            putInt(prefix + "opacity", tuning.opacity ?: -1)
            if (effect.usesBlur) putInt(prefix + "radius", tuning.radiusDp)
            if (effect.usesStrength) putInt(prefix + "strength", tuning.strength)
        }
        if (migrating) {
            remove(KEY_BLUR_CARDS)
            remove(KEY_CARD_OPACITY)
            remove(KEY_CARD_BLUR_RADIUS)
        }
    }

    private fun readSettings(): UserSettings {
        val mode = runCatching {
            ThemeMode.valueOf(prefs.getString(KEY_THEME_MODE, ThemeMode.System.name)!!)
        }.getOrDefault(ThemeMode.System)
        return UserSettings(
            widgets = WidgetAppearance(
                monet = prefs.getBoolean(KEY_WIDGET_MONET, false),
                showIcons = prefs.getBoolean(KEY_WIDGET_ICONS, true),
                changes = runCatching {
                    WidgetOption.decode(prefs.getString(KEY_WIDGET_CONTENT, "").orEmpty())
                }.getOrDefault(emptySet()),
            ),
            overview = prefs.getString(KEY_OVERVIEW, null)?.let {
                runCatching { OverviewLayout.decode(it) }.getOrNull()
            } ?: OverviewLayout(),
            themeMode = mode,
            themeColorMode = runCatching {
                ThemeColorMode.valueOf(prefs.getString(KEY_THEME_COLOR_MODE, "").orEmpty())
            }.getOrDefault(ThemeColorMode.Default),
            manualThemeColor = prefs.getInt(KEY_MANUAL_THEME_COLOR, UserSettings.DEFAULT_MANUAL_COLOR),
            wallpaperOpacity = prefs.getInt(KEY_WALLPAPER_OPACITY, -1).takeIf { it in 0..100 },
            cards = readCards(),
            dada = prefs.getString(KEY_DADA, null)?.let { runCatching { DadaStyle.decode(it) }.getOrNull() },
            blurTopBar = prefs.getBoolean(KEY_BLUR_TOP, false),
            blurBottomBar = prefs.getBoolean(KEY_BLUR_BOTTOM, false),
            topBarBlurRange = prefs.getInt(KEY_TOP_BLUR_RANGE, 100).coerceIn(UserSettings.BAR_BLUR_RANGE),
            topBarBlurStrength = prefs.getInt(KEY_TOP_BLUR_STRENGTH, 100).coerceIn(UserSettings.BAR_BLUR_STRENGTH),
            bottomBarBlurRange = prefs.getInt(KEY_BOTTOM_BLUR_RANGE, 100).coerceIn(UserSettings.BAR_BLUR_RANGE),
            bottomBarBlurStrength = prefs.getInt(KEY_BOTTOM_BLUR_STRENGTH, 100).coerceIn(UserSettings.BAR_BLUR_STRENGTH),
            floatingBottomBar = prefs.getBoolean(KEY_FLOATING_BAR, false),
            predictiveBack = prefs.getBoolean(KEY_PREDICTIVE_BACK, true),
            swipeBack = prefs.getBoolean(KEY_SWIPE_BACK, false),
            floatingTopBar = prefs.getBoolean(KEY_FLOATING_TOP, false),
            liquidGlass = prefs.getBoolean(KEY_LIQUID_GLASS, false),
            biometricUnlock = prefs.getBoolean(KEY_BIOMETRIC, false),
        )
    }

    private fun persist(s: UserSettings) {
        prefs.edit {
            putBoolean(KEY_WIDGET_MONET, s.widgets.monet)
            putBoolean(KEY_WIDGET_ICONS, s.widgets.showIcons)
            putString(KEY_WIDGET_CONTENT, s.widgets.encode())
            if (s.overview != current.overview) putString(KEY_OVERVIEW, s.overview.encode())
            putString(KEY_THEME_MODE, s.themeMode.name)
            putString(KEY_THEME_COLOR_MODE, s.themeColorMode.name)
            putInt(KEY_MANUAL_THEME_COLOR, s.manualThemeColor)
            if (s.cards != current.cards) putCards(s.cards)
            if (s.dada != current.dada) putString(KEY_DADA, s.dada?.encode())
            putBoolean(KEY_BLUR_TOP, s.blurTopBar)
            putBoolean(KEY_BLUR_BOTTOM, s.blurBottomBar)
            putInt(KEY_TOP_BLUR_RANGE, s.topBarBlurRange)
            putInt(KEY_TOP_BLUR_STRENGTH, s.topBarBlurStrength)
            putInt(KEY_BOTTOM_BLUR_RANGE, s.bottomBarBlurRange)
            putInt(KEY_BOTTOM_BLUR_STRENGTH, s.bottomBarBlurStrength)
            putBoolean(KEY_FLOATING_BAR, s.floatingBottomBar)
            putBoolean(KEY_PREDICTIVE_BACK, s.predictiveBack)
            putBoolean(KEY_SWIPE_BACK, s.swipeBack)
            putBoolean(KEY_FLOATING_TOP, s.floatingTopBar)
            putBoolean(KEY_LIQUID_GLASS, s.liquidGlass)
            putBoolean(KEY_BIOMETRIC, s.biometricUnlock)
            val opacity = s.wallpaperOpacity
            if (opacity == null) remove(KEY_WALLPAPER_OPACITY) else putInt(KEY_WALLPAPER_OPACITY, opacity)
        }
    }

    // ---------------------------------------------------------------- PIN

    /** 设置 / 修改 PIN（调用方保证是 4 位数字；耗时操作请放后台线程）。 */
    fun setPin(pin: String) {
        require(pin.length == PIN_LENGTH && pin.all(Char::isDigit)) { "PIN 必须是 $PIN_LENGTH 位数字" }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = pbkdf2(pin, salt, ITERATIONS)
        prefs.edit()
            .putString(KEY_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putInt(KEY_PIN_ITERATIONS, ITERATIONS)
            .apply()
        _pinEnabled.value = true
        CampusDataChanges.notifyChanged()
    }

    /** 校验 PIN；没有任何 PIN 时返回 false。常量时间比较。 */
    fun verifyPin(pin: String): Boolean {
        val saltText = prefs.getString(KEY_PIN_SALT, null) ?: return false
        val hashText = prefs.getString(KEY_PIN_HASH, null) ?: return false
        val iterations = prefs.getInt(KEY_PIN_ITERATIONS, ITERATIONS)
        val salt = runCatching { Base64.decode(saltText, Base64.NO_WRAP) }.getOrNull() ?: return false
        val expected = runCatching { Base64.decode(hashText, Base64.NO_WRAP) }.getOrNull() ?: return false
        val actual = runCatching { pbkdf2(pin, salt, iterations) }.getOrNull() ?: return false
        return MessageDigest.isEqual(expected, actual)
    }

    /** 关闭 PIN，同时关闭生物识别（没有 PIN 兜底时不允许只靠生物识别）。 */
    fun clearPin() {
        prefs.edit()
            .remove(KEY_PIN_SALT)
            .remove(KEY_PIN_HASH)
            .remove(KEY_PIN_ITERATIONS)
            .apply()
        _pinEnabled.value = false
        CampusDataChanges.notifyChanged()
        if (_settings.value.biometricUnlock) setBiometricUnlock(false)
    }

    private fun pbkdf2(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val PIN_LENGTH = 4

        private const val PREFS_NAME = "sdjupocket_settings"
        private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
        private const val ITERATIONS = 60_000
        private const val SALT_BYTES = 16
        private const val KEY_LENGTH_BITS = 256

        private const val KEY_DADA = "dada_appearance"
        private const val KEY_WIDGET_MONET = "widget_monet"
        private const val KEY_WIDGET_CONTENT = "widget_content"
        private const val KEY_WIDGET_ICONS = "widget_icons"
        private const val KEY_OVERVIEW = "overview_layout"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_THEME_COLOR_MODE = "theme_color_mode"
        private const val KEY_MANUAL_THEME_COLOR = "manual_theme_color"
        private const val KEY_WALLPAPER_OPACITY = "wallpaper_opacity_percent"
        private const val KEY_CARD_EFFECT = "card_effect"
        private const val KEY_BLUR_CARDS = "blur_cards"
        private const val KEY_CARD_BLUR_RADIUS = "card_blur_radius_dp"
        private const val KEY_CARD_OPACITY = "card_opacity_percent"
        private const val KEY_BLUR_TOP = "blur_top_bar"
        private const val KEY_BLUR_BOTTOM = "blur_bottom_bar"
        private const val KEY_TOP_BLUR_RANGE = "top_bar_blur_range"
        private const val KEY_TOP_BLUR_STRENGTH = "top_bar_blur_strength"
        private const val KEY_BOTTOM_BLUR_RANGE = "bottom_bar_blur_range"
        private const val KEY_BOTTOM_BLUR_STRENGTH = "bottom_bar_blur_strength"
        private const val KEY_FLOATING_BAR = "floating_bottom_bar"
        private const val KEY_PREDICTIVE_BACK = "predictive_back"
        private const val KEY_SWIPE_BACK = "swipe_back"
        private const val KEY_FLOATING_TOP = "floating_top_bar"
        private const val KEY_LIQUID_GLASS = "liquid_glass"
        private const val KEY_SCREEN_PROTECTION = "screenshot_protection"
        private const val KEY_BIOMETRIC = "biometric_unlock"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_PIN_ITERATIONS = "pin_iterations"

        @Volatile
        private var instance: SettingsStore? = null

        /** 进程级单例；先调用者用 Application/Activity Context 初始化，之后可无参复用。 */
        fun get(context: Context): SettingsStore = instance ?: synchronized(this) {
            instance ?: SettingsStore(context.applicationContext).also { instance = it }
        }
    }
}
