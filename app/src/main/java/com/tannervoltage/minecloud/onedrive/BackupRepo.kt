package com.tannervoltage.minecloud.onedrive

import com.tannervoltage.minecloud.mc.World
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class BackupInfo(
    val id: String,
    val fileName: String,
    val size: Long,
    val lastModified: String,
) {
    val worldId: String get() = fileName.substringBefore("__", missingDelimiterValue = "")
    val worldName: String
        get() = fileName
            .substringAfter("__", missingDelimiterValue = "")
            .substringAfter("__", missingDelimiterValue = "")
            .removeSuffix(".tar.gz")
            .ifBlank { fileName }
}

class BackupRepo(
    private val graph: GraphClient,
    private val deviceFolder: String,
) {

    private fun devicePath(): String = "$APP_FOLDER/${deviceFolder}"

    suspend fun listBackups(): List<BackupInfo> =
        graph.listChildren(devicePath())
            .filter { it.name.endsWith(".tar.gz") }
            .map { BackupInfo(it.id, it.name, it.size, it.lastModified ?: "") }
            .sortedByDescending { it.lastModified }

    suspend fun upload(world: World, archive: File, onProgress: ((Int) -> Unit)? = null): BackupInfo {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
            .withZone(ZoneOffset.UTC)
            .format(Instant.now())
        val safeName = world.name.replace(Regex("[^A-Za-z0-9 ._-]"), "_").take(60).ifBlank { world.id }
        val fileName = "${world.id}__${stamp}__${safeName}.tar.gz"
        graph.uploadFile("$devicePath()/$fileName", archive, onProgress)
        return BackupInfo(id = "", fileName = fileName, size = archive.length(), lastModified = "")
    }

    suspend fun download(backup: BackupInfo, target: File, onProgress: ((Int) -> Unit)? = null) {
        graph.downloadFile("$devicePath()/${backup.fileName}", target, onProgress)
    }

    suspend fun delete(backup: BackupInfo) {
        graph.deleteItem(backup.id)
    }

    companion object {
        const val APP_FOLDER = "Apps/Minecloud_Mobile"
    }
}
