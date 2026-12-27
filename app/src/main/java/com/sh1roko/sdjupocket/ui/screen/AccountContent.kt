package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.sh1roko.sdjupocket.data.session.AccountLifetime

/** Each window admits one signed-in generation. A different window can invalidate it at any time. */
@Composable
internal fun AccountContent(
    accounts: AccountLifetime,
    isLoggedIn: () -> Boolean,
    login: @Composable (onLoggedIn: (Long) -> Unit) -> Unit,
    exiting: Boolean = false,
    content: @Composable (Long) -> Unit,
) {
    val observed by accounts.generations.collectAsState()
    var admitted by remember(accounts) { mutableStateOf(accounts.generation.takeIf { isLoggedIn() }) }
    if (exiting) return // Keep the admission state while removing every signed-in child.
    val active = admitted
    if (active == null || active != observed || active != accounts.generation) {
        // Login may clear a stale identity before publishing a new one. Keep the same form
        // until its own completion has been consumed, even across those two rotations.
        login { completed ->
            if (completed == accounts.generation && isLoggedIn()) admitted = completed
        }
    } else {
        key(active) { content(active) }
    }
}
