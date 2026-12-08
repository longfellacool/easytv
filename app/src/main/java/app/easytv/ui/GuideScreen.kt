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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easytv.TvViewModel
import app.easytv.data.Category
import app.easytv.data.Channel
import app.easytv.data.NowNext
import coil.compose.AsyncImage
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.android.awaitFrame

/**
 * The TV guide. Deliberately a simple list, not a grid of times: each row is one channel, with
 * what is on now and what is on next written out in full sentences. One press of OK watches it.
 *
 * Left side: groups of channels (Sports, News…) as big buttons. Right side: the channels.
 */
@Composable
fun GuideScreen(vm: TvViewModel) {
    val context = LocalContext.current
    val tv = remember(context) { isTelevision(context) }
    val now = rememberNow()
    val time = rememberTimeFormatter()
    val channels = vm.channelsShown
    val listState = rememberLazyListState()
    val channelFocus = remember { FocusRequester() }
    var focusIndex by remember { mutableStateOf(-1) }
    var askSignOut by remember { mutableStateOf(false) }

    // Put the remote back on the channel that was last watched (or the first one).
    LaunchedEffect(channels) {
        if (channels.isEmpty()) return@LaunchedEffect
        val index = channels.indexOfFirst { it.id == vm.lastChannelId }.coerceAtLeast(0)
        focusIndex = index
        listState.scrollToItem((index - 1).coerceAtLeast(0))
        awaitFrame()
        awaitFrame()
        runCatching { channelFocus.requestFocus() }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(EasyColors.Background)
            .padding(horizontal = 28.dp, vertical = 20.dp),
    ) {
        // ---- Header: title on the left, big clock on the right ----
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("TV Guide", color = EasyColors.Text, fontSize = 40.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text(time(now), color = EasyColors.Text, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                Text(
                    DateFormat.getDateInstance(DateFormat.FULL).format(Date(now)),
                    color = EasyColors.SoftText,
                    fontSize = 20.sp,
                )
            }
        }
        Text(
            if (tv) "Use ▲ ▼ to pick a channel, then press OK to watch."
            else "Tap a channel to watch it.",
            color = EasyColors.Focus,
            fontSize = 24.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
        )

        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            // ---- Channel groups ----
            if (vm.categories.size > 1) {
                LazyColumn(
                    Modifier.width(260.dp).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(vm.categories, key = { _, c -> c.id }) { _, category ->
                        CategoryButton(
                            category = category,
                            selected = category.id == vm.selectedCategoryId,
                            onClick = { vm.showCategory(category.id) },
                        )
                    }
                    item {
                        BigButton(
                            text = "Sign out",
                            onClick = { askSignOut = true },
                            fontSize = 20,
                            modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                        )
                    }
                }
            }

            // ---- Channels ----
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(channels, key = { _, c -> c.id }) { index, channel ->
                    LaunchedEffect(channel.id, now, vm.guideVersion) { vm.ensureNowNext(channel) }
                    ChannelRow(
                        channel = channel,
                        info = vm.nowNext[channel.id],
                        now = now,
                        time = time,
                        onClick = { vm.watch(channel) },
                        modifier = if (index == focusIndex) Modifier.focusRequester(channelFocus) else Modifier,
                    )
                }
                if (vm.categories.size <= 1) {
                    item {
                        BigButton(
                            text = "Sign out",
                            onClick = { askSignOut = true },
                            fontSize = 20,
                            modifier = Modifier.padding(top = 24.dp),
                        )
                    }
                }
            }
        }
    }

    if (askSignOut) {
        SignOutDialog(
            onStay = { askSignOut = false },
            onSignOut = { askSignOut = false; vm.signOut() },
        )
    }
}

@Composable
private fun CategoryButton(category: Category, selected: Boolean, onClick: () -> Unit) {
    BigTile(onClick = onClick, selected = selected, modifier = Modifier.fillMaxWidth()) { focused ->
        Text(
            text = (if (selected) "▶ " else "") + category.name,
            color = if (focused) EasyColors.OnFocus else EasyColors.Text,
            fontSize = 24.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
        )
    }
}

@Composable
private fun ChannelRow(
    channel: Channel,
    info: NowNext?,
    now: Long,
    time: (Long) -> String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BigTile(onClick = onClick, modifier = modifier.fillMaxWidth()) { focused ->
        val main = if (focused) EasyColors.OnFocus else EasyColors.Text
        val soft = if (focused) EasyColors.OnFocus else EasyColors.SoftText
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                channel.number.toString(),
                color = main,
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.width(84.dp),
            )
            Box(
                Modifier
                    .size(width = 110.dp, height = 72.dp)
                    .background(EasyColors.Background.copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (channel.logoUrl != null) {
                    AsyncImage(
                        model = channel.logoUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(6.dp),
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    channel.name,
                    color = main,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val current = info?.now
                if (current != null) {
                    Text(
                        "On now: ${current.title}",
                        color = main,
                        fontSize = 24.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val span = (current.endMillis - current.startMillis).coerceAtLeast(1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(
                            progress = { ((now - current.startMillis).toFloat() / span).coerceIn(0f, 1f) },
                            color = if (focused) EasyColors.OnFocus else EasyColors.Focus,
                            trackColor = soft.copy(alpha = 0.3f),
                            modifier = Modifier.width(160.dp).height(8.dp),
                        )
                        Text(
                            "  until ${time(current.endMillis)}",
                            color = soft,
                            fontSize = 20.sp,
                        )
                    }
                } else {
                    Text(
                        if (info == null) "Loading programme information…" else "No programme information",
                        color = soft,
                        fontSize = 22.sp,
                    )
                }
                info?.next?.let { next ->
                    Text(
                        "Next at ${time(next.startMillis)}: ${next.title}",
                        color = soft,
                        fontSize = 20.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SignOutDialog(onStay: () -> Unit, onSignOut: () -> Unit) {
    val stayFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { awaitFrame(); runCatching { stayFocus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onStay,
        containerColor = EasyColors.Panel,
        title = { Text("Sign out?", fontSize = 34.sp, color = EasyColors.Text, fontWeight = FontWeight.Bold) },
        text = {
            Text(
                "You will need your username and password to sign in again.",
                fontSize = 24.sp,
                lineHeight = 32.sp,
                color = EasyColors.SoftText,
            )
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BigButton(
                    text = "No, keep watching",
                    onClick = onStay,
                    fontSize = 24,
                    modifier = Modifier.fillMaxWidth().focusRequester(stayFocus),
                )
                BigButton(
                    text = "Yes, sign out",
                    onClick = onSignOut,
                    fontSize = 22,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}
