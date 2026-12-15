/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsFootball
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easytv.HomeTab

private data class MenuItem(val label: String, val shortLabel: String, val icon: ImageVector, val tab: HomeTab, val onClick: () -> Unit)

/**
 * The main menu along the top: the Easy TV badge, then TV GUIDE, SPORTS, MOVIES and TV SHOWS in
 * one rounded bar, where the open one is a yellow pill; the clock and Settings sit on the right.
 * With the remote, the item you're on gets a white ring and grows a little.
 */
@Composable
fun HomeMenu(
    selected: HomeTab,
    onGuide: () -> Unit,
    onSports: () -> Unit,
    onMovies: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onShows: () -> Unit = {},
    /** The moon button: opens the sleep timer. [sleepOn] makes it yellow while a timer runs. */
    onSleep: (() -> Unit)? = null,
    sleepOn: Boolean = false,
) {
    val now = rememberNow()
    val time = rememberTimeFormatter()
    val items = listOf(
        MenuItem("TV GUIDE", "GUIDE", Icons.Rounded.LiveTv, HomeTab.GUIDE, onGuide),
        MenuItem("SPORTS", "SPORTS", Icons.Rounded.SportsFootball, HomeTab.SPORTS, onSports),
        MenuItem("MOVIES", "MOVIES", Icons.Rounded.Movie, HomeTab.MOVIES, onMovies),
        MenuItem("TV SHOWS", "SHOWS", Icons.Rounded.Tv, HomeTab.SHOWS, onShows),
    )
    val compact = isCompactScreen()
    val bar = Brush.verticalGradient(listOf(Color(0xFF15151C), MaterialTheme.colorScheme.background))

    if (compact) {
        Column(modifier.fillMaxWidth().background(bar).padding(bottom = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Logo(small = true)
                Spacer(Modifier.weight(1f))
                ClockPill(time(now), small = true)
                Spacer(Modifier.width(8.dp))
                if (onSleep != null) {
                    RoundIconButton(Icons.Rounded.Bedtime, "Sleep timer", onSleep, size = 40, lit = sleepOn)
                    Spacer(Modifier.width(8.dp))
                }
                RoundIconButton(Icons.Rounded.Settings, "Settings", onSettings, size = 40)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items.forEach { MenuPill(it.shortLabel, it.icon, it.tab == selected, it.onClick, small = true) }
            }
        }
        return
    }

    Row(
        modifier
            .fillMaxWidth()
            .background(bar)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Logo(small = false)
        Spacer(Modifier.width(28.dp))
        Row(
            Modifier
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(50))
                .border(1.dp, Color(0x14FFFFFF), RoundedCornerShape(50))
                .padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items.forEach { MenuPill(it.label, it.icon, it.tab == selected, it.onClick, small = false) }
        }
        Spacer(Modifier.weight(1f))
        ClockPill(time(now), small = false)
        Spacer(Modifier.width(12.dp))
        if (onSleep != null) {
            RoundIconButton(Icons.Rounded.Bedtime, "Sleep timer", onSleep, size = 48, lit = sleepOn)
            Spacer(Modifier.width(10.dp))
        }
        RoundIconButton(Icons.Rounded.Settings, "Settings", onSettings, size = 48)
    }
}

/** A yellow rounded play badge next to the name. */
@Composable
private fun Logo(small: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(if (small) 30.dp else 36.dp)
                .background(Brush.linearGradient(listOf(Color(0xFFFFE566), Color(0xFFFFB800))), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.Black, modifier = Modifier.size(if (small) 22.dp else 26.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text("Easy", color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (small) 20.sp else 24.sp)
        Text("TV", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black, fontSize = if (small) 20.sp else 24.sp)
    }
}

@Composable
private fun MenuPill(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit, small: Boolean) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val yellow = MaterialTheme.colorScheme.primary
    val fill by animateColorAsState(
        when {
            selected -> yellow
            focused -> Color(0xFF2C2C38)
            else -> Color.Transparent
        },
        label = "pill",
    )
    val content = if (selected) Color.Black else Color.White
    Row(
        Modifier
            .focusLift(focused, 1.06f)
            .clip(RoundedCornerShape(50))
            .background(fill)
            .then(if (focused) Modifier.border(2.dp, Color.White, RoundedCornerShape(50)) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = if (small) 14.dp else 20.dp, vertical = if (small) 9.dp else 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(if (small) 18.dp else 22.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = content, fontWeight = FontWeight.Bold, fontSize = if (small) 14.sp else 17.sp, letterSpacing = 0.5.sp, maxLines = 1)
    }
}

@Composable
private fun ClockPill(text: String, small: Boolean) {
    Text(
        text,
        color = Color.White,
        fontWeight = FontWeight.SemiBold,
        fontSize = if (small) 15.sp else 20.sp,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(50))
            .padding(horizontal = if (small) 12.dp else 16.dp, vertical = if (small) 6.dp else 8.dp),
    )
}

@Composable
private fun RoundIconButton(icon: ImageVector, description: String, onClick: () -> Unit, size: Int, lit: Boolean = false) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .focusLift(focused, 1.1f)
            .size(size.dp)
            .clip(CircleShape)
            .background(if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
            .then(if (lit && !focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = if (focused) Color.Black else if (lit) MaterialTheme.colorScheme.primary else Color.White, modifier = Modifier.size((size * 0.5f).dp))
    }
}

/** True on a phone (or anything narrower than a small tablet), where layouts stack up. */
@Composable
fun isCompactScreen(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
