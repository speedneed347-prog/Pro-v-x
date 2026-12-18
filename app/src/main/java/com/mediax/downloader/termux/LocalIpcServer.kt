package com.mediax.downloader.termux

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

data class IpcEvent(
    val stage: String,
    val status: String,
    val progressPercent: Float?,
    val speedText: String?,
    val etaText: String?,
    val message: String,
    val rawLine: String? = null
)

/**
 * Localhost-only (127.0.0.1) authenticated IPC server for receiving:
 * - Unlimited-size yt-dlp JSON metadata (/metadata)
 * - Real-time yt-dlp / FFmpeg / FFprobe progress events (/event)
 * - FFprobe verification JSON (/probe)
 * - Verified media file streams saved directly into MediaX private storage (/upload)
 */
class LocalIpcServer(
    private val destinationFile: File? = null,
    private val onEvent: suspend (IpcEvent) -> Unit = {}
) : Closeable {

    val token: String = generateToken()
    private val serverSocket: ServerSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = serverSocket.localPort

    @Volatile
    var metadataJson: String? = null
        private set

    @Volatile
    var verboseLog: String? = null
        private set

    @Volatile
    var ffprobeJson: String? = null
        private set

    @Volatile
    var uploadedBytes: Long = 0L
        private set

    @Volatile
    var uploadError: String? = null
        private set

    private var acceptJob: Job? = null

    fun start(scope: CoroutineScope) {
        acceptJob = scope.launch(Dispatchers.IO) {
            while (isActive && !serverSocket.isClosed) {
                try {
                    val client = serverSocket.accept()
                    launch(Dispatchers.IO) { handleClient(client) }
                } catch (_: Exception) {
                    if (serverSocket.isClosed) break
                }
            }
        }
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            val input = BufferedInputStream(s.getInputStream())
            val headerBytes = readHeaders(input) ?: return
            val headerText = headerBytes.toString(Charsets.UTF_8)
            val lines = headerText.split("\r\n")
            if (lines.isEmpty()) return

            val requestParts = lines[0].split(" ")
            if (requestParts.size < 2) return
            val path = requestParts[1]

            val headers = mutableMapOf<String, String>()
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx > 0) {
                    val key = lines[i].substring(0, idx).trim().lowercase()
                    val value = lines[i].substring(idx + 1).trim()
                    headers[key] = value
                }
            }

            if (headers["x-mediax-token"] != token) {
                writeHttpResponse(s, 403, "Forbidden")
                return
            }

            val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L

            when (path) {
                "/event" -> {
                    val body = readExactBytes(input, contentLength).toString(Charsets.UTF_8)
                    val obj = JSONObject(body)
                    val event = IpcEvent(
                        stage = obj.optString("stage", ""),
                        status = obj.optString("status", "RUNNING"),
                        progressPercent = if (obj.has("progress") && !obj.isNull("progress")) {
                            obj.optDouble("progress").toFloat().coerceIn(0f, 100f)
                        } else null,
                        speedText = obj.optString("speed").takeIf { it.isNotBlank() },
                        etaText = obj.optString("eta").takeIf { it.isNotBlank() },
                        message = obj.optString("message", ""),
                        rawLine = obj.optString("raw").takeIf { it.isNotBlank() }
                    )
                    onEvent(event)
                    writeHttpResponse(s, 200, "OK")
                }

                "/metadata" -> {
                    metadataJson = readExactBytes(input, contentLength).toString(Charsets.UTF_8)
                    writeHttpResponse(s, 200, "OK")
                }

                "/verbose_log" -> {
                    verboseLog = readExactBytes(input, contentLength).toString(Charsets.UTF_8)
                    writeHttpResponse(s, 200, "OK")
                }

                "/probe" -> {
                    ffprobeJson = readExactBytes(input, contentLength).toString(Charsets.UTF_8)
                    writeHttpResponse(s, 200, "OK")
                }

                "/upload" -> {
                    val target = destinationFile
                    if (target == null) {
                        writeHttpResponse(s, 400, "No destination file configured")
                        return
                    }
                    target.parentFile?.mkdirs()
                    val tempPart = File(target.parentFile, "${target.name}.ipc_tmp")
                    try {
                        var total = 0L
                        val buffer = ByteArray(64 * 1024)
                        FileOutputStream(tempPart).use { out ->
                            while (total < contentLength) {
                                val toRead = minOf(buffer.size.toLong(), contentLength - total).toInt()
                                val read = input.read(buffer, 0, toRead)
                                if (read <= 0) break
                                out.write(buffer, 0, read)
                                total += read
                            }
                            out.fd.sync()
                        }
                        if (total != contentLength || total <= 0L) {
                            uploadError = "Incomplete file transfer ($total / $contentLength bytes)"
                            tempPart.delete()
                            writeHttpResponse(s, 500, "Incomplete transfer")
                        } else {
                            if (target.exists()) target.delete()
                            if (!tempPart.renameTo(target)) {
                                tempPart.copyTo(target, overwrite = true)
                                tempPart.delete()
                            }
                            uploadedBytes = total
                            writeHttpResponse(s, 200, "OK")
                        }
                    } catch (e: Exception) {
                        uploadError = e.message ?: "Upload stream failed"
                        tempPart.delete()
                        writeHttpResponse(s, 500, "Upload error")
                    }
                }

                else -> writeHttpResponse(s, 404, "Not Found")
            }
        }
    }

    private fun readHeaders(input: InputStream): ByteArray? {
        val baos = ByteArrayOutputStream()
        var state = 0
        while (true) {
            val b = input.read()
            if (b == -1) return null
            baos.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) return baos.toByteArray()
            if (baos.size() > 32 * 1024) return null
        }
    }

    private fun readExactBytes(input: InputStream, contentLength: Long): ByteArray {
        val baos = ByteArrayOutputStream(contentLength.coerceAtMost(1024 * 1024).toInt().coerceAtLeast(0))
        val buffer = ByteArray(16 * 1024)
        var remaining = contentLength
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read <= 0) break
            baos.write(buffer, 0, read)
            remaining -= read
        }
        return baos.toByteArray()
    }

    private fun writeHttpResponse(socket: Socket, code: Int, text: String) {
        val body = text.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $code $text\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(headers.toByteArray(Charsets.UTF_8))
            write(body)
            flush()
        }
    }

    override fun close() {
        acceptJob?.cancel()
        runCatching { serverSocket.close() }
    }

    companion object {
        private fun generateToken(): String {
            val bytes = ByteArray(24)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
