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
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Date
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/**
 * Bright, high-contrast colours: pure black background, white writing, and yellow for
 * whatever is selected or highlighted. Kept under the old names so every screen uses them.
 */
object EasyColors {
    val Background = Color(0xFF09090D)
    val Panel = Color(0xFF14141A)
    val PanelLight = Color(0xFF1C1C24)
    val Text = Color(0xFFFFFFFF)
    val SoftText = Color(0xFFE6E6E6)
    val Focus = Color(0xFFFFD60A)
    val OnFocus = Color(0xFF000000)
    val Problem = Color(0xFFFF8A80)
    val ProblemPanel = Color(0xFF3A0E0A)
}

private val OpenTvDarkScheme = darkColorScheme(
    primary = Color(0xFFFFD60A),            // yellow: focus, buttons, progress
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF4A3F00),   // dark yellow: selected group / channel / "on now"
    onPrimaryContainer = Color(0xFFFFEB80),
    secondary = Color(0xFFFFE566),
    onSecondary = Color(0xFF000000),
    secondaryContainer = Color(0xFF4A3F00), // selected chips
    onSecondaryContainer = Color(0xFFFFEB80),
    // Near-black with a hint of blue, and soft charcoal cards: sleeker than flat black and grey,
    // still very high contrast for the white and yellow writing.
    background = Color(0xFF09090D),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF14141A),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF1C1C24),
    onSurfaceVariant = Color(0xFFE2E2E8),
    surfaceContainer = Color(0xFF17171E),
    surfaceContainerHigh = Color(0xFF1E1E27),
    surfaceContainerHighest = Color(0xFF262630),
    outline = Color(0xFF8A8A96),
    outlineVariant = Color(0xFF2A2A34),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF000000),
)

/** OpenTV's type scale: bigger than Material's defaults, for reading from across a room. */
private val OpenTvTypography = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
)

/** Soft, rounded corners everywhere (dialogs, cards, text boxes) for a less blocky look. */
private val EasyShapes = androidx.compose.material3.Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Selected things grow a little, so it's obvious where you are without heavy boxes. */
@Composable
fun Modifier.focusLift(focused: Boolean, scale: Float = 1.04f): Modifier {
    val s by androidx.compose.animation.core.animateFloatAsState(if (focused) scale else 1f, label = "lift")
    return this.then(Modifier.graphicsLayer { scaleX = s; scaleY = s })
}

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
    MaterialTheme(colorScheme = OpenTvDarkScheme, typography = OpenTvTypography, shapes = EasyShapes) {
        // Text that doesn't name a colour (channel names in the guide, for one) takes this.
        // Without it Compose falls back to black, which vanished on the black background.
        CompositionLocalProvider(
            LocalRippleConfiguration provides FocusRipple,
            LocalContentColor provides Color(0xFFFFFFFF),
            content = content,
        )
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
    val shape = RoundedCornerShape(16.dp)
    val fill by androidx.compose.animation.animateColorAsState(
        when {
            focused -> EasyColors.Focus
            selected -> Color(0xFF3A3200)
            else -> EasyColors.PanelLight
        },
        label = "tile",
    )
    Box(
        modifier
            .focusLift(focused, 1.02f)
            .then(if (selected && !focused) Modifier.border(1.5.dp, EasyColors.Focus, shape) else Modifier)
            .background(fill, shape)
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

/**
 * Pauses [player] while the app is off screen (Home pressed, TV switched to another input)
 * and carries on when it comes back, so sound never keeps playing from the background.
 */
@Composable
fun PauseWhenInBackground(player: androidx.media3.common.Player) {
    @Suppress("DEPRECATION")
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner, player) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> player.pause()
                androidx.lifecycle.Lifecycle.Event.ON_START -> player.play()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/**
 * OK / tap does [onClick]; holding OK on the remote (or a finger on the screen) for [holdMillis]
 * does [onHold] instead, without waiting for the button to be let go. Use in place of
 * `clickable`; the element is made focusable here.
 */
@Composable
fun Modifier.clickOrHold(onClick: () -> Unit, onHold: () -> Unit, holdMillis: Long = app.easytv.ui.holdMillis): Modifier {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val click by androidx.compose.runtime.rememberUpdatedState(onClick)
    val hold by androidx.compose.runtime.rememberUpdatedState(onHold)
    val pressed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val held = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var timer by remember { androidx.compose.runtime.mutableStateOf<kotlinx.coroutines.Job?>(null) }

    return this
        .then(
            Modifier.onPreviewKeyEvent { e ->
                val select = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (!select) return@onPreviewKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown -> {
                        // Key repeats arrive while the button is held; only the first one starts the timer.
                        if (pressed.compareAndSet(false, true)) {
                            held.set(false)
                            timer = scope.launch {
                                delay(holdMillis)
                                held.set(true)
                                hold()
                            }
                        }
                        true
                    }
                    KeyEventType.KeyUp -> {
                        timer?.cancel()
                        val wasHeld = held.getAndSet(false)
                        if (pressed.getAndSet(false) && !wasHeld) click()
                        true
                    }
                    else -> false
                }
            },
        )
        .focusable()
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                // Three outcomes: lifted (a tap), taken over by a scroll (nothing), or still
                // pressed when the time is up (a hold). A scroll must never count as a hold:
                // it ends the press early, which is what wrongly opened the Favourites prompt.
                val outcome: Any? = withTimeoutOrNull(holdMillis) { waitForUpOrCancellation() ?: ScrollTookOver }
                when {
                    outcome == null -> {
                        val moved = currentEvent.changes.firstOrNull { it.id == down.id }
                            ?.let { (it.position - down.position).getDistance() > viewConfiguration.touchSlop } ?: true
                        if (!moved) {
                            hold()
                            waitForUpOrCancellation()?.consume() // lifting after a hold isn't also a tap
                        }
                    }
                    outcome === ScrollTookOver -> Unit
                    else -> click()
                }
            }
        }
}

