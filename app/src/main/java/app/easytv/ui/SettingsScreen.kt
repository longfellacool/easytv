/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.easytv.BuildConfig
import app.easytv.TvViewModel
import app.easytv.data.Login
import app.easytv.data.Provider
import app.easytv.addons.AddonServer
import app.easytv.pairing.QrCodes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.android.awaitFrame

/**
 * Settings: the saved TV services. Add another Xtream Codes login (or playlist), edit one,
 * switch which one is in use, or remove one.
 */
@Composable
fun SettingsScreen(vm: TvViewModel) {
    // null = the list; "" = adding a new provider; an id = editing that provider.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<Provider?>(null) }

    BackHandler { if (editing != null) editing = null else vm.closeSettings() }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
            val editTarget = editing
            if (editTarget != null) {
                ProviderForm(
                    vm = vm,
                    existing = vm.providers.firstOrNull { it.id == editTarget },
                    onDone = { editing = null },
                )
            } else {
                ProviderList(
                    vm = vm,
                    onAdd = { editing = "" },
                    onEdit = { editing = it.id },
                    onDelete = { confirmDelete = it },
                )
            }
        }
    }

    confirmDelete?.let { provider ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Remove ${provider.name}?") },
            text = { Text("Its details will be deleted from this device.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; vm.deleteProvider(provider.id) }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProviderList(
    vm: TvViewModel,
    onAdd: () -> Unit,
    onEdit: (Provider) -> Unit,
    onDelete: (Provider) -> Unit,
) {
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { awaitFrame(); runCatching { backFocus.requestFocus() } }

    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = vm::closeSettings, modifier = Modifier.focusRequester(backFocus)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            Spacer(Modifier.padding(4.dp))
            Text("Back to TV guide")
        }
    }
    Spacer(Modifier.height(20.dp))
    Text("Settings", style = MaterialTheme.typography.displaySmall)
    Spacer(Modifier.height(24.dp))

    Text("Providers", style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(6.dp))
    Text(
        "Your saved TV services. The one marked \"In use\" is shown in the TV guide.",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(16.dp))

    vm.providers.forEach { provider ->
        val inUse = provider.id == vm.activeProviderId
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (inUse) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                    else Modifier,
                ),
        ) {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        provider.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (inUse) {
                        Spacer(Modifier.padding(6.dp))
                        Text(
                            "In use",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    describe(provider.login) + (provider.serverIp?.let { " · IP $it" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    if (!inUse) Button(onClick = { vm.switchProvider(provider.id) }) { Text("Use this one") }
                    OutlinedButton(onClick = { onEdit(provider) }) { Text("Edit") }
                    OutlinedButton(onClick = { onDelete(provider) }) { Text("Remove") }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    Button(onClick = onAdd) {
        Icon(Icons.Filled.Add, contentDescription = null)
        Spacer(Modifier.padding(4.dp))
        Text("Add a provider")
    }

    Spacer(Modifier.height(32.dp))
    ComfortSettingsSection(vm)
    Spacer(Modifier.height(32.dp))
    LinkSendSection(vm)
    Spacer(Modifier.height(32.dp))
    ChannelsSection(vm)
    Spacer(Modifier.height(32.dp))
    AddonsSection(vm)

    Spacer(Modifier.height(32.dp))
    Text("About", style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(6.dp))
    Text(
        "Easy TV ${BuildConfig.VERSION_NAME} — based on OpenTV. Updates install automatically when they're published.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ProviderForm(vm: TvViewModel, existing: Provider?, onDone: () -> Unit) {
    val old = existing?.login
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var playlist by rememberSaveable { mutableStateOf(old is Login.Playlist) }
    var url by rememberSaveable {
        mutableStateOf(
            when (old) {
                is Login.Account -> old.server
                is Login.Playlist -> old.url
                null -> ""
            },
        )
    }
    var username by rememberSaveable { mutableStateOf((old as? Login.Account)?.username ?: "") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var password by rememberSaveable { mutableStateOf((old as? Login.Account)?.password ?: "") }
    var serverIp by rememberSaveable { mutableStateOf(existing?.serverIp ?: "") }
    val ipOk = serverIp.isBlank() || app.easytv.net.ServerDns.isIpAddress(serverIp)

    fun draft(): Login = if (playlist) Login.Playlist(url.trim()) else Login.Account(url.trim(), username.trim(), password.trim())
    val canSubmit = url.isNotBlank() && (playlist || (username.isNotBlank() && password.isNotBlank())) && ipOk
    val inUse = existing != null && existing.id == vm.activeProviderId

    Text(if (existing == null) "Add a provider" else "Edit provider", style = MaterialTheme.typography.displaySmall)
    Spacer(Modifier.height(20.dp))

    RemoteTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text("Name (optional)") },
        placeholder = { Text("For example: Living room service") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilterChip(selected = !playlist, onClick = { playlist = false }, label = { Text("Xtream Codes login") })
        FilterChip(selected = playlist, onClick = { playlist = true }, label = { Text("M3U playlist URL") })
    }
    Spacer(Modifier.height(16.dp))
    RemoteTextField(
        value = url,
        onValueChange = { url = it },
        label = { Text(if (playlist) "Playlist URL" else "Server address") },
        supportingText = { Text(if (playlist) "The http link to your .m3u or .m3u8 file." else "For example http://example.com:8080") },
        trailingIcon = { PasteButton { url += it } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    if (!playlist) {
        Spacer(Modifier.height(12.dp))
        RemoteTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Username") },
            trailingIcon = { PasteButton { username += it } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        RemoteTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            trailingIcon = { PasswordIcons(showPassword, onToggle = { showPassword = !showPassword }, onPaste = { password += it }) },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
    }

    Spacer(Modifier.height(20.dp))
    Text("Advanced", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(8.dp))
    RemoteTextField(
        value = serverIp,
        onValueChange = { serverIp = it.trim() },
        label = { Text("Server IP address (optional)") },
        placeholder = { Text("e.g. 152.233.94.39") },
        supportingText = {
            Text(
                if (!ipOk) "That isn't an IP address (four numbers with dots)."
                else "Only if your provider gave you an IP (\"DNS\") to use. Easy TV then connects to this IP for the server address above. Leave empty normally.",
            )
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )

    Spacer(Modifier.height(20.dp))
    vm.testResult?.let {
        Card(Modifier.fillMaxWidth()) { Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
        Spacer(Modifier.height(12.dp))
    }
    vm.testError?.let {
        Card(Modifier.fillMaxWidth()) {
            Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(12.dp))
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) {
        OutlinedButton(onClick = { vm.testLogin(draft(), serverIp) }, enabled = canSubmit && !vm.testing) {
            if (vm.testing) CircularProgressIndicator(Modifier.height(18.dp), strokeWidth = 2.dp) else Text("Test connection")
        }
        if (!inUse) {
            Button(onClick = { vm.saveProvider(existing?.id, name, draft(), useNow = true, serverIp = serverIp); onDone() }, enabled = canSubmit) {
                Text("Save and use")
            }
        }
        val saveLabel = if (inUse) "Save and reload" else "Save"
        if (inUse) {
            Button(onClick = { vm.saveProvider(existing?.id, name, draft(), useNow = false, serverIp = serverIp); onDone() }, enabled = canSubmit) {
                Text(saveLabel)
            }
        } else {
            OutlinedButton(onClick = { vm.saveProvider(existing?.id, name, draft(), useNow = false, serverIp = serverIp); onDone() }, enabled = canSubmit) {
                Text(saveLabel)
            }
        }
        TextButton(onClick = onDone) { Text("Cancel") }
    }
}

private fun describe(login: Login): String = when (login) {
    is Login.Account -> "Xtream Codes · ${login.server} · ${login.username}"
    is Login.Playlist -> "M3U playlist · ${login.url}"
}


// ---- Channels & TV guide ----------------------------------------------------------------------

@Composable
private fun ChannelsSection(vm: TvViewModel) {
    val time = rememberTimeFormatter()
    Text("Channels & TV guide", style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(6.dp))
    Text(
        "These reload by themselves every 3 hours." +
            if (vm.lastRefresh > 0) " Last updated at ${time(vm.lastRefresh)}." else "",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    Button(onClick = vm::refreshNow, enabled = !vm.refreshing) {
        if (vm.refreshing) {
            CircularProgressIndicator(Modifier.height(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.padding(4.dp))
            Text("Refreshing…")
        } else {
            Text("Refresh channels and TV guide now")
        }
    }

    // Groups hidden from Live TV (hold OK on a group for 3 seconds to hide one).
    Spacer(Modifier.height(20.dp))
    Text("Hidden channel groups", style = MaterialTheme.typography.titleLarge)
    Spacer(Modifier.height(6.dp))
    val hidden = vm.categories.filter { it.id in vm.hiddenCategoryIds }
    if (hidden.isEmpty()) {
        Text(
            "None. To hide a group, ${holdWords.lowercase()} on it for $holdSecondsText in Live TV.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    hidden.forEach { group ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(group.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { vm.unhideCategory(group.id) }) { Text("Show again") }
        }
    }
}

// ---- Stremio add-ons ----------------------------------------------------------------------------

@Composable
private fun AddonsSection(vm: TvViewModel) {
    var link by rememberSaveable { mutableStateOf("") }
    var showPhone by remember { mutableStateOf(false) }

    StremioAccountCard(vm)
    Spacer(Modifier.height(28.dp))

    Text("Stremio add-ons", style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(6.dp))
    Text(
        "Add-ons fill the Movies tab. Paste an add-on's link (it usually ends in manifest.json), or add them from your phone.",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    RemoteTextField(
        value = link,
        onValueChange = { link = it },
        label = { Text("Add-on link") },
        placeholder = { Text("https://…/manifest.json") },
        trailingIcon = { PasteButton { link += it } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        Button(onClick = { vm.installAddon(link); link = "" }, enabled = link.isNotBlank() && !vm.addonBusy) { Text("Add add-on") }
        if (!app.easytv.BuildConfig.IS_MOBILE) {
            OutlinedButton(onClick = { showPhone = true }) { Text("Manage from my phone (QR)") }
        }
        OutlinedButton(onClick = vm::refreshAddons, enabled = !vm.addonBusy) { Text("Refresh add-ons") }
        if (vm.addons.none { it.manifestUrl == CINEMETA_URL }) {
            OutlinedButton(onClick = { vm.installAddon(CINEMETA_URL) }, enabled = !vm.addonBusy) { Text("Add Cinemeta (free movie listings)") }
        }
    }
    if (vm.addonBusy) {
        Spacer(Modifier.height(10.dp))
        CircularProgressIndicator(Modifier.height(22.dp), strokeWidth = 2.dp)
    }
    vm.addonMessage?.let {
        Spacer(Modifier.height(10.dp))
        Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
    }
    Spacer(Modifier.height(16.dp))
    if (vm.addons.isEmpty()) {
        Text("No add-ons installed.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    vm.addons.forEach { addon ->
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${addon.name}  ${addon.version}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    val what = buildList {
                        val movies = addon.catalogs.count { it.type == "movie" && !it.needsInput }
                        if (movies > 0) add("$movies movie lists")
                        if (addon.resources.any { it.name == "stream" }) add("sources")
                    }.joinToString(" · ").ifBlank { "No movie lists or sources" }
                    Text(what, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(addon.manifestUrl, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = { vm.removeAddon(addon.manifestUrl) }) { Text("Remove") }
            }
        }
        Spacer(Modifier.height(10.dp))
    }

    if (showPhone) AddonPhoneDialog(vm, onClose = { showPhone = false })
}

/** The QR code and code for managing add-ons from a phone, while the dialog is open. */
@Composable
internal fun AddonPhoneDialog(vm: TvViewModel, onClose: () -> Unit, title: String = "Manage add-ons from your phone") {
    val server = remember { AddonServer(vm.addonStore, onStremio = vm::stremioSignInNow, stremioEmail = { vm.stremioEmail }) }
    val state by server.state.collectAsState()
    DisposableEffect(Unit) {
        server.start()
        onDispose { server.stop() }
    }
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { awaitFrame(); runCatching { closeFocus.requestFocus() } }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            when (val s = state) {
                is AddonServer.State.Listening -> {
                    val qr = remember(s.session.url) { QrCodes.render(s.session.url, 600) }
                    Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (qr != null) {
                            Image(
                                bitmap = qr.asImageBitmap(),
                                contentDescription = "QR code for the add-on manager",
                                modifier = Modifier.size(240.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(10.dp),
                            )
                        }
                        Column {
                            Text("Scan the code with your phone's camera (same Wi-Fi as the TV).", style = MaterialTheme.typography.bodyLarge)
                            Spacer(Modifier.height(16.dp))
                            Text("Code to enter on your phone", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(s.session.code.toCharArray().joinToString("  "), fontSize = 40.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(12.dp))
                            Text("Or open this in your phone's browser:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(s.session.shortUrl, style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.height(12.dp))
                            Text("${vm.addons.size} add-ons installed", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                is AddonServer.State.Failed -> Text(s.reason)
                AddonServer.State.Idle -> CircularProgressIndicator()
            }
        },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.focusRequester(closeFocus)) { Text("Done") } },
    )
}
