package com.sh1roko.sdjupocket.data.local

enum class CardEffect(val id: String, val defaults: CardTuning) {
    None("none", CardTuning(100)),
    Translucent("translucent", CardTuning(72)),
    Gaussian("gaussian", CardTuning(null, 20)),
    Frosted("frosted", CardTuning(48, 18, 40)),
    Liquid("liquid", CardTuning(36, 4, 60)),
    ;

    val usesBlur get() = defaults.radiusDp > 0
    val usesStrength get() = defaults.strength > 0
}

/** Null opacity preserves the original Gaussian preset that adapts to wallpaper opacity. */
data class CardTuning(val opacity: Int?, val radiusDp: Int = 0, val strength: Int = 0) {
    fun opacityPercent(wallpaperPercent: Int): Int =
        opacity ?: 46 + (wallpaperPercent.coerceIn(0, 100) * 32 + 50) / 100

    /**
     * Opacity used for drawing. A migrated Gaussian with no explicit opacity keeps the old
     * opaque cards when blur cannot run (Android < 13 or no visible wallpaper).
     */
    fun resolvedOpacityPercent(wallpaperPercent: Int, effect: CardEffect, blurAvailable: Boolean): Int =
        if (opacity == null && effect == CardEffect.Gaussian && !blurAvailable) 100
        else opacityPercent(wallpaperPercent)

    fun normalized(effect: CardEffect): CardTuning = CardTuning(
        opacity = opacity?.coerceIn(0, 100) ?: effect.defaults.opacity,
        radiusDp = if (effect.usesBlur) radiusDp.coerceIn(RADIUS_RANGE) else 0,
        strength = if (effect.usesStrength) strength.coerceIn(0, 100) else 0,
    )

    companion object {
        val RADIUS_RANGE = 2..48
    }
}

data class CardEffects(
    val selected: CardEffect = CardEffect.None,
    private val profiles: Map<CardEffect, CardTuning> = emptyMap(),
) {
    operator fun get(effect: CardEffect) = profiles[effect] ?: effect.defaults
    val current get() = get(selected)

    fun tune(value: CardTuning): CardEffects {
        if (selected == CardEffect.None) return this
        return copy(profiles = profiles + (selected to value.normalized(selected)))
    }

    companion object {
        fun legacy(blur: Boolean, opacity: Int?, radius: Int): CardEffects {
            val mode = when {
                blur -> CardEffect.Gaussian
                opacity != null && opacity < 100 -> CardEffect.Translucent
                else -> CardEffect.None
            }
            val gaussian = CardEffect.Gaussian
            val old = CardTuning(if (blur) opacity else null, radius).normalized(gaussian)
            val migrated = CardEffects(mode, mapOf(gaussian to old))
            return if (mode == CardEffect.Translucent) migrated.tune(CardTuning(opacity)) else migrated
        }
    }
}
