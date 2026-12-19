package com.sh1roko.sdjupocket.data.local

import org.junit.Assert.assertEquals
import org.junit.Test

class CardEffectsTest {
    @Test fun legacyOpaqueCardsDoNotEnableAnEffect() {
        for (opacity in listOf(null, 100)) {
            val cards = CardEffects.legacy(false, opacity, 20)
            assertEquals(CardEffect.None, cards.selected)
            assertEquals(100, cards.current.opacity)
        }
    }

    @Test fun legacyTransparentCardsRetainTheirOpacityAndPreviousRadius() {
        val cards = CardEffects.legacy(false, 0, 31)
        assertEquals(CardEffect.Translucent, cards.selected)
        assertEquals(0, cards.current.opacity)
        assertEquals(31, cards[CardEffect.Gaussian].radiusDp)
    }

    @Test fun legacyGaussianKeepsCustomAndAdaptiveOpacity() {
        val cards = CardEffects.legacy(true, 62, 24)
        assertEquals(CardEffect.Gaussian, cards.selected)
        assertEquals(CardTuning(62, 24), cards.current)
        val adaptive = CardEffects.legacy(true, null, 20).current
        assertEquals(46, adaptive.opacityPercent(0))
        assertEquals(62, adaptive.opacityPercent(50))
        assertEquals(78, adaptive.opacityPercent(100))
    }

    @Test fun adaptiveGaussianStaysOpaqueWhenBlurCannotRun() {
        val adaptive = CardEffects.legacy(true, null, 20).current
        assertEquals(100, adaptive.resolvedOpacityPercent(70, CardEffect.Gaussian, blurAvailable = false))
        assertEquals(68, adaptive.resolvedOpacityPercent(70, CardEffect.Gaussian, blurAvailable = true))
        assertEquals(100, adaptive.resolvedOpacityPercent(0, CardEffect.Gaussian, blurAvailable = false))
        // Explicit opacity and non-adaptive presets are not rewritten.
        val explicit = CardTuning(62, 20)
        assertEquals(62, explicit.resolvedOpacityPercent(70, CardEffect.Gaussian, blurAvailable = false))
        val frosted = CardTuning(null, 18, 40)
        assertEquals(68, frosted.resolvedOpacityPercent(70, CardEffect.Frosted, blurAvailable = false))
    }

    @Test fun editsAndResetOnlyAffectTheSelectedProfile() {
        val frost = CardTuning(44, 8, 92)
        val liquid = CardTuning(19, 7, 77)
        val cards = CardEffects(CardEffect.Frosted).tune(frost)
            .copy(selected = CardEffect.Liquid).tune(liquid)
            .copy(selected = CardEffect.None).tune(CardTuning(0))
        assertEquals(100, cards.current.opacity)
        assertEquals(liquid, cards[CardEffect.Liquid])
        val reset = cards.copy(selected = CardEffect.Liquid).tune(CardEffect.Liquid.defaults)
        assertEquals(CardEffect.Liquid.defaults, reset.current)
        assertEquals(frost, reset[CardEffect.Frosted])
    }

    @Test fun outOfRangeValuesAreClampedAndIrrelevantOptionsAreDiscarded() {
        val value = CardTuning(-1, 150, 170)
        assertEquals(CardTuning(0, 48, 100), value.normalized(CardEffect.Liquid))
        assertEquals(CardTuning(0, 48), value.normalized(CardEffect.Gaussian))
        assertEquals(CardTuning(0), value.normalized(CardEffect.Translucent))
        assertEquals(CardTuning(100, 2, 0), CardTuning(150, -1, -20).normalized(CardEffect.Frosted))
    }
}
