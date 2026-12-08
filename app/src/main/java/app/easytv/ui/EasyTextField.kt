/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A large text box with its label written above it in big letters.
 *
 * On a TV, a normal text box pops the on-screen keyboard up the moment the remote passes over
 * it, which is confusing. Like OpenTV's RemoteTextField, this one lights up yellow when the
 * remote is on it and only opens the keyboard when OK is pressed. Up / Down move on as usual.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EasyTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val context = LocalContext.current
    val tv = remember(context) { isTelevision(context) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val fieldFocus = remember { FocusRequester() }
    val restFocus = remember { FocusRequester() }
    var editing by remember { mutableStateOf(false) }
    var resting by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }

    fun stopEditing() {
        if (!editing) return
        editing = false
        keyboard?.hide()
        runCatching { restFocus.requestFocus() }
    }

    LaunchedEffect(editing) {
        if (editing) {
            runCatching { fieldFocus.requestFocus() }
            keyboard?.show()
        }
    }

    // The keyboard eats the Back press that closes it; notice it closing instead.
    val imeVisible = WindowInsets.isImeVisible
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible, editing) {
        if (!editing) imeWasVisible = false
        else if (imeVisible) imeWasVisible = true
        else if (imeWasVisible) stopEditing()
    }

    val highlighted = resting || fieldFocused
    Column(modifier) {
        Text(
            label,
            color = if (highlighted) EasyColors.Focus else EasyColors.Text,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        Box(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 28.sp, color = EasyColors.Text),
                placeholder = if (hint != null) {
                    { Text(hint, fontSize = 24.sp, color = EasyColors.SoftText.copy(alpha = 0.6f)) }
                } else {
                    null
                },
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                keyboardActions = KeyboardActions(onAny = {
                    if (tv) stopEditing() else focusManager.moveFocus(FocusDirection.Down)
                }),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = EasyColors.Focus,
                    unfocusedBorderColor = if (resting) EasyColors.Focus else EasyColors.SoftText,
                    focusedContainerColor = EasyColors.Panel,
                    unfocusedContainerColor = if (resting) EasyColors.PanelLight else EasyColors.Panel,
                    cursorColor = EasyColors.Focus,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(fieldFocus)
                    .focusProperties { canFocus = !tv || editing }
                    .onFocusChanged {
                        fieldFocused = it.isFocused
                        if (!it.isFocused && editing) editing = false
                    }
                    .onPreviewKeyEvent { event ->
                        if (!tv) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Back, Key.Escape -> {
                                if (event.type == KeyEventType.KeyUp) stopEditing()
                                true
                            }
                            Key.DirectionUp, Key.DirectionDown -> {
                                if (event.type == KeyEventType.KeyDown) {
                                    stopEditing()
                                    focusManager.moveFocus(
                                        if (event.key == Key.DirectionUp) FocusDirection.Up else FocusDirection.Down,
                                    )
                                }
                                true
                            }
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                if (event.type == KeyEventType.KeyUp) keyboard?.show()
                                true
                            }
                            else -> false
                        }
                    },
            )
            if (tv) {
                // What the remote lands on; OK opens the box for typing.
                Box(
                    Modifier
                        .matchParentSize()
                        .focusRequester(restFocus)
                        .focusProperties { canFocus = !editing }
                        .onFocusChanged { resting = it.isFocused }
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            editing = true
                        },
                )
            }
        }
    }
}
