/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easytv.HomeTab

/**
 * The main menu along the top of the screen: TV GUIDE, SPORTS HUB, MOVIES and TV SHOWS, with the clock and
 * Settings on the right. Press OK on a tab to switch to it.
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
) {
    val now = rememberNow()
    val time = rememberTimeFormatter()
    if (isCompactScreen()) {
        CompactHomeMenu(selected, onGuide, onSports, onMovies, onShows, onSettings, time(now), modifier)
        return
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(60.dp)
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "EASY TV",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Black,
            fontSize = 22.sp,
            letterSpacing = 1.sp,
        )
        Spacer(Modifier.width(24.dp))
        MenuTab("TV GUIDE", selected == HomeTab.GUIDE, onGuide)
        MenuTab("SPORTS HUB", selected == HomeTab.SPORTS, onSports)
        MenuTab("MOVIES", selected == HomeTab.MOVIES, onMovies)
        MenuTab("TV SHOWS", selected == HomeTab.SHOWS, onShows)
        Spacer(Modifier.weight(1f))
        Text(time(now), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        IconButton(onClick = onSettings) {
            Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = MaterialTheme.colorScheme.onBackground)
        }
    }
}

@Composable
private fun MenuTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val yellow = MaterialTheme.colorScheme.primary
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .background(if (focused) yellow else MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                label,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                color = when {
                    focused -> MaterialTheme.colorScheme.onPrimary
                    selected -> yellow
                    else -> MaterialTheme.colorScheme.onBackground
                },
            )
        }
        Box(
            Modifier
                .padding(top = 2.dp)
                .width(if (selected) 40.dp else 0.dp)
                .height(3.dp)
                .background(yellow, RoundedCornerShape(2.dp)),
        )
    }
}

/** True on a phone (or anything narrower than a small tablet), where layouts stack up. */
@Composable
fun isCompactScreen(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600

/**
 * The phone layout of the main menu: a title row (name, clock, Settings) over four tabs that
 * share the width equally, so all four fit on a phone held upright.
 */
@Composable
private fun CompactHomeMenu(
    selected: HomeTab,
    onGuide: () -> Unit,
    onSports: () -> Unit,
    onMovies: () -> Unit,
    onShows: () -> Unit,
    onSettings: () -> Unit,
    clock: String,
    modifier: Modifier,
) {
    val yellow = MaterialTheme.colorScheme.primary
    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("EASY TV", color = yellow, fontWeight = FontWeight.Black, fontSize = 20.sp, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            Text(clock, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            IconButton(onClick = onSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = MaterialTheme.colorScheme.onBackground)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf(
                Triple("TV GUIDE", HomeTab.GUIDE, onGuide),
                Triple("SPORTS", HomeTab.SPORTS, onSports),
                Triple("MOVIES", HomeTab.MOVIES, onMovies),
                Triple("TV SHOWS", HomeTab.SHOWS, onShows),
            ).forEach { (label, tab, onClick) ->
                val isSelected = tab == selected
                Column(
                    Modifier
                        .weight(1f)
                        .clickable(onClick = onClick)
                        .padding(top = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        color = if (isSelected) yellow else MaterialTheme.colorScheme.onBackground,
                    )
                    Box(
                        Modifier
                            .padding(top = 8.dp)
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(if (isSelected) yellow else MaterialTheme.colorScheme.outlineVariant),
                    )
                }
            }
        }
    }
}
