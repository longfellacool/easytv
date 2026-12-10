/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easytv.AppMode
import app.easytv.TvViewModel
import app.easytv.data.Login
import app.easytv.pairing.PairingServer
import app.easytv.pairing.QrCodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * First-run setup, as in OpenTV. On a TV it opens on "Set up from your phone" (a QR code and a
 * six-digit code); "Type it on the TV instead" leads to the form. On a phone it goes straight
 * to the form.
 */
@Composable
fun SignInScreen(vm: TvViewModel) {
    val isTv = vm.appMode == AppMode.TV
    var usePhone by rememberSaveable { mutableStateOf(isTv && !app.easytv.BuildConfig.IS_MOBILE) }
    // Changing the mode moves the screen with it, like OpenTV.
    var modeAtEntry by remember { mutableStateOf(vm.appMode) }
    LaunchedEffect(vm.appMode) {
        if (vm.appMode != modeAtEntry) {
            modeAtEntry = vm.appMode
            usePhone = vm.appMode == AppMode.TV
        }
    }

    if (usePhone && !vm.signingIn && vm.signInError == null) {
        PhonePairingScreen(
            vm = vm,
            onReceived = { login -> vm.signIn(login) },
            onCancel = { usePhone = false },
        )
        return
    }
    if (usePhone && vm.signingIn) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text("Got it — connecting to your provider…")
            }
        }
        return
    }
    AddProviderForm(vm, onUsePhone = { usePhone = true })
}

// ---- "Add your provider" (OpenTV's AddSourceScreen) ---------------------------------------------

