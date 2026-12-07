package com.tannervoltage.minecloud.onedrive

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Serializable
data class DriveItemDto(
    val id: String,
    val name: String,
    val size: Long = 0,
    val lastModifiedDateTime: String? = null,
)

@Serializable
private data class ChildrenDto(val value: List<DriveItemDto> = emptyList())

@Serializable
private data class UploadSessionDto(val uploadUrl: String)

data class GraphItem(val id: String, val name: String, val size: Long, val lastModified: String?)

class GraphClient(private val tokenProvider: suspend () -> String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : okhttp3.Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response)
            }
        })
    }

    private suspend fun call(request: Request): Response {
        val response = http.newCall(
            request.newBuilder()
                .header("Authorization", "Bearer ${tokenProvider()}")
                .build()
        ).await()
        if (!response.isSuccessful) {
            val body = try {
                response.body?.string()?.take(300)
            } catch (e: Exception) {
                null
            }
            response.close()
            throw IOException("Graph error ${response.code}: ${body ?: response.message}")
        }
        return response
    }

    private fun drivePath(path: String): String =
        path.split('/').filter { it.isNotBlank() }.joinToString("/") { segment ->
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }

    suspend fun listChildren(path: String): List<GraphItem> {
        val response = call(
            Request.Builder()
                .url("$GRAPH_ROOT/drive/root:/${drivePath(path)}:/children?\$select=id,name,size,lastModifiedDateTime")
                .get()
                .build()
        )
        val dto = response.use { json.decodeFromString(ChildrenDto.serializer(), it.body!!.string()) }
        return dto.value.map { GraphItem(it.id, it.name, it.size, it.lastModifiedDateTime) }
    }

    suspend fun uploadFile(path: String, file: File, onProgress: ((Int) -> Unit)? = null) {
        val sessionResponse = call(
            Request.Builder()
                .url("$GRAPH_ROOT/drive/root:/${drivePath(path)}:/createUploadSession")
                .post(
                    """{"item":{"@microsoft.graph.conflictBehavior":"replace"}}"""
                        .toRequestBody("application/json".toMediaType())
                )
                .build()
        )
        val uploadUrl = sessionResponse.use {
            json.decodeFromString(UploadSessionDto.serializer(), it.body!!.string()).uploadUrl
        }

        val total = file.length()
        if (total == 0L) {
            call(Request.Builder().url(uploadUrl).put(ByteArray(0).toRequestBody(null)).build()).use { }
            onProgress?.invoke(100)
            return
        }

        val chunkSize = 5L * 1024 * 1024
        file.inputStream().buffered().use { input ->
            var start = 0L
            while (start < total) {
                val end = minOf(start + chunkSize, total) - 1
                val buffer = ByteArray((end - start + 1).toInt())
                var offset = 0
                while (offset < buffer.size) {
                    val read = input.read(buffer, offset, buffer.size - offset)
                    if (read < 0) throw EOFException("File shrank during upload")
                    offset += read
                }
                val request = Request.Builder()
                    .url(uploadUrl)
                    .header("Content-Range", "bytes $start-$end/$total")
                    .put(buffer.toRequestBody(null, 0, buffer.size))
                    .build()
                http.newCall(request).await().use { response ->
                    if (response.code !in UPLOAD_OK_CODES) {
                        val body = try {
                            response.body?.string()?.take(300)
                        } catch (e: Exception) {
                            null
                        }
                        throw IOException("Upload failed ${response.code}: ${body ?: response.message}")
                    }
                }
                start = end + 1
                onProgress?.invoke(((start * 100) / total).toInt())
            }
        }
    }

    suspend fun downloadFile(path: String, target: File, onProgress: ((Int) -> Unit)? = null) {
        val response = call(
            Request.Builder()
                .url("$GRAPH_ROOT/drive/root:/${drivePath(path)}:/content")
                .get()
                .build()
        )
        response.use { resp ->
            val body = resp.body ?: throw IOException("Empty download response")
            val total = body.contentLength()
            body.byteStream().use { input ->
                target.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (total > 0) onProgress?.invoke(((copied * 100) / total).toInt())
                    }
                }
            }
        }
    }

    suspend fun deleteItem(id: String) {
        call(Request.Builder().url("$GRAPH_ROOT/drive/items/$id").delete().build()).use { }
    }

    companion object {
        private const val GRAPH_ROOT = "https://graph.microsoft.com/v1.0"
        private val UPLOAD_OK_CODES = listOf(200, 201, 202, 416)
    }
}
