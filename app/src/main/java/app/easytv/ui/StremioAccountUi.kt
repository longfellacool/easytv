/*
 * Easy TV — "Sign in to Stremio" for the Movies & TV Shows add-ons.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.easytv.TvViewModel
import kotlinx.coroutines.android.awaitFrame

/**
 * Sign in with a Stremio account and every add-on on it shows up in Movies & TV Shows.
 * On the TV the easy way is "Sign in with my phone": type the email and password on the phone.
 */
@Composable
fun StremioAccountCard(vm: TvViewModel, firstFocus: FocusRequester? = null) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf(false) }
    val signedIn = vm.stremioEmail

    Text("Stremio account", style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(6.dp))
    if (signedIn != null) {
        Text("✓  Signed in as $signedIn", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(
            "Your Stremio add-ons are in Movies & TV Shows. Added more in Stremio? Press Get new add-ons.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Button(
                onClick = vm::stremioSync,
                enabled = !vm.stremioBusy,
                modifier = firstFocus?.let { Modifier.focusRequester(it) } ?: Modifier,
            ) { Text("Get new add-ons") }
            OutlinedButton(onClick = vm::stremioSignOut, enabled = !vm.stremioBusy) { Text("Sign out") }
        }
    } else {
        Text(
            "Use the same add-ons as your Stremio (or Nuvio) setup: sign in with your Stremio account and they're all added here.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        if (!app.easytv.BuildConfig.IS_MOBILE) {
            Button(
                onClick = { phone = true },
                modifier = firstFocus?.let { Modifier.focusRequester(it) } ?: Modifier,
            ) { Text("Sign in with my phone (QR)") }
            Spacer(Modifier.height(10.dp))
            Text("Or type it here:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
        }
        RemoteTextField(
            value = email,
            onValueChange = { email = it.trim() },
            label = { Text("Stremio email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()
                .then(if (app.easytv.BuildConfig.IS_MOBILE && firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier),
        )
        Spacer(Modifier.height(8.dp))
        RemoteTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = { PasswordIcons(shown, onToggle = { shown = !shown }, onPaste = { password = it }) },
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { vm.stremioSignIn(email, password); password = "" },
            enabled = email.isNotBlank() && password.isNotEmpty() && !vm.stremioBusy,
        ) { Text("Sign in") }
        Spacer(Modifier.height(6.dp))
        Text(
            "Easy TV keeps only Stremio's sign-in key on this device, not your password. No account? Make one free at stremio.com.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (vm.stremioBusy || vm.stremioMessage != null) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (vm.stremioBusy) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Talking to Stremio…")
            } else {
                vm.stremioMessage?.let { (text, problem) ->
                    Text(
                        (if (problem) "" else "✓  ") + text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
    if (phone) AddonPhoneDialog(vm, onClose = { phone = false }, title = "Sign in to Stremio from your phone")
}

/** From the Movies and TV Shows tabs: the Stremio account, in a pop-up. */
@Composable
fun StremioDialog(vm: TvViewModel, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { awaitFrame(); runCatching { focus.requestFocus() } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler { onClose() }
        Column(
            Modifier
                .padding(24.dp)
                .widthIn(max = 640.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(28.dp))
                .verticalScroll(rememberScrollState())
                .padding(28.dp),
        ) {
            StremioAccountCard(vm, firstFocus = focus)
            Spacer(Modifier.height(18.dp))
            OutlinedButton(onClick = onClose) { Text("Close") }
        }
    }
}
