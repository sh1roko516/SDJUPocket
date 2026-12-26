package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Scope the prompt to its trigger. Never restore an unfinished destructive action after recreation. */
@Composable
internal fun confirmAction(
    title: String,
    message: String,
    action: String,
    onConfirm: () -> Unit,
): () -> Unit {
    var visible by remember { mutableStateOf(false) }
    if (visible) {
        ActionDialog(title, message, action, onDismiss = { visible = false }) {
            visible = false
            onConfirm()
        }
    }
    return { visible = true }
}

@Composable
internal fun ActionDialog(
    title: String,
    message: String,
    action: String,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
    onConfirm: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        // Dialogs have their own window and cannot sample the page's wallpaper.
        Card(modifier = Modifier.fillMaxWidth().resultEntrance(), insideMargin = PaddingValues(20.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(title, style = MiuixTheme.textStyles.title3)
                Spacer(Modifier.height(12.dp))
                Text(message, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                TopBarAction("取消", onClick = onDismiss)
                TopBarAction(action, enabled, onClick = onConfirm)
            }
        }
    }
}
