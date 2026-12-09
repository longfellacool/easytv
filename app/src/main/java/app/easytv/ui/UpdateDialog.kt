/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import app.easytv.UpdateState
import kotlinx.coroutines.android.awaitFrame

/**
 * The update message box. One question, two big answers, with the safe choice selected first.
 * While downloading and installing it can't be closed by accident.
 */
@Composable
fun UpdateDialog(vm: TvViewModel) {
    val state = vm.update
    if (state is UpdateState.Idle) return

    val busy = state is UpdateState.Downloading || state is UpdateState.Installing
    Dialog(
        onDismissRequest = { if (!busy) vm.updateLater() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !busy,
            dismissOnClickOutside = false,
        ),
    ) {
        Box(Modifier.fillMaxSize().background(Color(0xE6000000)), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .widthIn(max = 900.dp)
                    .fillMaxWidth()
                    .padding(32.dp)
                    .background(EasyColors.Panel, RoundedCornerShape(24.dp))
                    .border(3.dp, EasyColors.Focus, RoundedCornerShape(24.dp))
                    .padding(40.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (state) {
                    is UpdateState.Offer -> {
                        Title("A new version of Easy TV is ready")
                        Body("It takes about a minute. Your channels and sign-in stay the same.")
                        Choice("Update now", { vm.updateNow(state.update) }, "Not now", vm::updateLater)
                    }
                    is UpdateState.NeedPermission -> {
                        Title("One-time step")
                        Body(
                            "Your TV needs permission to let Easy TV update itself.\n\n" +
                                "1. Press \"Open settings\".\n" +
                                "2. Turn ON the switch for Easy TV.\n" +
                                "3. Press Back to return here, then press \"Update now\".",
                        )
                        Choice("Open settings", vm::openInstallPermission, "Update now", { vm.updateNow(state.update) })
                        BigButton("Not now", vm::updateLater, fontSize = 16)
                    }
                    is UpdateState.Downloading -> {
                        Title("Updating Easy TV…")
                        Body("Please wait. Downloading: ${state.percent}%")
                        LinearProgressIndicator(
                            progress = { state.percent / 100f },
                            color = EasyColors.Focus,
                            trackColor = EasyColors.PanelLight,
                            modifier = Modifier.fillMaxWidth().height(18.dp),
                        )
                    }
                    UpdateState.Installing -> {
                        CircularProgressIndicator(color = EasyColors.Focus, strokeWidth = 8.dp, modifier = Modifier.size(72.dp))
                        Title("Installing…")
                        Body(
                            "If a screen asks, press \"Install\" or \"Update\".\n\n" +
                                "Easy TV will close when it's finished. Then open Easy TV again from the home screen.",
                        )
                    }
                    is UpdateState.Problem -> {
                        Title("The update didn't finish")
                        Body(state.message + "\n\nYou can keep watching TV as normal.")
                        val retry = state.update
                        if (retry != null) {
                            Choice("Try again", { vm.updateNow(retry) }, "Not now", vm::updateLater)
                        } else {
                            Choice("OK", vm::updateLater, null, null)
                        }
                    }
                    UpdateState.Idle -> Unit
                }
            }
        }
    }
}

@Composable
private fun Title(text: String) = Text(
    text, color = EasyColors.Text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
)

@Composable
private fun Body(text: String) = Text(
    text, color = EasyColors.SoftText, fontSize = 17.sp, lineHeight = 24.sp, textAlign = TextAlign.Center,
)

/** Two big buttons stacked; the first is where the remote starts. */
@Composable
private fun Choice(first: String, onFirst: () -> Unit, second: String?, onSecond: (() -> Unit)?) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(first) { awaitFrame(); runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        BigButton(first, onFirst, Modifier.fillMaxWidth().height(56.dp).focusRequester(focus), fontSize = 18)
        if (second != null && onSecond != null) {
            BigButton(second, onSecond, Modifier.fillMaxWidth(), fontSize = 16)
        }
    }
}
