/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.android.awaitFrame

/**
 * Back pressed once shows "Press Back again to exit"; pressed again within 2 seconds asks
 * "Do you want to exit Easy TV?". "No" is selected first so a stray press doesn't close it.
 */
@Composable
fun ExitOnDoubleBack(enabled: Boolean, onExit: () -> Unit) {
    val context = LocalContext.current
    var lastBack by remember { mutableLongStateOf(0L) }
    var asking by remember { mutableStateOf(false) }

    BackHandler(enabled = enabled && !asking) {
        val now = System.currentTimeMillis()
        if (now - lastBack <= 2_000) {
            lastBack = 0L
            asking = true
        } else {
            lastBack = now
            Toast.makeText(context, "Press Back again to exit", Toast.LENGTH_SHORT).show()
        }
    }

    if (asking) {
        val noFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { awaitFrame(); runCatching { noFocus.requestFocus() } }
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Exit Easy TV?") },
            text = { Text("Do you want to close the app?") },
            confirmButton = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigButton(
                        "No, stay",
                        onClick = { asking = false },
                        modifier = Modifier.fillMaxWidth().focusRequester(noFocus),
                    )
                    BigButton("Yes, exit", onClick = { asking = false; onExit() }, modifier = Modifier.fillMaxWidth())
                }
            },
        )
    }
}
