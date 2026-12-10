/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easytv.TvViewModel
import app.easytv.link.LinkReceiver
import app.easytv.link.LinkSender
import app.easytv.link.QrScanner
import app.easytv.pairing.QrCodes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The new device's screen: a QR code and an access number to give to the device that's
 * already set up. Everything arrives over the home Wi-Fi, then the TV guide opens.
 */
@Composable
fun LinkReceiveScreen(vm: TvViewModel) {
    val context = LocalContext.current
    val receiver = remember { LinkReceiver(context.applicationContext, onBundle = vm::receiveLink) }
    val state by receiver.state.collectAsState()
    DisposableEffect(Unit) {
        receiver.start()
        onDispose { receiver.stop() }
    }
    BackHandler { vm.closeLinkReceive() }
    val compact = isCompactScreen()
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(state is LinkReceiver.State.Waiting) { delay(150); runCatching { backFocus.requestFocus() } }

    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(if (compact) 18.dp else 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (val s = state) {
            is LinkReceiver.State.Waiting -> {
                val qr = remember(s.session.qr) { QrCodes.render(s.session.qr, 600) }
                val qrBox: @Composable () -> Unit = {
                    if (qr != null) {
                        Image(
                            bitmap = qr.asImageBitmap(),
                            contentDescription = "QR code to link this device",
                            modifier = Modifier.size(if (compact) 220.dp else 300.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(12.dp),
                        )
                    }
                }
                val details: @Composable () -> Unit = {
                    Column(Modifier.widthIn(max = 560.dp)) {
                        Text("Link this device", style = MaterialTheme.typography.displaySmall)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Copy everything — providers and logins, favourites, hidden groups and add-ons — from a device where Easy TV is already set up.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(18.dp))
                        Text("On that device, open Settings → Link another device, then:", style = MaterialTheme.typography.titleMedium)
                        Text("•  Phone or tablet: tap Scan QR code and point it at this screen.", style = MaterialTheme.typography.bodyLarge)
                        Text("•  TV: type this access number:", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            s.session.code.toCharArray().joinToString("  "),
                            fontSize = 52.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "Both devices need to be on the same Wi-Fi. If the other device can't find this one, it can use this address: ${s.session.address}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Waiting for the other device…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(18.dp))
                        OutlinedButton(onClick = vm::closeLinkReceive, modifier = Modifier.focusRequester(backFocus)) { Text("Back") }
                    }
                }
                if (compact) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) { qrBox(); details() }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(48.dp)) { qrBox(); details() }
                }
            }
            is LinkReceiver.State.Done -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("✓", fontSize = 80.sp, color = MaterialTheme.colorScheme.primary)
                Text("All set!", style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.height(10.dp))
                Text(s.summary, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(10.dp))
                Text("Opening your TV guide…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is LinkReceiver.State.Failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Linking stopped", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(10.dp))
                Text(s.reason, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { receiver.start() }, modifier = Modifier.focusRequester(backFocus)) { Text("Try again") }
                    OutlinedButton(onClick = vm::closeLinkReceive) { Text("Back") }
                }
            }
            LinkReceiver.State.Idle -> CircularProgressIndicator()
        }
    }
}

/** Settings section on the device that's set up: send everything to a new device. */
@Composable
fun LinkSendSection(vm: TvViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sender = remember { LinkSender(context.applicationContext, TvViewModel.http) }
    var code by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var success by remember { mutableStateOf(false) }

    fun finish(r: LinkSender.Result) {
        busy = false
        when (r) {
            is LinkSender.Result.Sent -> { success = true; status = "Sent to ${r.to}. It's opening its TV guide now." }
            is LinkSender.Result.Problem -> { success = false; status = r.message }
        }
    }

    Text("Link another device", style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(6.dp))
    Text(
        "Copy all your providers and logins, favourites, hidden groups and add-ons to another phone, tablet or TV. " +
            "On the new device choose \"Link from another device\" (on its sign-in screen, or in its Settings) to show a QR code and access number.",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    if (QrScanner.AVAILABLE) {
        Button(
            onClick = {
                status = null
                QrScanner.scan(context) { text ->
                    if (text == null) return@scan
                    busy = true
                    status = "Sending…"
                    scope.launch { finish(sender.sendToQr(text, vm.linkBundle())) }
                }
            },
            enabled = !busy,
        ) { Text("Scan QR code") }
        Spacer(Modifier.height(10.dp))
        Text("Or type the access number:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        RemoteTextField(
            value = code,
            onValueChange = { code = it.filter(Char::isDigit).take(6) },
            label = { Text("Access number") },
            placeholder = { Text("6 digits") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier.width(220.dp),
        )
        Button(
            onClick = {
                busy = true
                status = null
                scope.launch { finish(sender.sendToCode(code, vm.linkBundle(), address.ifBlank { null }) { status = it }) }
            },
            enabled = code.length == 6 && !busy,
        ) { Text("Send") }
    }
    Spacer(Modifier.height(8.dp))
    RemoteTextField(
        value = address,
        onValueChange = { address = it.trim() },
        label = { Text("Address (only if it isn't found)") },
        placeholder = { Text("e.g. 192.168.1.20:41234") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
    )
    if (busy || status != null) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }
            status?.let {
                Text(
                    (if (success) "✓  " else "") + it,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        OutlinedButton(onClick = vm::openLinkReceive) { Text("Get everything from another device instead") }
    }
}
