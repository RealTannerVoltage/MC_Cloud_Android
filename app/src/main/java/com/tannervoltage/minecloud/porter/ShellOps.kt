package com.tannervoltage.minecloud.porter

import eu.darken.porter.sdk.PorterConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

class ShellOps(private val connection: PorterConnection) {

    data class ExecResult(val exitCode: Int, val output: String, val errors: String)

    private suspend fun exec(vararg command: String): ExecResult {
        val result = try {
            connection.exec(*command)
        } catch (e: eu.darken.porter.sdk.PorterException) {
            throw OpsException("Porter refused or failed: ${e.message}", e)
        }
        return ExecResult(result.exitCode, result.output ?: "", result.errors.toString())
    }

    suspend fun execChecked(vararg command: String): String {
        val result = exec(*command)
        if (result.exitCode != 0) {
            throw OpsException("Command failed (${result.exitCode}): ${result.errors.ifBlank { result.output }}")
        }
        return result.output
    }

    suspend fun execShell(script: String): String = execChecked("sh", "-c", script)

    suspend fun streamToFile(command: List<String>, output: File) = withContext(Dispatchers.IO) {
        val process = try {
            connection.startProcess(*command.toTypedArray())
        } catch (e: eu.darken.porter.sdk.PorterException) {
            throw OpsException("Porter refused or failed: ${e.message}", e)
        }
        try {
            process.inputStream.use { input ->
                output.outputStream().use { out -> input.copyTo(out) }
            }
            val code = process.waitFor()
            if (code != 0) {
                val err = process.errorStream.bufferedReader().use { it.readText() }.take(500)
                throw OpsException("Command failed ($code): ${err.ifBlank { "no error output" }}")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            process.destroy()
            kotlin.coroutines.coroutineContext.ensureActive()
            throw e
        } finally {
            process.destroy()
        }
    }
}
