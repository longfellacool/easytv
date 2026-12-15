/*
 * Easy TV — PIN keypad, sleep timer and their Settings sections.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.easytv.TvViewModel
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay

/** Everything here can pop up over any screen: PIN box, sleep timer menu, "turning off soon". */
@Composable
fun ComfortOverlays(vm: TvViewModel) {
    vm.pinPrompt?.let { PinDialog(vm, it) }
    if (vm.sleepMenuOpen) SleepDialog(vm)
    if (vm.sleepWarning) SleepWarning(vm)
}

/** A big number pad: easy with the remote's arrows and OK, or a finger. */
@Composable
private fun PinDialog(vm: TvViewModel, prompt: TvViewModel.PinPrompt) {
    var digits by remember(prompt) { mutableStateOf("") }
    var first by remember(prompt) { mutableStateOf<String?>(null) } // creating: typed once, now confirm
    var message by remember(prompt) { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(prompt) { awaitFrame(); runCatching { focus.requestFocus() } }

    fun complete(pin: String) {
        if (prompt.creating) {
            val earlier = first
            when {
                earlier == null -> { first = pin; digits = ""; message = "Type it once more to confirm." }
                earlier == pin -> vm.submitPin(pin)
                else -> { first = null; digits = ""; message = "Those didn't match. Choose your PIN again." }
            }
        } else if (!vm.submitPin(pin)) {
            digits = ""
            message = "Wrong PIN. Try again."
        }
    }

    fun press(d: String) {
        if (digits.length >= 4) return
        digits += d
        if (digits.length == 4) complete(digits)
    }

    Dialog(onDismissRequest = vm::cancelPin, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler { vm.cancelPin() }
        Column(
            Modifier
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(28.dp))
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(prompt.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(4) { i ->
                    Box(
                        Modifier
                            .size(20.dp)
                            .background(if (i < digits.length) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
                            .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                message ?: if (prompt.creating) "You'll need it to open locked groups." else " ",
                color = if (message?.startsWith("Wrong") == true || message?.startsWith("Those") == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "✕"))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEachIndexed { r, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEachIndexed { c, key ->
                            BigButton(
                                key,
                                fontSize = 26,
                                onClick = {
                                    when (key) {
                                        "⌫" -> digits = digits.dropLast(1)
                                        "✕" -> vm.cancelPin()
                                        else -> press(key)
                                    }
                                },
                                modifier = Modifier.size(width = 84.dp, height = 64.dp)
                                    .then(if (r == 0 && c == 0) Modifier.focusRequester(focus) else Modifier),
                            )
                        }
                    }
                }
            }
        }
    }
}

private val SLEEP_CHOICES = listOf(0 to "Off", 30 to "30 min", 60 to "1 hour", 90 to "1½ hours", 120 to "2 hours")

@Composable
private fun SleepDialog(vm: TvViewModel) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { awaitFrame(); runCatching { focus.requestFocus() } }
    Dialog(onDismissRequest = vm::closeSleepMenu) {
        BackHandler { vm.closeSleepMenu() }
        Column(
            Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(28.dp)).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("🌙  Sleep timer", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp))
            Text(sleepStatus(vm), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SLEEP_CHOICES.forEachIndexed { i, (minutes, label) ->
                    BigButton(
                        if (minutes == 0) "Turn the timer off" else "Turn off in $label",
                        onClick = { vm.setSleepTimer(minutes) },
                        modifier = Modifier.width(300.dp).then(if (i == 1) Modifier.focusRequester(focus) else Modifier),
                    )
                }
            }
        }
    }
}

private fun sleepStatus(vm: TvViewModel): String {
    if (vm.sleepAt == 0L) return "Easy TV will close by itself after the time you pick."
    val left = ((vm.sleepAt - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1)
    return "On — Easy TV closes in about $left minute${if (left == 1L) "" else "s"}."
}

/** One minute before the sleep timer ends. */
@Composable
private fun SleepWarning(vm: TvViewModel) {
    val focus = remember { FocusRequester() }
    var seconds by remember { mutableStateOf(60) }
    LaunchedEffect(Unit) {
        awaitFrame(); runCatching { focus.requestFocus() }
        while (seconds > 0) { delay(1_000); seconds-- }
    }
    Dialog(onDismissRequest = {}) {
        Column(
            Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(28.dp)).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("🌙", fontSize = 48.sp)
            Text("Turning off in $seconds seconds", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton("Keep watching (30 more minutes)", onClick = { vm.setSleepTimer(30) }, modifier = Modifier.width(360.dp).focusRequester(focus))
                BigButton("Cancel the sleep timer", onClick = { vm.setSleepTimer(0) }, modifier = Modifier.width(360.dp))
            }
        }
    }
}

/** Settings: the sleep timer and the PIN lock. */
@Composable
fun ComfortSettingsSection(vm: TvViewModel) {
    Text("Sleep timer", style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(6.dp))
    Text(sleepStatus(vm), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScrollCompat()) {
        SLEEP_CHOICES.forEach { (minutes, label) ->
            FilterChip(
                selected = if (minutes == 0) vm.sleepAt == 0L else false,
                onClick = { vm.setSleepTimer(minutes) },
                label = { Text(label, fontSize = 16.sp) },
            )
        }
    }

    Spacer(Modifier.height(32.dp))
    Text("PIN lock", style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(6.dp))
    if (!vm.hasPin) {
        Text(
            "Set a 4-digit PIN to lock adult groups, groups you choose (hold a group in the guide) and Settings.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Button(onClick = { vm.createPin() }) { Text("Set up a PIN") }
        return
    }
    Text(
        "To lock a group, hold it in the guide and choose Lock with PIN. Once you enter the PIN, things stay open for 30 minutes.",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(10.dp))
    ToggleRow("Lock adult groups (names with XXX, Adult or 18+)", vm.lockAdultOn) { on -> vm.setLockAdult(on) }
    ToggleRow("Lock Settings", vm.lockSettingsOn) { on -> vm.setLockSettings(on) }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = vm::lockNow) { Text("🔒  Lock now") }
        OutlinedButton(onClick = { vm.requirePin { vm.createPin() } }) { Text("Change PIN") }
        OutlinedButton(onClick = { vm.requirePin { vm.turnOffPin() } }) { Text("Turn off PIN") }
    }
}

@Composable
private fun ToggleRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Switch(checked = on, onCheckedChange = onChange)
        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Modifier.horizontalScrollCompat(): Modifier =
    this.then(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()))
