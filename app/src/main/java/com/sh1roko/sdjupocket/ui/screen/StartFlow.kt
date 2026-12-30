package com.sh1roko.sdjupocket.ui.screen

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.workspace.StarterLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class StartRoute { Welcome, Custom, Login, CustomLogin, RestoreLogin, Local, LocalLogin, LocalRestore }

/** Only the window completing the login can use its startup choice, once, for that generation. */
internal data class EntryChoice(
    val generation: Long,
    val layout: StarterLayout? = null,
    val destination: Destination? = null,
)

internal fun StartRoute.afterLogin(
    generation: Long, freshLogin: Boolean, selection: StarterLayout, requested: Destination?,
): EntryChoice = when (this) {
    StartRoute.CustomLogin -> EntryChoice(generation, layout = selection.takeIf { freshLogin })
    StartRoute.RestoreLogin, StartRoute.LocalRestore -> EntryChoice(generation, destination = Destination.Backup)
    StartRoute.LocalLogin -> EntryChoice(generation, destination = requested?.takeIf {
        it == Destination.ExamsAndGrades || it == Destination.Electricity || it == Destination.Card
    })
    else -> EntryChoice(generation)
}

// Activity-scoped, deliberately not saved to disk. Generation numbers are process-local.
internal class StartWindow : ViewModel() {
    @Volatile var pending: EntryChoice? = null
}

private const val RESUME_LOCAL = "resume"

/** Signed-out UI owns no authenticated ViewModelStore. Only the device mode survives sign-out. */
@Composable
internal fun StartFlow(
    modifier: Modifier,
    recovery: Boolean,
    cancelEntry: () -> Unit,
    window: StartWindow,
    complete: (Long) -> Unit,
) {
    if (recovery) {
        // Safe start bypasses both the local plugin catalog and all startup customizations.
        val activity = LocalActivity.current
        LoginScreen({ generation, _ -> complete(generation) }, publish = {}, onBack = {
            activity?.finish()
        }, modifier = modifier, restoring = false)
        return
    }
    val context = LocalContext.current.applicationContext
    val loaded by produceState<SharedPreferences?>(null, context) {
        value = withContext(Dispatchers.IO) {
            context.getSharedPreferences("local_mode", Context.MODE_PRIVATE).apply { contains(RESUME_LOCAL) }
        }
    }
    val preferences = loaded ?: return
    var route by rememberSaveable {
        mutableStateOf(if (preferences.getBoolean(RESUME_LOCAL, false)) StartRoute.Local else StartRoute.Welcome)
    }
    var requested by rememberSaveable { mutableStateOf<Destination?>(null) }
    var cards by rememberSaveable { mutableStateOf(OverviewItem.entries.map { it.id }.toTypedArray()) }
    var tabs by rememberSaveable { mutableStateOf(firstUseTabs.toTypedArray()) }
    val selected = remember(cards) { OverviewItem.entries.filterTo(mutableSetOf()) { it.id in cards } }
    val selectedTabs = remember(tabs) { tabs.toSet() }
    fun open(next: StartRoute) {
        if (next == StartRoute.Local || next == StartRoute.Welcome) {
            cancelEntry()
            requested = null
            preferences.edit { putBoolean(RESUME_LOCAL, next == StartRoute.Local) }
        }
        route = next
    }
    val next = route.afterLogin(0, true, StarterLayout(selected, selectedTabs), requested)
    if (route == StartRoute.Local) {
        LocalHomeScreen(
            modifier, preferences,
            welcome = { open(StartRoute.Welcome) },
            login = { target ->
                cancelEntry()
                requested = target
                open(if (target == Destination.Backup) StartRoute.LocalRestore else StartRoute.LocalLogin)
            },
        )
    } else FirstUseScreen(
        modifier, route, ::open,
        selected, { items -> cards = items.map { it.id }.toTypedArray() },
        selectedTabs, { tabs = it.toTypedArray() },
        publish = { generation ->
            window.pending = next.copy(generation = generation)
            preferences.edit { remove(RESUME_LOCAL) }
        },
    ) { generation, fresh ->
        if (route == StartRoute.RestoreLogin) cancelEntry()
        if (!fresh) {
            preferences.edit { remove(RESUME_LOCAL) }
            window.pending = next.copy(generation = generation, layout = null)
        }
        complete(generation)
    }
}
