package com.example.watchfiles.transfer

import com.example.watchfiles.device.formatBytes
import com.example.watchfiles.fileops.FileNameRules
import com.example.watchfiles.fileops.FileNameValidation
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.SecureRandom
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import java.util.stream.Collectors

internal class LanTransferHttpServer(
    private val targetDirectory: Path,
    private val accessCode: String,
    private val onFileReceived: (String) -> Unit,
    private val onUploadFailure: (String) -> Unit,
    private val onTransferProgress: (LanTransferProgress) -> Unit,
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val clients = Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private val uploadLock = ReentrantLock()
    private lateinit var serverSocket: ServerSocket
    private var acceptFuture: Future<*>? = null

    fun start(): Int {
        check(Files.isDirectory(targetDirectory) && Files.isWritable(targetDirectory)) {
            "目标文件夹不可写"
        }
        serverSocket = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(0))
        }
        acceptFuture = executor.submit {
            while (!closed.get()) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                clients += client
                executor.execute {
                    client.use {
                        runCatching { handleClient(it) }
                    }
                    clients -= client
                }
            }
        }
        return serverSocket.localPort
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { serverSocket.close() }
        clients.forEach { client -> runCatching { client.close() } }
        acceptFuture?.cancel(true)
        executor.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.soTimeout = SOCKET_TIMEOUT_MS
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        val request = readRequest(input) ?: return
        val query = parseQuery(request.uri.rawQuery)
        when {
            request.method == "GET" && request.uri.rawPath == "/" -> {
                if (isAuthorized(query)) {
                    writeHtml(output, HTTP_OK, "OK", browserPage(queryValue(query, "code").orEmpty()))
                } else {
                    writeHtml(output, HTTP_OK, "OK", loginPage())
                }
            }

            request.method == "GET" && request.uri.rawPath == "/download" -> {
                if (!isAuthorized(query)) {
                    writeText(output, HTTP_FORBIDDEN, "Forbidden", "访问码无效")
                } else {
                    download(output, queryValue(query, "name"))
                }
            }

            request.method == "POST" && request.uri.rawPath == "/upload" -> {
                if (!isAuthorized(query)) {
                    writeText(output, HTTP_FORBIDDEN, "Forbidden", "访问码无效")
                } else {
                    upload(input, output, queryValue(query, "name"), request.headers["content-length"])
                }
            }

            else -> writeText(output, HTTP_NOT_FOUND, "Not Found", "未找到请求的功能")
        }
    }

    private fun download(output: BufferedOutputStream, name: String?) {
        val source = safeTarget(name)
        if (source == null || !Files.isRegularFile(source, NOFOLLOW_LINKS)) {
            writeText(output, HTTP_NOT_FOUND, "Not Found", "文件不存在或不可下载")
            return
        }
        val size = runCatching { Files.size(source) }.getOrNull()
        if (size == null) {
            writeText(output, HTTP_INTERNAL_ERROR, "Internal Server Error", "无法读取文件")
            return
        }
        val encodedName = urlEncode(source.fileName.toString())
        writeHeaders(
            output = output,
            status = HTTP_OK,
            reason = "OK",
            contentType = "application/octet-stream",
            contentLength = size,
            extraHeaders = listOf(
                "Content-Disposition" to "attachment; filename*=UTF-8''$encodedName",
            ),
        )
        val progress = TransferProgressReporter(
            direction = LanTransferDirection.DOWNLOAD,
            fileName = source.fileName.toString(),
            totalBytes = size,
            onProgress = onTransferProgress,
        )
        progress.report(0L)
        Files.newInputStream(source).use { sourceInput ->
            copyExactly(sourceInput, output, size, progress)
        }
        output.flush()
    }

    private fun upload(
        input: BufferedInputStream,
        output: BufferedOutputStream,
        requestedName: String?,
        contentLengthHeader: String?,
    ) {
        if (!uploadLock.tryLock()) {
            writeText(output, HTTP_CONFLICT, "Conflict", "手表正在接收另一个文件，请稍后重试")
            return
        }
        try {
            val target = safeTarget(requestedName)
            if (target == null) {
                writeText(output, HTTP_BAD_REQUEST, "Bad Request", "文件名无效")
                return
            }
            val contentLength = contentLengthHeader?.toLongOrNull()
            if (contentLength == null || contentLength < 0) {
                writeText(output, HTTP_LENGTH_REQUIRED, "Length Required", "需要提供文件大小")
                return
            }
            if (contentLength > MAX_LAN_TRANSFER_FILE_BYTES) {
                writeText(output, HTTP_PAYLOAD_TOO_LARGE, "Payload Too Large", "单个文件不能超过 512 MiB")
                return
            }
            if (Files.exists(target, NOFOLLOW_LINKS)) {
                writeText(output, HTTP_CONFLICT, "Conflict", "手表中已存在同名文件，不会覆盖")
                return
            }
            val availableSpace = runCatching { Files.getFileStore(targetDirectory).usableSpace }.getOrNull()
            if (availableSpace != null && contentLength > (availableSpace - LAN_TRANSFER_SPACE_RESERVE_BYTES).coerceAtLeast(0L)) {
                writeText(output, HTTP_INSUFFICIENT_STORAGE, "Insufficient Storage", "可用空间不足，无法安全接收")
                return
            }

            val staging = targetDirectory.resolve(".watchfiles-upload-${UUID.randomUUID()}")
            var published = false
            val progress = TransferProgressReporter(
                direction = LanTransferDirection.UPLOAD,
                fileName = target.fileName.toString(),
                totalBytes = contentLength,
                onProgress = onTransferProgress,
            )
            try {
                progress.report(0L)
                Files.newOutputStream(staging, CREATE_NEW, WRITE).use { stagingOutput ->
                    copyExactly(input, stagingOutput, contentLength, progress)
                }
                try {
                    Files.move(staging, target, ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(staging, target)
                }
                published = true
                onFileReceived(target.fileName.toString())
                writeText(output, HTTP_CREATED, "Created", "已接收 ${target.fileName}")
            } catch (error: UploadException) {
                onUploadFailure(error.userMessage)
                writeText(output, error.status, error.reason, error.userMessage)
            } catch (error: Exception) {
                onUploadFailure("接收文件失败")
                writeText(output, HTTP_INTERNAL_ERROR, "Internal Server Error", "接收文件失败")
            } finally {
                if (!published) runCatching { Files.deleteIfExists(staging) }
            }
        } finally {
            uploadLock.unlock()
        }
    }

    private fun copyExactly(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        byteCount: Long,
        progress: TransferProgressReporter,
    ) {
        val buffer = ByteArray(DEFAULT_BUFFER_BYTES)
        var remaining = byteCount
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) {
                throw UploadException(HTTP_BAD_REQUEST, "Bad Request", "上传内容不完整")
            }
            output.write(buffer, 0, read)
            remaining -= read
            progress.report(byteCount - remaining)
        }
    }

    private fun browserPage(code: String): String {
        val fileRows = runCatching {
            Files.list(targetDirectory).use { paths ->
                paths.filter { Files.isRegularFile(it, NOFOLLOW_LINKS) }
                    .sorted { left, right -> left.fileName.toString().compareTo(right.fileName.toString(), ignoreCase = true) }
                    .limit(MAX_LISTED_FILES.toLong())
                    .collect(Collectors.toList())
                    .map { path ->
                        val name = path.fileName.toString()
                        val encodedName = urlEncode(name)
                        "<li><a href=\"/download?code=${urlEncode(code)}&amp;name=$encodedName\">${htmlEscape(name)}</a> <small>${formatBytes(Files.size(path))}</small></li>"
                    }
            }
        }.getOrDefault(emptyList())
        val rows = if (fileRows.isEmpty()) "<li>当前文件夹没有可下载的普通文件。</li>" else fileRows.joinToString("")
        return """
            <!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>WatchFiles 局域网传输</title><style>body{font-family:sans-serif;max-width:680px;margin:32px auto;padding:0 16px;color:#222}button,input{font-size:16px;margin:8px 0}small{color:#666}#status{white-space:pre-wrap}</style>
            <h1>WatchFiles 局域网传输</h1><p>目标文件夹：<code>${htmlEscape(targetDirectory.toString())}</code></p>
            <p>上传不会覆盖同名文件；单个文件最大 512 MiB。</p><input id="files" type="file" multiple><br><button onclick="uploadFiles()">上传到手表</button><p id="status"></p>
            <h2>下载当前文件夹</h2><ul>$rows</ul>
            <script>const code=${javascriptString(code)};async function uploadFiles(){const files=document.getElementById('files').files;const out=document.getElementById('status');for(const file of files){out.textContent='正在上传 '+file.name;const u='/upload?code='+encodeURIComponent(code)+'&name='+encodeURIComponent(file.name);const r=await fetch(u,{method:'POST',body:file});const t=await r.text();if(!r.ok){out.textContent=file.name+'：'+t;return;}}out.textContent='上传完成，正在刷新…';location.reload();}</script>
            </html>
        """.trimIndent()
    }

    private fun loginPage(): String = """
        <!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>WatchFiles 局域网传输</title><style>body{font-family:sans-serif;max-width:480px;margin:32px auto;padding:0 16px}input,button{font-size:18px;margin:8px 0}</style>
        <h1>WatchFiles 局域网传输</h1><p>请输入手表上显示的 6 位访问码。</p><form method="get"><input name="code" inputmode="numeric" maxlength="6" autofocus><br><button type="submit">继续</button></form></html>
    """.trimIndent()

    private fun safeTarget(name: String?): Path? {
        if (name == null || name.length > MAX_FILE_NAME_CHARS || FileNameRules.validate(name) !is FileNameValidation.Valid) {
            return null
        }
        val normalizedDirectory = targetDirectory.toAbsolutePath().normalize()
        val resolved = normalizedDirectory.resolve(name).normalize()
        return resolved.takeIf { it.parent == normalizedDirectory }
    }

    private fun isAuthorized(query: Map<String, List<String>>): Boolean =
        queryValue(query, "code") == accessCode

    private fun readRequest(input: BufferedInputStream): HttpRequest? {
        val requestLine = readLine(input) ?: return null
        val parts = requestLine.split(' ', limit = 3)
        if (parts.size != 3 || parts[2] !in setOf("HTTP/1.0", "HTTP/1.1")) return null
        val uri = runCatching { URI(parts[1]) }.getOrNull() ?: return null
        val headers = LinkedHashMap<String, String>()
        repeat(MAX_HEADER_COUNT) {
            val line = readLine(input) ?: return null
            if (line.isEmpty()) return HttpRequest(parts[0], uri, headers)
            val separator = line.indexOf(':')
            if (separator <= 0) return null
            headers[line.substring(0, separator).trim().lowercase()] = line.substring(separator + 1).trim()
        }
        return null
    }

    private fun readLine(input: BufferedInputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (buffer.size() <= MAX_HEADER_LINE_BYTES) {
            val next = input.read()
            if (next < 0) return if (buffer.size() == 0) null else buffer.toString(StandardCharsets.UTF_8.name())
            if (next == '\n'.code) return buffer.toString(StandardCharsets.UTF_8.name())
            if (next != '\r'.code) buffer.write(next)
        }
        return null
    }

    private fun parseQuery(rawQuery: String?): Map<String, List<String>> {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        return rawQuery.split('&').fold(LinkedHashMap<String, List<String>>()) { values, item ->
            val split = item.indexOf('=')
            val key = urlDecode(if (split >= 0) item.substring(0, split) else item)
            val value = urlDecode(if (split >= 0) item.substring(split + 1) else "")
            values.apply { put(key, get(key).orEmpty() + value) }
        }
    }

    private fun queryValue(query: Map<String, List<String>>, name: String): String? = query[name]?.lastOrNull()

    private fun writeHtml(output: BufferedOutputStream, status: Int, reason: String, page: String) =
        writeResponse(output, status, reason, "text/html; charset=utf-8", page.toByteArray(StandardCharsets.UTF_8))

    private fun writeText(output: BufferedOutputStream, status: Int, reason: String, message: String) =
        writeResponse(output, status, reason, "text/plain; charset=utf-8", message.toByteArray(StandardCharsets.UTF_8))

    private fun writeResponse(output: BufferedOutputStream, status: Int, reason: String, contentType: String, body: ByteArray) {
        writeHeaders(output, status, reason, contentType, body.size.toLong())
        output.write(body)
        output.flush()
    }

    private fun writeHeaders(
        output: BufferedOutputStream,
        status: Int,
        reason: String,
        contentType: String,
        contentLength: Long,
        extraHeaders: List<Pair<String, String>> = emptyList(),
    ) {
        val headers = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: $contentLength\r\n")
            append("Connection: close\r\n")
            append("Cache-Control: no-store\r\n")
            extraHeaders.forEach { (name, value) -> append("$name: $value\r\n") }
            append("\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))
    }

    private data class HttpRequest(
        val method: String,
        val uri: URI,
        val headers: Map<String, String>,
    )

    private data class UploadException(
        val status: Int,
        val reason: String,
        val userMessage: String,
    ) : IOException(userMessage)

    private class TransferProgressReporter(
        private val direction: LanTransferDirection,
        private val fileName: String,
        private val totalBytes: Long,
        private val onProgress: (LanTransferProgress) -> Unit,
    ) {
        private var lastReportedBytes = -PROGRESS_BYTE_INTERVAL
        private var lastReportedAtNanos = 0L

        fun report(transferredBytes: Long) {
            val now = System.nanoTime()
            val shouldReport = transferredBytes == 0L ||
                transferredBytes >= totalBytes ||
                transferredBytes - lastReportedBytes >= PROGRESS_BYTE_INTERVAL ||
                now - lastReportedAtNanos >= PROGRESS_TIME_INTERVAL_NANOS
            if (!shouldReport) return
            lastReportedBytes = transferredBytes
            lastReportedAtNanos = now
            onProgress(
                LanTransferProgress(
                    direction = direction,
                    fileName = fileName,
                    transferredBytes = transferredBytes,
                    totalBytes = totalBytes,
                ),
            )
        }
    }

    private companion object {
        private const val HTTP_OK = 200
        private const val HTTP_CREATED = 201
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val HTTP_LENGTH_REQUIRED = 411
        private const val HTTP_PAYLOAD_TOO_LARGE = 413
        private const val HTTP_INSUFFICIENT_STORAGE = 507
        private const val HTTP_INTERNAL_ERROR = 500
        private const val SOCKET_TIMEOUT_MS = 30_000
        private const val MAX_HEADER_COUNT = 32
        private const val MAX_HEADER_LINE_BYTES = 8 * 1024
        private const val DEFAULT_BUFFER_BYTES = 32 * 1024
        private const val PROGRESS_BYTE_INTERVAL = 128L * 1024L
        private const val PROGRESS_TIME_INTERVAL_NANOS = 250_000_000L
        private const val MAX_FILE_NAME_CHARS = 128
        private const val MAX_LISTED_FILES = 200

        private fun urlDecode(value: String): String = URLDecoder.decode(value, StandardCharsets.UTF_8.name())

        private fun urlEncode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

        private fun htmlEscape(value: String): String = buildString {
            value.forEach { character ->
                append(
                    when (character) {
                        '&' -> "&amp;"
                        '<' -> "&lt;"
                        '>' -> "&gt;"
                        '"' -> "&quot;"
                        '\'' -> "&#39;"
                        else -> character
                    },
                )
            }
        }

        private fun javascriptString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}

internal fun newLanTransferAccessCode(random: SecureRandom = SecureRandom()): String =
    random.nextInt(1_000_000).toString().padStart(6, '0')
