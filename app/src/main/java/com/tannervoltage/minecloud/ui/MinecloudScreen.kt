package com.tannervoltage.minecloud.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tannervoltage.minecloud.AppViewModel
import com.tannervoltage.minecloud.UiState
import com.tannervoltage.minecloud.mc.World
import com.tannervoltage.minecloud.onedrive.BackupInfo
import com.tannervoltage.minecloud.porter.PorterUi
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MinecloudApp(viewModel: AppViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Minecloud_Mobile") }) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            item { PorterCard(state, viewModel) }
            item { OneDriveCard(state, viewModel) }
            if (state.worlds.isNotEmpty()) {
                item { SectionHeader("Worlds on this device") }
                items(state.worlds, key = { "w-${it.id}" }) { world ->
                    WorldRow(world) { viewModel.backupWorld(world) }
                }
            }
            if (state.backups.isNotEmpty()) {
                item { SectionHeader("Backups in OneDrive") }
                items(state.backups, key = { "b-${it.id}" }) { backup ->
                    BackupRow(
                        backup = backup,
                        onRestore = { viewModel.askRestore(backup) },
                        onDelete = { viewModel.deleteBackup(backup) },
                    )
                }
            }
        }
    }

    state.confirmRestore?.let { backup ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissRestore() },
            title = { Text("Restore world?") },
            text = {
                Text("This replaces the current copy of \"${backup.worldName}\" on this device with the backup from OneDrive. Anything built since the backup is lost.")
            },
            confirmButton = {
                Button(onClick = { viewModel.restoreBackup(backup) }) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissRestore() }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun PorterCard(state: UiState, viewModel: AppViewModel) {
    Card(modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Porter (privileged access)", style = MaterialTheme.typography.titleMedium)
            when (val porter = state.porter) {
                is PorterUi.Disconnected -> {
                    Text(
                        state.setup.availabilityText ?: "Waiting for Porter\u2026",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (porter.openable(state)) {
                            Button(onClick = { viewModel.openPorter() }) { Text("Open Porter") }
                        }
                        OutlinedButton(onClick = { viewModel.refreshAvailability() }) { Text("Check setup") }
                    }
                }

                is PorterUi.Incompatible -> Text(
                    if (porter.serverTooOld) "This Porter version is too old. Update Porter."
                    else "Minecloud_Mobile needs an update to work with this Porter.",
                )

                is PorterUi.Connected -> {
                    if (!porter.granted) {
                        Text(
                            if (porter.permanentlyDenied) {
                                "Access was denied permanently. Grant it from Porter's own screen."
                            } else {
                                "Minecloud_Mobile needs Porter access to reach Minecraft's save data."
                            },
                        )
                        if (!porter.permanentlyDenied) {
                            Button(onClick = { viewModel.requestPorterPermission() }) { Text("Grant access") }
                        }
                    } else if (!porter.isRoot) {
                        Text("Connected via ADB identity. Minecraft's save data needs root: enable root in Porter.")
                    } else {
                        Text("Connected with root identity.")
                    }
                }
            }
        }
    }
}

private fun PorterUi.Disconnected.openable(state: UiState): Boolean = state.setup.installPackageName != null

@Composable
private fun OneDriveCard(state: UiState, viewModel: AppViewModel) {
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    Card(modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("OneDrive", style = MaterialTheme.typography.titleMedium)
            if (!state.onedriveConfigured) {
                Text(
                    "OneDrive is not configured yet. Register an Azure application and put its client id and signature hash into res/raw/msal_config.json (see the README).",
                )
            } else {
                Text(state.signedInEmail ?: "Not signed in.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.signedInEmail == null) {
                        Button(onClick = { activity?.let { viewModel.signIn(it) } }) { Text("Sign in") }
                    } else {
                        OutlinedButton(onClick = { viewModel.signOut() }) { Text("Sign out") }
                    }
                }
            }
            state.busy?.let { busy ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.progress != null) {
                        LinearProgressIndicator(
                            progress = { state.progress / 100f },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.weight(1f))
                    }
                    Text(busy, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(140.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp),
    )
}

@Composable
private fun WorldRow(world: World, onBackup: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp, 4.dp),
        colors = CardDefaults.cardColors(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(world.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "last played ${formatDate(world.lastModified)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = onBackup) { Text("Backup") }
        }
    }
}

@Composable
private fun BackupRow(backup: BackupInfo, onRestore: () -> Unit, onDelete: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(16.dp, 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(backup.worldName, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "${formatSize(backup.size)} \u00b7 ${formatIso(backup.lastModified)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = onRestore, modifier = Modifier.padding(end = 8.dp)) { Text("Restore") }
            TextButton(onClick = onDelete) { Text("Delete") }
        }
    }
}

private fun formatDate(epochSeconds: Long): String =
    if (epochSeconds <= 0) "unknown"
    else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochSeconds * 1000))

private fun formatIso(iso: String): String = try {
    val instant = java.time.Instant.parse(iso)
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date.from(instant))
} catch (e: Exception) {
    iso
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1 shl 20 -> "${bytes shr 20} MB"
    bytes >= 1 shl 10 -> "${bytes shr 10} KB"
    else -> "$bytes B"
}
