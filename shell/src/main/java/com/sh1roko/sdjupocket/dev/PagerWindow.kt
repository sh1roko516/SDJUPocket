package com.sh1roko.sdjupocket.dev

import androidx.compose.runtime.mutableStateMapOf
import com.sh1roko.sdjupocket.platform.runtime.NativePage
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull

/** The same layout check drives navigation and previews, independent of plugin or provider identity. */
internal class Timetable(val pager: PageNode.Pager, val grid: PageNode.Grid) {
    fun step(event: PageEvent): Int? = when {
        event.target != pager.id -> null
        event.value == "next" && pager.index < pager.count -> 1
        event.value == "previous" && pager.index > 1 -> -1
        else -> null
    }
}

internal fun NativePage.timetable(): Timetable? {
    if (title.isEmpty() && actions.isEmpty()) return null
    val controls = sections.flatMap { it.nodes }.filterNot { it.id in actions || it is PageNode.Text }
    if (controls.size != 2) return null
    val pager = controls[0] as? PageNode.Pager ?: return null
    val grid = controls[1] as? PageNode.Grid ?: return null
    return if (grid.presentation == "timetable") Timetable(pager, grid) else null
}

private const val PREVIEW_TTL_MS = 60_000L

/** A prepared frame is never a source of actions until the runtime commits its transaction. */
internal class PreparedTurn(
    private val input: PageInteraction,
    val target: Timetable,
    val page: ComputeResult.Page,
    val snapshot: ServiceSnapshot,
) {
    private val created = System.nanoTime()

    fun current() = snapshot.generation == ExtensionShelf.revisions.value &&
        (System.nanoTime() - created) in 0L until PREVIEW_TTL_MS * 1_000_000L

    fun matches(entry: Entry, gesture: PageInteraction) =
        input.previous === gesture.previous && input.event == gesture.event &&
            entry == snapshot.inventory.byId[entry.spec.id] && page.ownerDigest == entry.digest && current()
}

/** A foreground page owns at most two detached transactions. All window changes run on Main. */
internal class PagerWindow(private val turning: Timetable? = null) {
    private val staged = mutableStateMapOf<Int, PreparedTurn>()
    private var worker: Job? = null

    operator fun get(index: Int): Timetable? =
        turning?.takeIf { it.pager.index == index } ?: staged[index]?.takeIf { it.current() }?.target

    suspend fun populate(runtime: ServiceRuntime, entry: Entry, page: ComputeResult.Page) {
        val pager = page.content.timetable()?.pager ?: return
        if (pager.count == 1) return
        coroutineScope {
            val owner = coroutineContext.job
            worker?.cancel()
            worker = owner
            try {
                // Leave entry transitions and immediate interactions ahead of speculative work.
                delay(120L)
                for (direction in listOf("next", "previous")) {
                    val event = PageEvent(pager.id, direction)
                    if (!page.content.accepts(event)) continue
                    val turn = withTimeoutOrNull(5_000L) {
                        runtime.prepareTurn(entry, PageInteraction(page, event))
                    } ?: continue
                    ensureActive()
                    if (!turn.current()) break
                    staged[turn.target.pager.index] = turn
                }
                if (staged.isNotEmpty()) delay(PREVIEW_TTL_MS)
            } finally {
                if (worker === owner) {
                    worker = null
                    staged.clear()
                }
            }
        }
    }

    /** A foreground action preempts any isolated worker and drops the unused neighbour. */
    fun take(entry: Entry, interaction: PageInteraction?): PreparedTurn? {
        val turn = interaction?.let { staged.values.firstOrNull { it.matches(entry, interaction) } }
        stop()
        return turn
    }

    fun stop() {
        worker?.cancel()
        worker = null
        staged.clear()
    }
}
