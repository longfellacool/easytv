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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.easytv.BuildConfig
import app.easytv.TvViewModel
import app.easytv.data.Login
import app.easytv.data.Provider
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
                    describe(provider.login),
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
    var password by rememberSaveable { mutableStateOf((old as? Login.Account)?.password ?: "") }

    fun draft(): Login = if (playlist) Login.Playlist(url.trim()) else Login.Account(url.trim(), username.trim(), password.trim())
    val canSubmit = url.isNotBlank() && (playlist || (username.isNotBlank() && password.isNotBlank()))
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
            trailingIcon = { PasteButton { password += it } },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
    }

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
        OutlinedButton(onClick = { vm.testLogin(draft()) }, enabled = canSubmit && !vm.testing) {
            if (vm.testing) CircularProgressIndicator(Modifier.height(18.dp), strokeWidth = 2.dp) else Text("Test connection")
        }
        if (!inUse) {
            Button(onClick = { vm.saveProvider(existing?.id, name, draft(), useNow = true); onDone() }, enabled = canSubmit) {
                Text("Save and use")
            }
        }
        val saveLabel = if (inUse) "Save and reload" else "Save"
        if (inUse) {
            Button(onClick = { vm.saveProvider(existing?.id, name, draft(), useNow = false); onDone() }, enabled = canSubmit) {
                Text(saveLabel)
            }
        } else {
            OutlinedButton(onClick = { vm.saveProvider(existing?.id, name, draft(), useNow = false); onDone() }, enabled = canSubmit) {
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