@Composable
private fun AddProviderForm(vm: TvViewModel, onUsePhone: () -> Unit) {
    var playlist by rememberSaveable { mutableStateOf(false) }
    var url by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var password by rememberSaveable { mutableStateOf("") }

    fun draft(): Login = if (playlist) Login.Playlist(url.trim()) else Login.Account(url.trim(), username.trim(), password.trim())
    val canSubmit = url.isNotBlank() && (playlist || (username.isNotBlank() && password.isNotBlank()))
    val busy = vm.testing || vm.signingIn

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 640.dp)) {
            Text("Add your provider", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(8.dp))
            Text(
                "Easy TV is a player. It doesn't supply channels — you connect the service you already pay for.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(24.dp))
            if (!app.easytv.BuildConfig.IS_MOBILE) {
                ModeSelector(mode = vm.appMode, onSelect = vm::chooseMode)
                Spacer(Modifier.height(20.dp))
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                FilterChip(selected = !playlist, onClick = { playlist = false }, label = { Text("Xtream Codes login") })
                FilterChip(selected = playlist, onClick = { playlist = true }, label = { Text("M3U playlist URL") })
            }

            Spacer(Modifier.height(20.dp))
            RemoteTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(if (playlist) "Playlist URL" else "Server address") },
                supportingText = {
                    Text(
                        if (playlist) "The http link to your .m3u or .m3u8 file."
                        else "For example http://example.com:8080 — paste the whole line from your provider if it's easier, extra bits get trimmed.",
                    )
                },
                trailingIcon = { PasteButton { url += it } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )

            if (!playlist) {
                Spacer(Modifier.height(12.dp))
                RemoteTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    trailingIcon = { PasteButton { username += it } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                RemoteTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    trailingIcon = { PasswordIcons(showPassword, onToggle = { showPassword = !showPassword }, onPaste = { password += it }) },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(20.dp))
            vm.testResult?.let { message ->
                Card(Modifier.fillMaxWidth()) {
                    Text(message, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(12.dp))
            }
            (vm.testError ?: vm.signInError)?.let { message ->
                Card(Modifier.fillMaxWidth()) {
                    Text(
                        message,
                        Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { vm.testLogin(draft()) }, enabled = canSubmit && !busy) {
                    if (vm.testing) {
                        CircularProgressIndicator(Modifier.height(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Test connection")
                    }
                }
                Button(onClick = { vm.signIn(draft()) }, enabled = canSubmit && !busy) {
                    Text(if (vm.signingIn) "Working…" else "Save and load")
                }
            }

            if (vm.appMode == AppMode.TV && !app.easytv.BuildConfig.IS_MOBILE) {
                Spacer(Modifier.height(20.dp))
                OutlinedButton(onClick = onUsePhone) { Text("Use my phone instead") }
            }

            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = vm::openLinkReceive) { Text("Link from another device (copy everything)") }

            Spacer(Modifier.height(28.dp))
            Text(
                "Your provider details are stored on this device only. Easy TV has no account system and no server of its own — nothing you type here is sent anywhere except to your provider.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** OpenTV's mode question: a television, or a phone/tablet. */
@Composable
private fun ModeSelector(mode: AppMode, onSelect: (AppMode) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text("How will you use Easy TV?", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilterChip(selected = mode == AppMode.TV, onClick = { onSelect(AppMode.TV) }, label = { Text("TV (remote)") })
            FilterChip(selected = mode == AppMode.PHONE, onClick = { onSelect(AppMode.PHONE) }, label = { Text("Phone or tablet (touch)") })
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "This decides how the app is laid out. Pick TV for a TV box or stick.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The password box's buttons: on the phone and tablet app an eye to show or hide what's typed,
 * then paste. The TV app keeps just paste.
 */
@Composable
internal fun PasswordIcons(shown: Boolean, onToggle: () -> Unit, onPaste: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (app.easytv.BuildConfig.IS_MOBILE) {
            IconButton(onClick = onToggle) {
                Icon(
                    if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (shown) "Hide password" else "Show password",
                )
            }
        }
        PasteButton(onPaste)
    }
}

/** A trailing "paste" button for a field: a long server address is miserable to type on a remote. */
@Composable
internal fun PasteButton(onPaste: (String) -> Unit) {
    val context = LocalContext.current
    IconButton(
        onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val pasted = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
            if (pasted != null) onPaste(pasted.trim())
            else Toast.makeText(context, "The clipboard is empty", Toast.LENGTH_SHORT).show()
        },
    ) {
        Icon(Icons.Filled.ContentPaste, contentDescription = "Paste")
    }
}

// ---- "Set up from your phone" (OpenTV's PhonePairingScreen) -------------------------------------

@Composable
private fun PhonePairingScreen(vm: TvViewModel, onReceived: (Login) -> Unit, onCancel: () -> Unit) {
    val scope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    val server = remember { PairingServer(scope) }
    val state by server.state.collectAsState()

    DisposableEffect(Unit) {
        server.start()
        onDispose {
            // Never leave a socket listening on someone's home network after leaving this screen.
            server.stop()
            scope.cancel()
        }
    }

    LaunchedEffect(state) {
        (state as? PairingServer.State.Received)?.let { onReceived(it.login) }
    }

    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        when (val current = state) {
            is PairingServer.State.Listening -> Listening(vm, current.session, onCancel)

            is PairingServer.State.Failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Pairing stopped", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(10.dp))
                Text(current.reason, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { server.start() }) { Text("Try again") }
                    OutlinedButton(onClick = onCancel) { Text("Type it here instead") }
                }
            }

            is PairingServer.State.Received -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text("Got it — connecting to your provider…")
            }

            PairingServer.State.Idle -> CircularProgressIndicator()
        }
    }
}

@Composable
private fun Listening(vm: TvViewModel, session: PairingServer.Session, onCancel: () -> Unit) {
    val qr = remember(session.url) { QrCodes.render(session.url, 600) }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(48.dp)) {
        if (qr != null) {
            Image(
                bitmap = qr.asImageBitmap(),
                contentDescription = "QR code linking to the setup page on this device",
                modifier = Modifier
                    .size(300.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .padding(12.dp),
            )
        }

        Column(Modifier.widthIn(max = 520.dp)) {
            ModeSelector(mode = vm.appMode, onSelect = vm::chooseMode)

            Spacer(Modifier.height(20.dp))
            Text("Set up from your phone", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(12.dp))
            Text(
                "Point your phone's camera at the code. It opens a page served by this television — nothing you type leaves your home network.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(28.dp))
            Text(
                "Then enter this code on your phone",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = session.confirmCode.toCharArray().joinToString("  "),
                fontSize = 52.sp,
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.primary,
            )

            Spacer(Modifier.height(24.dp))
            Text(
                "Camera won't scan it? Open this in any browser on your phone:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(session.shortUrl, style = MaterialTheme.typography.titleLarge)

            Spacer(Modifier.height(32.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onCancel) { Text("Type it on the TV instead") }
                OutlinedButton(onClick = vm::openLinkReceive) { Text("Link from another device") }
            }
        }
    }
}
