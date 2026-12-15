/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easytv.ui.BigButton
import app.easytv.ui.EasyColors
import app.easytv.ui.EasyTheme
import app.easytv.ui.GuideScreen
import app.easytv.ui.PlayerScreen
import app.easytv.ui.SettingsScreen
import app.easytv.ui.SportsHubScreen
import app.easytv.ui.MoviesScreen
import app.easytv.ui.MoviePlayerScreen
import app.easytv.ui.SignInScreen
import app.easytv.ui.ExitOnDoubleBack
import app.easytv.ui.UpdateDialog

/**
 * The whole app: sign in → TV guide → watch. Nothing else.
 *
 * Compared with OpenTV, everything else was removed on purpose: films and series, recordings,
 * downloads, settings, profiles, search, phone pairing, updates and diagnostics.
 */
class MainActivity : ComponentActivity() {

    private val vm: TvViewModel by viewModels()

    override fun onResume() {
        super.onResume()
        // Coming back after a while: reload channels and guide if the 3-hour refresh is due.
        vm.refreshIfStale()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            EasyTheme {
                Box(Modifier.fillMaxSize().background(EasyColors.Background)) {
                    when (val screen = vm.screen) {
                        Screen.Starting -> Message(vm.connectingNote ?: "Getting your channels ready…", busy = true)
                        Screen.SignIn -> SignInScreen(vm)
                        is Screen.CannotConnect -> Message(
                            text = "Can't connect to your TV service right now.\n\n${screen.message}",
                            detail = screen.detail?.let { "Details: $it" },
                            button = "Try again",
                            onButton = vm::retry,
                            secondButton = "Settings",
                            onSecondButton = vm::openSettings,
                        )
                        Screen.Guide -> GuideScreen(vm)
                        Screen.Settings -> SettingsScreen(vm)
                        Screen.LinkReceive -> app.easytv.ui.LinkReceiveScreen(vm)
                        Screen.Sports -> SportsHubScreen(vm)
                        Screen.Movies -> MoviesScreen(vm, showsTab = false)
                        Screen.Shows -> MoviesScreen(vm, showsTab = true)
                        Screen.MultiView -> app.easytv.ui.MultiViewScreen(vm)
                        is Screen.WatchingMovie -> MoviePlayerScreen(screen.title, screen.stream, screen.startAtMs, vm)
                        is Screen.Watching -> PlayerScreen(screen.channel, vm)
                    }
                    // Press Back twice on the main screens to be asked whether to close the app.
                    val canExit = vm.screen == Screen.Guide || vm.screen == Screen.Sports || vm.screen == Screen.Movies || vm.screen == Screen.Shows || vm.screen == Screen.SignIn ||
                        vm.screen is Screen.CannotConnect
                    ExitOnDoubleBack(enabled = canExit, onExit = { finish() })

                    // Update offers only appear on the guide (or the "can't connect" screen),
                    // never on top of a programme someone is watching.
                    if (vm.screen == Screen.Guide || vm.screen == Screen.Sports || vm.screen == Screen.Movies || vm.screen == Screen.Shows || vm.screen is Screen.CannotConnect) UpdateDialog(vm)

                    // PIN box, sleep timer menu and the "turning off soon" message.
                    app.easytv.ui.ComfortOverlays(vm)
                    if (vm.sleepNow) {
                        androidx.compose.runtime.LaunchedEffect(Unit) { vm.sleepDone(); finish() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(
    text: String,
    detail: String? = null,
    busy: Boolean = false,
    button: String? = null,
    onButton: () -> Unit = {},
    secondButton: String? = null,
    onSecondButton: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    Column(
        Modifier.fillMaxSize().padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterVertically),
    ) {
        if (busy) CircularProgressIndicator(color = EasyColors.Focus, strokeWidth = 8.dp, modifier = Modifier.size(80.dp))
        Text(
            text,
            color = EasyColors.Text,
            fontSize = 32.sp,
            lineHeight = 42.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 1000.dp),
        )
        if (detail != null) {
            Text(
                detail,
                color = EasyColors.SoftText,
                fontSize = 16.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 1000.dp),
            )
        }
        if (button != null) {
            BigButton(
                text = button,
                onClick = onButton,
                fontSize = 32,
                modifier = Modifier.widthIn(min = 360.dp).height(96.dp).focusRequester(focus),
            )
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        }
        if (secondButton != null) {
            BigButton(text = secondButton, onClick = onSecondButton, fontSize = 22, modifier = Modifier.widthIn(min = 360.dp))
        }
    }
}
