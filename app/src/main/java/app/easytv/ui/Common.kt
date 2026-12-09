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
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Typography
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Date
import kotlinx.coroutines.delay

/**
 * OpenTV's palette (its default "Blue" dark theme): anchored near-black with one restrained
 * accent used only for focus and selection. Kept under the old names so the player and the
 * update box pick it up too.
 */
object EasyColors {
    val Background = Color(0xFF07080C)
    val Panel = Color(0xFF0D0F16)
    val PanelLight = Color(0xFF171A24)
    val Text = Color(0xFFE8EAF0)
    val SoftText = Color(0xFFA8AEC0)
    val Focus = Color(0xFF7C93FF)
    val OnFocus = Color(0xFF0A0C14)
    val Problem = Color(0xFFFF6B6B)
    val ProblemPanel = Color(0xFF2A1416)
}

private val OpenTvDarkScheme = darkColorScheme(
    primary = Color(0xFF7C93FF),
    onPrimary = Color(0xFF0A0C14),
    primaryContainer = Color(0xFF4B5DB8),
    onPrimaryContainer = Color(0xFFE6EAFF),
    secondary = Color(0xFF9AA3C0),
    background = Color(0xFF07080C),
    onBackground = Color(0xFFE8EAF0),
    surface = Color(0xFF0D0F16),
    onSurface = Color(0xFFE8EAF0),
    surfaceVariant = Color(0xFF171A24),
    onSurfaceVariant = Color(0xFFA8AEC0),
    outline = Color(0xFF2A2F3D),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF1A0505),
)

/** OpenTV's type scale: bigger than Material's defaults, for reading from across a room. */
private val OpenTvTypography = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.SemiBold),
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
)

/** OpenTV's stronger focus layer: Material's 10% is nearly invisible on a dark TV screen. */
@OptIn(ExperimentalMaterial3Api::class)
private val FocusRipple = RippleConfiguration(
    rippleAlpha = RippleAlpha(
        draggedAlpha = 0.16f,
        focusedAlpha = 0.35f,
        hoveredAlpha = 0.08f,
        pressedAlpha = 0.10f,
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EasyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = OpenTvDarkScheme, typography = OpenTvTypography) {
        CompositionLocalProvider(LocalRippleConfiguration provides FocusRipple, content = content)
    }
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
    fontSize: Int = 18,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    BigTile(onClick = onClick, modifier = modifier, selected = selected, enabled = enabled) { focused ->
        Text(
            text = text,
            color = if (focused) EasyColors.OnFocus else EasyColors.Text,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 20.dp, vertical = 12.dp),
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
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = when {
                    focused -> EasyColors.Focus
                    selected -> EasyColors.Focus
                    else -> Color(0xFF2A2F3D)
                },
                shape = shape,
            )
            .background(
                when {
                    focused -> EasyColors.Focus
                    selected -> Color(0xFF4B5DB8)
                    else -> EasyColors.PanelLight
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