private object ScrollTookOver

/** How long a press has to be held: 2 seconds on a phone or tablet, 3 with a TV remote. */
val holdMillis: Long get() = if (app.easytv.BuildConfig.IS_MOBILE) 2_000L else 3_000L
val holdSecondsText: String get() = if (app.easytv.BuildConfig.IS_MOBILE) "2 seconds" else "3 seconds"

/** A plain yes / no question with the safe answer selected first. */
@Composable
fun ChoiceDialog(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismiss: String = "Cancel",
    extra: Pair<String, () -> Unit>? = null,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.android.awaitFrame(); runCatching { focus.requestFocus() } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                BigButton(confirm, onClick = onConfirm, modifier = Modifier.fillMaxWidth().focusRequester(focus))
                extra?.let { (label, action) -> BigButton(label, onClick = action, modifier = Modifier.fillMaxWidth()) }
                BigButton(dismiss, onClick = onDismiss, modifier = Modifier.fillMaxWidth())
            }
        },
    )
}

/**
 * Phone and tablet app only, while a video is on screen: the picture follows the phone. Upright,
 * it sits across the middle; turn the phone sideways and it fills the screen with the status and
 * navigation bars hidden (swipe from an edge to see them). Works even with auto-rotate off.
 */
@Composable
fun FullScreenVideo() {
    if (!app.easytv.BuildConfig.IS_MOBILE) return
    val context = LocalContext.current
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    androidx.compose.runtime.DisposableEffect(Unit) {
        val activity = context.findActivity()
        val before = activity?.requestedOrientation
        activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        if (activity != null && !landscape && !rotateHintShown) {
            rotateHintShown = true
            android.widget.Toast.makeText(context, "Turn your phone sideways for full screen", android.widget.Toast.LENGTH_LONG).show()
        }
        onDispose { if (activity != null && before != null) activity.requestedOrientation = before }
    }
    androidx.compose.runtime.DisposableEffect(landscape) {
        val activity = context.findActivity()
        val bars = activity?.let { androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView) }
        if (bars != null) {
            bars.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (landscape) bars.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            else bars.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        onDispose { bars?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
}

/** The "turn sideways" tip shows once each time the app is opened. */
private var rotateHintShown = false

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** "Hold OK" on a TV, "Press and hold" on a phone or tablet. */
val holdWords: String get() = if (app.easytv.BuildConfig.IS_MOBILE) "Press and hold" else "Hold OK"

/**
 * Phone and tablet app only: draws [content] smaller — spacing and writing together, so it stays
 * in proportion — to fit more on a small screen. Upright the guide is drawn at [portrait] size,
 * sideways (where height is short) at [landscape]. The TV app is left exactly as it is.
 */
@Composable
fun PhoneCompact(portrait: Float = 0.86f, landscape: Float = 0.74f, content: @Composable () -> Unit) {
    if (!app.easytv.BuildConfig.IS_MOBILE) return content()
    val sideways = androidx.compose.ui.platform.LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val scale = if (sideways) landscape else portrait
    val d = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density * scale, d.fontScale * scale),
    ) { content() }
}
