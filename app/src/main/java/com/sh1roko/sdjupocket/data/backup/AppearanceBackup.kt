package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.data.local.CardEffect
import com.sh1roko.sdjupocket.data.local.CardEffects
import com.sh1roko.sdjupocket.data.local.CardTuning
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.data.local.ThemeColorMode
import com.sh1roko.sdjupocket.data.local.ThemeMode
import com.sh1roko.sdjupocket.data.local.UserSettings
import java.io.DataInputStream
import java.io.DataOutputStream

// Explicit allow-list. Device security, image files and authentication settings never enter this block.
internal fun DataOutputStream.writeAppearance(settings: UserSettings?) {
    writeBoolean(settings != null)
    if (settings == null) return
    with(settings) {
        writeUTF(overview.encode())
        writeUTF(themeMode.name)
        writeUTF(themeColorMode.name)
        writeInt(manualThemeColor)
        writeInt(wallpaperOpacity ?: -1)
        writeUTF(cards.selected.id)
        val effects = CardEffect.entries.filterNot { it == CardEffect.None }
        writeInt(effects.size)
        for (effect in effects) {
            writeUTF(effect.id)
            val tuning = cards[effect]
            writeInt(tuning.opacity ?: -1)
            writeInt(tuning.radiusDp)
            writeInt(tuning.strength)
        }
        writeBoolean(blurTopBar)
        writeBoolean(blurBottomBar)
        writeInt(topBarBlurRange)
        writeInt(topBarBlurStrength)
        writeInt(bottomBarBlurRange)
        writeInt(bottomBarBlurStrength)
        writeBoolean(floatingBottomBar)
        writeBoolean(floatingTopBar)
        writeBoolean(predictiveBack)
        writeBoolean(swipeBack)
        writeBoolean(liquidGlass)
    }
}

internal fun DataInputStream.readAppearance(): UserSettings? {
    fun number(range: IntRange) = readInt().also { require(it in range) }
    fun percent() = number(-1..100).takeIf { it >= 0 }
    fun effect(): CardEffect {
        val id = readUTF()
        return CardEffect.entries.single { it.id == id }
    }
    if (!readBoolean()) return null
    val layout = OverviewLayout.decode(readUTF())
    val theme = ThemeMode.valueOf(readUTF())
    val color = ThemeColorMode.valueOf(readUTF())
    val manual = readInt()
    val opacity = percent()
    val selected = effect()
    val profiles = buildMap {
        repeat(number(0 until CardEffect.entries.size)) {
            val key = effect()
            require(key != CardEffect.None && key !in this)
            val tuning = CardTuning(percent(), readInt(), readInt())
            require(tuning.normalized(key) == tuning)
            put(key, tuning)
        }
    }
    return UserSettings(
        overview = layout, themeMode = theme, themeColorMode = color, manualThemeColor = manual,
        wallpaperOpacity = opacity, cards = CardEffects(selected, profiles),
        blurTopBar = readBoolean(), blurBottomBar = readBoolean(),
        topBarBlurRange = number(UserSettings.BAR_BLUR_RANGE),
        topBarBlurStrength = number(UserSettings.BAR_BLUR_STRENGTH),
        bottomBarBlurRange = number(UserSettings.BAR_BLUR_RANGE),
        bottomBarBlurStrength = number(UserSettings.BAR_BLUR_STRENGTH),
        floatingBottomBar = readBoolean(), floatingTopBar = readBoolean(),
        predictiveBack = readBoolean(), swipeBack = readBoolean(), liquidGlass = readBoolean(),
    )
}
