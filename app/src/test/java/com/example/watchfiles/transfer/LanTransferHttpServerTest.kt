package com.example.watchfiles.transfer

import java.net.InetAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LanTransferHttpServerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun upload_whenAuthorized_publishesCompletedFileWithoutTemporaryArtifacts() {
        val directory = temporaryFolder.newFolder("uploads").toPath()
        val received = mutableListOf<String>()
        val progress = mutableListOf<LanTransferProgress>()
        val server = LanTransferHttpServer(directory, "123456", received::add, {}, progress::add)
        val port = server.start()

        try {
            val response = request(
                port,
                "POST /upload?code=123456&name=hello.txt HTTP/1.1\r\nHost: watch\r\nContent-Length: 5\r\n\r\nhello",
            )

            assertTrue(response.startsWith("HTTP/1.1 201 Created"))
            assertEquals("hello", readText(directory.resolve("hello.txt")))
            assertEquals(listOf("hello.txt"), received)
            assertEquals(LanTransferDirection.UPLOAD, progress.first().direction)
            assertEquals(0L, progress.first().transferredBytes)
            assertEquals(5L, progress.last().transferredBytes)
            Files.list(directory).use { paths ->
                assertFalse(paths.anyMatch { it.fileName.toString().startsWith(".watchfiles-upload-") })
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun upload_whenNameUnsafeOrAlreadyExists_rejectsWithoutChangingDirectory() {
        val directory = temporaryFolder.newFolder("rejections").toPath()
        Files.write(directory.resolve("existing.txt"), "original".toByteArray(StandardCharsets.UTF_8))
        val server = LanTransferHttpServer(directory, "123456", {}, {}, {})
        val port = server.start()

        try {
            val traversalResponse = request(
                port,
                "POST /upload?code=123456&name=..%2Fescape.txt HTTP/1.1\r\nHost: watch\r\nContent-Length: 4\r\n\r\ndata",
            )
            val replacementResponse = request(
                port,
                "POST /upload?code=123456&name=existing.txt HTTP/1.1\r\nHost: watch\r\nContent-Length: 3\r\n\r\nnew",
            )

            assertTrue(traversalResponse.startsWith("HTTP/1.1 400 Bad Request"))
            assertTrue(replacementResponse.startsWith("HTTP/1.1 409 Conflict"))
            assertEquals("original", readText(directory.resolve("existing.txt")))
            assertFalse(Files.exists(directory.parent.resolve("escape.txt")))
        } finally {
            server.close()
        }
    }

    @Test
    fun download_whenAccessCodeIsValid_returnsOnlyDirectRegularFile() {
        val directory = temporaryFolder.newFolder("downloads").toPath()
        Files.write(directory.resolve("watch.txt"), "from-watch".toByteArray(StandardCharsets.UTF_8))
        val progress = mutableListOf<LanTransferProgress>()
        val server = LanTransferHttpServer(directory, "123456", {}, {}, progress::add)
        val port = server.start()

        try {
            val accepted = request(port, "GET /download?code=123456&name=watch.txt HTTP/1.1\r\nHost: watch\r\n\r\n")
            val denied = request(port, "GET /download?code=wrong&name=watch.txt HTTP/1.1\r\nHost: watch\r\n\r\n")

            assertTrue(accepted.startsWith("HTTP/1.1 200 OK"))
            assertTrue(accepted.endsWith("from-watch"))
            assertTrue(denied.startsWith("HTTP/1.1 403 Forbidden"))
            assertEquals(LanTransferDirection.DOWNLOAD, progress.first().direction)
            assertEquals(10L, progress.last().transferredBytes)
        } finally {
            server.close()
        }
    }

    @Test
    fun newAccessCode_alwaysHasSixDigits() {
        repeat(20) {
            assertTrue(newLanTransferAccessCode().matches(Regex("\\d{6}")))
        }
    }

    private fun request(port: Int, rawRequest: String): String = Socket(InetAddress.getLoopbackAddress(), port).use { socket ->
        socket.getOutputStream().write(rawRequest.toByteArray(StandardCharsets.UTF_8))
        socket.getOutputStream().flush()
        socket.shutdownOutput()
        socket.getInputStream().readBytes().toString(StandardCharsets.UTF_8)
    }

    private fun readText(path: java.nio.file.Path): String =
        Files.readAllBytes(path).toString(StandardCharsets.UTF_8)
}
