/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Date
import kotlinx.coroutines.delay

/**
 * Colours chosen for people with weaker eyesight: near-black background, white text, and one
 * unmistakable bright yellow for "this is where you are". Nothing relies on colour alone.
 */
object EasyColors {
    val Background = Color(0xFF000814)
    val Panel = Color(0xFF0B2545)
    val PanelLight = Color(0xFF1B3A63)
    val Text = Color(0xFFFFFFFF)
    val SoftText = Color(0xFFD0D8E4)
    val Focus = Color(0xFFFFD60A)
    val OnFocus = Color(0xFF000000)
    val Problem = Color(0xFFFFB4A8)
    val ProblemPanel = Color(0xFF5A1A12)
}

@Composable
fun EasyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = EasyColors.Focus,
            onPrimary = EasyColors.OnFocus,
            background = EasyColors.Background,
            surface = EasyColors.Panel,
            onSurface = EasyColors.Text,
            onBackground = EasyColors.Text,
        ),
        content = content,
    )
}

/**
 * The one button used everywhere. When the remote is on it, it turns solid yellow with black
 * writing and a thick white outline, so it can be seen from across the room. Works the same
 * with a remote's OK button, a keyboard's Enter key, a mouse or a finger.
 */
@Composable
fun BigButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fontSize: Int = 26,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    BigTile(onClick = onClick, modifier = modifier, selected = selected, enabled = enabled) { focused ->
        Text(
            text = text,
            color = if (focused) EasyColors.OnFocus else EasyColors.Text,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp, vertical = 16.dp),
        )
    }
}

/** A focusable, clickable panel with the same easy-to-see highlight as [BigButton]. */
@Composable
fun BigTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .border(
                width = if (focused) 5.dp else 2.dp,
                color = when {
                    focused -> EasyColors.Text
                    selected -> EasyColors.Focus
                    else -> EasyColors.PanelLight
                },
                shape = shape,
            )
            .background(
                when {
                    focused -> EasyColors.Focus
                    selected -> EasyColors.PanelLight
                    else -> EasyColors.Panel
                },
                shape,
            )
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick),
    ) {
        content(focused)
    }
}

/** True on Android TV / Fire TV, where people use a remote instead of touching the screen. */
fun isTelevision(context: Context): Boolean {
    val ui = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
}

/** Formats a time the way the device is set up (2:30 PM or 14:30). */
@Composable
fun rememberTimeFormatter(): (Long) -> String {
    val context = LocalContext.current
    val format = remember(context) { android.text.format.DateFormat.getTimeFormat(context) }
    return { millis -> format.format(Date(millis)) }
}

/** The current time, updated every 15 seconds. Used for the clock and the "on now" bars. */
@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            now = System.currentTimeMillis()
        }
    }
    return now
}
