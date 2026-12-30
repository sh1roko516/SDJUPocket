package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// A session may regain a cookie without rotating. Each explicit retry must be distinct.
private class AdmissionRequest(val generation: Long)
private class Admission<T : Any>(val generation: Long, val owner: T?)

/** Each window admits one signed-in generation. A different window can invalidate it at any time. */
@Composable
internal fun <T : Any> AccountContent(
    accounts: AccountLifetime,
    admittedOwner: suspend (Long) -> T?,
    windowKey: (T) -> String,
    login: @Composable (onLoggedIn: (Long) -> Unit) -> Unit,
    exiting: Boolean = false,
    content: @Composable (Long, T) -> Unit,
) {
    val observed by accounts.generations.collectAsState()
    var requested by remember(accounts) { mutableStateOf(AdmissionRequest(accounts.generation)) }
    var admitted by remember(accounts) { mutableStateOf<Admission<T>?>(null) }
    // A restore can hold the account lock across a database transaction. Never block the UI.
    LaunchedEffect(accounts, requested) {
        val expected = requested.generation
        admitted = Admission(expected, withContext(Dispatchers.IO) { admittedOwner(expected) })
    }
    if (exiting) return
    val active = admitted ?: return
    if (active.owner == null || active.generation != observed || active.generation != accounts.generation) {
        // Login may rotate twice. Only consume the result of this window's own form.
        login { completed ->
            if (completed == accounts.generation) {
                admitted = null
                requested = AdmissionRequest(completed)
            }
        }
    } else {
        key(windowKey(active.owner)) { content(active.generation, active.owner) }
    }
}
