package com.sh1roko.sdjupocket.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import kotlinx.coroutines.delay

/** Align updates with wall time and refresh immediately on resume, even across midnight. */
@Composable
internal fun rememberCampusClock(active: Boolean, tickMillis: Long = 30_000L): State<Instant> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(Instant.now(), lifecycle, active, tickMillis) {
        if (!active) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = Instant.now()
                value = now
                delay(tickMillis - now.toEpochMilli() % tickMillis)
            }
        }
    }
}
