package com.tannervoltage.minecloud.mc

import com.tannervoltage.minecloud.porter.OpsException
import com.tannervoltage.minecloud.porter.ShellOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class World(val id: String, val name: String, val lastModified: Long)

class WorldRepository(private val ops: ShellOps) {

    suspend fun listWorlds(): List<World> {
        val script = """
            for d in "$WORLDS_DIR"/*/; do
                [ -d "${'$'}d" ] || continue
                id=${'$'}{d%/}; id=${'$'}{id##*/}
                name=$(head -c 200 "$d/levelname.txt" 2>/dev/null | tr -d '\t\r\n|')
                m=$(stat -c %Y "$d" 2>/dev/null || echo 0)
                printf '%s\t%s\t%s\n' "$id" "$name" "$m"
            done
        """.trimIndent()
        val output = try {
            ops.execShell(script)
        } catch (e: OpsException) {
            throw OpsException(
                "Cannot read Minecraft worlds. This needs Porter running with root identity: ${e.message}",
                e,
            )
        }
        return output.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val parts = line.split('\t', limit = 3)
                if (parts.size < 3) return@mapNotNull null
                val id = parts[0]
                if (!WORLD_ID_REGEX.matches(id)) return@mapNotNull null
                World(
                    id = id,
                    name = parts[1].ifBlank { id },
                    lastModified = parts[2].toLongOrNull() ?: 0L,
                )
            }
            .sortedByDescending { it.lastModified }
            .toList()
    }

    suspend fun packWorld(worldId: String, target: File) {
        require(WORLD_ID_REGEX.matches(worldId)) { "Unsafe world id: $worldId" }
        ops.streamToFile(
            listOf("tar", "-czf", "-", "-C", WORLDS_DIR, worldId),
            target,
        )
    }

    suspend fun unpackWorld(archive: File, worldId: String) {
        require(WORLD_ID_REGEX.matches(worldId)) { "Unsafe world id: $worldId" }
        val archivePath = archive.absolutePath
        require(!archivePath.contains('\'')) { "Unsafe archive path" }
        ops.execShell(
            """
            set -e
            owner=$(stat -c %u:%g /data/data/com.mojang.minecraftpe)
            mkdir -p "$WORLDS_DIR"
            rm -rf "$WORLDS_DIR/.minecloud_tmp"
            mkdir -p "$WORLDS_DIR/.minecloud_tmp"
            tar -xzf '$archivePath' -C "$WORLDS_DIR/.minecloud_tmp"
            rm -rf "$WORLDS_DIR/$worldId"
            mv "$WORLDS_DIR/.minecloud_tmp/$worldId" "$WORLDS_DIR/$worldId"
            rm -rf "$WORLDS_DIR/.minecloud_tmp"
            chown -R "${'$'}owner" "$WORLDS_DIR/$worldId"
            chmod -R u+rwX "$WORLDS_DIR/$worldId"
            restorecon -R "$WORLDS_DIR/$worldId" 2>/dev/null || true
            """.trimIndent(),
        )
    }

    suspend fun worldsDirExists(): Boolean = withContext(Dispatchers.IO) {
        ops.execShell("[ -d \"$WORLDS_DIR\" ] && echo yes || echo no").trim() == "yes"
    }

    companion object {
        const val WORLDS_DIR = "/data/data/com.mojang.minecraftpe/files/games/com.mojang/minecraftWorlds"
        val WORLD_ID_REGEX = Regex("[A-Za-z0-9._-]+")
    }
}
