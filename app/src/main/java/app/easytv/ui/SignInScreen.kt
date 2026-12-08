/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easytv.data.Login

/**
 * The only setup screen. Filled in once (often by a family member) and then never seen again:
 * the app remembers the login and opens straight to the TV guide from then on.
 */
@Composable
fun SignInScreen(
    busy: Boolean,
    error: String?,
    onSignIn: (Login) -> Unit,
) {
    var usePlaylist by rememberSaveable { mutableStateOf(false) }
    var server by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var playlistUrl by rememberSaveable { mutableStateOf("") }
    // Shown by default: typing a password you can't see is the most common reason sign-in fails.
    var showPassword by rememberSaveable { mutableStateOf(true) }
    var missing by remember { mutableStateOf<String?>(null) }
    val firstBox = remember { FocusRequester() }

    LaunchedEffect(Unit) { runCatching { firstBox.requestFocus() } }

    fun submit() {
        missing = null
        if (usePlaylist) {
            if (playlistUrl.isBlank()) { missing = "Please type in the playlist link."; return }
            onSignIn(Login.Playlist(playlistUrl.trim()))
        } else {
            missing = when {
                server.isBlank() -> "Please type in the server address."
                username.isBlank() -> "Please type in your username."
                password.isBlank() -> "Please type in your password."
                else -> null
            }
            if (missing == null) onSignIn(Login.Account(server.trim(), username.trim(), password.trim()))
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(EasyColors.Background)
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = 900.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 40.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Text("Welcome to Easy TV", color = EasyColors.Text, fontSize = 44.sp, fontWeight = FontWeight.Bold)
            Text(
                "Type in the details from your TV provider. You only have to do this once.",
                color = EasyColors.SoftText,
                fontSize = 26.sp,
                lineHeight = 34.sp,
            )

            // Two plain choices instead of tabs.
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                BigButton(
                    text = "Username & Password",
                    selected = !usePlaylist,
                    onClick = { usePlaylist = false; missing = null },
                    fontSize = 24,
                    modifier = Modifier.weight(1f),
                )
                BigButton(
                    text = "Playlist Link",
                    selected = usePlaylist,
                    onClick = { usePlaylist = true; missing = null },
                    fontSize = 24,
                    modifier = Modifier.weight(1f),
                )
            }

            val plain = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Next,
            )
            if (usePlaylist) {
                EasyTextField(
                    label = "Playlist link",
                    hint = "http://...",
                    value = playlistUrl,
                    onValueChange = { playlistUrl = it },
                    keyboardOptions = plain.copy(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    modifier = Modifier.focusRequester(firstBox),
                )
            } else {
                EasyTextField(
                    label = "Server address",
                    hint = "http://example.com:8080",
                    value = server,
                    onValueChange = { server = it },
                    keyboardOptions = plain.copy(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.focusRequester(firstBox),
                )
                EasyTextField(
                    label = "Username",
                    value = username,
                    onValueChange = { username = it },
                    keyboardOptions = plain,
                )
                EasyTextField(
                    label = "Password",
                    value = password,
                    onValueChange = { password = it },
                    keyboardOptions = plain.copy(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                )
                BigButton(
                    text = if (showPassword) "Hide password" else "Show password",
                    onClick = { showPassword = !showPassword },
                    fontSize = 22,
                )
            }

            val problem = missing ?: error
            if (problem != null && !busy) {
                Text(
                    problem,
                    color = EasyColors.Problem,
                    fontSize = 26.sp,
                    lineHeight = 34.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(EasyColors.ProblemPanel, RoundedCornerShape(14.dp))
                        .padding(20.dp),
                )
            }

            if (busy) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                ) {
                    CircularProgressIndicator(color = EasyColors.Focus, strokeWidth = 6.dp, modifier = Modifier.size(48.dp))
                    Text("Signing in, please wait…", color = EasyColors.Text, fontSize = 28.sp)
                }
            } else {
                BigButton(
                    text = "Sign In",
                    onClick = ::submit,
                    fontSize = 34,
                    modifier = Modifier.fillMaxWidth().height(96.dp),
                )
            }
            Text(
                "Not sure what to type? These details are in the email or message from your TV provider.",
                color = EasyColors.SoftText,
                fontSize = 22.sp,
                lineHeight = 30.sp,
                textAlign = TextAlign.Start,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
