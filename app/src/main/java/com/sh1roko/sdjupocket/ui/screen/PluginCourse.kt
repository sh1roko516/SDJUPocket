package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.withContext

/** All visible, independently authorized cards share one local projection. Never start the timetable UI or sync. */
@Composable
internal fun rememberPluginCourse(
    active: Boolean,
    cards: List<WorkspaceCard>,
    modules: ModuleSnapshot,
    scroll: LazyListState,
): State<String?>? {
    val surface = LocalPlugins.current
    if (surface.cards.isEmpty()) return null
    val candidates = remember(surface, cards, modules) {
        buildMap {
            for (card in cards) {
                if (!card.visible || !card.supported) continue
                val binding = surface.cards[card.type] ?: continue
                if (surface.readsCourse(binding, modules)) put(card.instance, binding)
            }
        }
    }
    return rememberVisibleCourse(active, candidates, modules, scroll)
}

@Composable
internal fun rememberVisibleCourse(
    active: Boolean,
    candidates: Map<String, CardBinding>,
    modules: ModuleSnapshot,
    scroll: LazyListState,
): State<String?>? {
    if (candidates.isEmpty()) return null
    val surface = LocalPlugins.current
    val visible by remember(scroll, surface, candidates) {
        derivedStateOf {
            scroll.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { candidates[it.key] }
        }
    }
    val binding = visible ?: return null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Scrolling between visible cards changes who authorizes the next read, not the shared
    // projection. Losing the last visible card, account, grant or activation drops both.
    return key(surface, modules) {
        val reader by rememberUpdatedState(binding)
        val foreground by rememberUpdatedState(active)
        produceState<String?>(null, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    // Retain already visible text through a child transition. Stop reads
                    // while covered, and clear on pause, revocation or loss of the last card.
                    snapshotFlow { foreground }.collectLatest { shown ->
                        if (!shown) return@collectLatest
                        CampusDataChanges.events.onSubscription { emit(Unit) }.collectLatest {
                            while (true) {
                                val owner = reader
                                if (!surface.readsCourse(owner, modules)) break
                                val text = try {
                                    withContext(Dispatchers.IO) {
                                        surface.courseText(owner, modules, LocalDateTime.now(campusTimeZone))
                                    }
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    "暂时无法读取离线课表"
                                }
                                value = text.takeIf { surface.readsCourse(reader, modules) }
                                delay(60_000L - System.currentTimeMillis() % 60_000L)
                            }
                            value = null
                        }
                    }
                } finally {
                    value = null
                }
            }
        }
    }
}
