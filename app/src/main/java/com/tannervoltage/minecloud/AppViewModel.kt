package com.tannervoltage.minecloud

import android.app.Application
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tannervoltage.minecloud.mc.World
import com.tannervoltage.minecloud.mc.WorldRepository
import com.tannervoltage.minecloud.onedrive.BackupInfo
import com.tannervoltage.minecloud.onedrive.BackupRepo
import com.tannervoltage.minecloud.onedrive.GraphClient
import com.tannervoltage.minecloud.onedrive.OneDriveAuth
import com.tannervoltage.minecloud.porter.OpsException
import com.tannervoltage.minecloud.porter.PorterManager
import com.tannervoltage.minecloud.porter.PorterUi
import com.tannervoltage.minecloud.porter.ShellOps
import eu.darken.porter.sdk.PorterAvailability
import eu.darken.porter.sdk.PorterException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

data class SetupStatus(
    val availabilityText: String? = null,
    val installPackageName: String? = null,
)

data class UiState(
    val porter: PorterUi = PorterUi.Disconnected,
    val setup: SetupStatus = SetupStatus(),
    val signedInEmail: String? = null,
    val onedriveConfigured: Boolean = false,
    val worlds: List<World> = emptyList(),
    val backups: List<BackupInfo> = emptyList(),
    val busy: String? = null,
    val progress: Int? = null,
    val message: String? = null,
    val confirmRestore: BackupInfo? = null,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val porter = PorterManager(application, viewModelScope)
    private val auth = OneDriveAuth(application)

    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            porter.ui.collect { porterUi ->
                val previous = _state.value.porter
                _state.update { it.copy(porter = porterUi) }
                if (porterUi is PorterUi.Disconnected && previous !is PorterUi.Disconnected) {
                    refreshAvailability()
                }
                if (porterUi is PorterUi.Connected && porterUi.granted) {
                    refreshWorlds()
                }
            }
        }
        viewModelScope.launch {
            _state.update { it.copy(onedriveConfigured = auth.isConfigured) }
            refreshAccount()
        }
    }

    fun refreshAvailability() {
        viewModelScope.launch {
            val text = when (val availability = porter.checkAvailability()) {
                is PorterAvailability.Connected -> "Porter is running."
                is PorterAvailability.InstalledNotConnected ->
                    "Porter is installed but its service is not started. Open Porter and start it."
                PorterAvailability.NotInstalled -> "Porter is not installed. Install it from its GitHub releases page."
                is PorterAvailability.InstalledUnrecognized -> "An unrecognized app owns Porter's permission on this device."
                is PorterAvailability.Incompatible ->
                    if (availability.incompatibility.serverTooOld) {
                        "This Porter version is too old. Update Porter."
                    } else {
                        "Minecloud_Mobile needs an update to work with this Porter."
                    }
            }
            _state.update {
                it.copy(
                    setup = SetupStatus(
                        availabilityText = text,
                        installPackageName = (availability as? PorterAvailability.InstalledNotConnected)?.packageName,
                    )
                )
            }
        }
    }

    fun requestPorterPermission() {
        viewModelScope.launch {
            porter.requestPermission()
        }
    }

    fun openPorter() {
        val packageName = _state.value.setup.installPackageName ?: return
        val context = getApplication<Application>()
        context.packageManager.getLaunchIntentForPackage(packageName)?.let {
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(it)
        }
    }

    fun refreshWorlds() {
        val ops = currentOps()
        if (ops == null) {
            _state.update { it.copy(message = "Connect Porter and grant access first") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = "Reading worlds\u2026", progress = null) }
            try {
                val worlds = WorldRepository(ops).listWorlds()
                _state.update { it.copy(worlds = worlds, busy = null) }
            } catch (e: Exception) {
                if (e is PorterException || e is OpsException || e is IOException) {
                    _state.update { it.copy(busy = null, message = e.message) }
                } else {
                    _state.update { it.copy(busy = null) }
                    throw e
                }
            }
        }
    }

    fun signIn(activity: android.app.Activity) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "Signing in to OneDrive\u2026", progress = null) }
            try {
                auth.signIn(activity)
                refreshAccount()
                refreshBackups()
                _state.update { it.copy(busy = null, message = "Signed in to OneDrive") }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = e.message) }
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            try {
                auth.signOut()
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message) }
            }
            refreshAccount()
            _state.update { it.copy(backups = emptyList()) }
        }
    }

    private suspend fun refreshAccount() {
        val email = auth.signedInAccount()?.username
        _state.update { it.copy(signedInEmail = email) }
        if (email != null && auth.isConfigured) refreshBackups()
    }

    fun refreshBackups() {
        if (!auth.isConfigured) return
        val repo = backupRepo() ?: return
        viewModelScope.launch {
            try {
                val backups = repo.listBackups()
                _state.update { it.copy(backups = backups) }
            } catch (e: Exception) {
                _state.update { it.copy(message = "Could not list backups: ${e.message}") }
            }
        }
    }

    fun backupWorld(world: World) {
        val ops = currentOps() ?: return
        val repo = backupRepo() ?: run {
            _state.update { it.copy(message = "Sign in to OneDrive first") }
            return
        }
        viewModelScope.launch {
            val archive = File(getApplication<Application>().cacheDir, "minecloud_backup.tar.gz")
            try {
                _state.update { it.copy(busy = "Packing ${world.name}\u2026", progress = null) }
                WorldRepository(ops).packWorld(world.id, archive)
                _state.update { it.copy(busy = "Uploading ${world.name}\u2026", progress = 0) }
                repo.upload(world, archive) { pct ->
                    _state.update { it.copy(progress = pct) }
                }
                refreshBackups()
                _state.update { it.copy(busy = null, progress = null, message = "Backed up \"${world.name}\" to OneDrive") }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, progress = null, message = "Backup failed: ${e.message}") }
            } finally {
                archive.delete()
            }
        }
    }

    fun askRestore(backup: BackupInfo) {
        _state.update { it.copy(confirmRestore = backup) }
    }

    fun dismissRestore() {
        _state.update { it.copy(confirmRestore = null) }
    }

    fun restoreBackup(backup: BackupInfo) {
        _state.update { it.copy(confirmRestore = null) }
        val ops = currentOps() ?: return
        val repo = backupRepo() ?: return
        viewModelScope.launch {
            val archive = File(getApplication<Application>().cacheDir, "minecloud_restore.tar.gz")
            try {
                _state.update { it.copy(busy = "Downloading ${backup.worldName}\u2026", progress = 0) }
                repo.download(backup, archive) { pct ->
                    _state.update { it.copy(progress = pct) }
                }
                _state.update { it.copy(busy = "Restoring ${backup.worldName}\u2026", progress = null) }
                WorldRepository(ops).unpackWorld(archive, backup.worldId)
                refreshWorlds()
                _state.update { it.copy(busy = null, progress = null, message = "Restored \"${backup.worldName}\" from OneDrive") }
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, progress = null, message = "Restore failed: ${e.message}") }
            } finally {
                archive.delete()
            }
        }
    }

    fun deleteBackup(backup: BackupInfo) {
        val repo = backupRepo() ?: return
        viewModelScope.launch {
            try {
                repo.delete(backup)
                refreshBackups()
            } catch (e: Exception) {
                _state.update { it.copy(message = "Delete failed: ${e.message}") }
            }
        }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }

    private fun currentOps(): ShellOps? {
        val porterUi = _state.value.porter
        if (porterUi !is PorterUi.Connected || !porterUi.granted) return null
        return porter.currentConnection?.let(::ShellOps)
    }

    private fun backupRepo(): BackupRepo? {
        if (!auth.isConfigured) return null
        val context = getApplication<Application>()
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "device"
        val device = "${Build.MODEL.orEmpty().ifBlank { "Android" }}_${androidId.take(6)}"
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val graph = GraphClient { auth.silentToken() }
        return BackupRepo(graph, device)
    }
}
