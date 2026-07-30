package com.example.watchfiles.fileops

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZipExtractionEngineTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val engine = ZipExtractionEngine()

    @Test
    fun extract_whenTargetIsNew_publishesArchiveContentsAndLeavesSourceUntouched() {
        val parent = temporaryFolder.newFolder("new-target").toPath()
        val source = createZip(parent.toFile(), "photos.zip", "nested/photo.txt" to "image", "readme.txt" to "read")

        val outcome = engine.extract(request(source, parent), ready(2, 9), OperationCancellation(), {})

        assertTrue(outcome is EngineOutcome.Completed)
        assertEquals("image", readText(parent.resolve("photos/nested/photo.txt")))
        assertEquals("read", readText(parent.resolve("photos/readme.txt")))
        assertTrue(Files.exists(source))
        assertNoTransactionDirectories(parent)
    }

    @Test
    fun extract_whenTargetExists_replacesItOnlyAfterNewContentsArePrepared() {
        val parent = temporaryFolder.newFolder("replacement").toPath()
        val source = createZip(parent.toFile(), "photos.zip", "new.txt" to "new")
        val oldTarget = parent.resolve("photos")
        Files.createDirectory(oldTarget)
        Files.write(oldTarget.resolve("old.txt"), "old".toByteArray())

        val outcome = engine.extract(request(source, parent), ready(1, 3), OperationCancellation(), {})

        assertTrue(outcome is EngineOutcome.Completed)
        assertEquals("new", readText(oldTarget.resolve("new.txt")))
        assertFalse(Files.exists(oldTarget.resolve("old.txt")))
        assertNoTransactionDirectories(parent)
    }

    @Test
    fun extract_whenCancelled_keepsExistingTargetAndCleansStagingDirectory() {
        val parent = temporaryFolder.newFolder("cancelled").toPath()
        val source = createZip(parent.toFile(), "photos.zip", "new.txt" to "x".repeat(128 * 1024))
        val oldTarget = parent.resolve("photos")
        Files.createDirectory(oldTarget)
        Files.write(oldTarget.resolve("old.txt"), "old".toByteArray())
        val cancellation = OperationCancellation()

        val outcome = engine.extract(request(source, parent), ready(1, 128 * 1024L), cancellation) {
            cancellation.request()
        }

        assertTrue(outcome is EngineOutcome.Cancelled)
        assertEquals("old", readText(oldTarget.resolve("old.txt")))
        assertFalse(Files.exists(oldTarget.resolve("new.txt")))
        assertNoTransactionDirectories(parent)
    }

    @Test
    fun scan_whenFreeSpaceIsBelowReserve_rejectsBeforeExtraction() = runTest {
        val parent = temporaryFolder.newFolder("space").toPath()
        val source = createZip(parent.toFile(), "photos.zip", "new.txt" to "new")
        val scanner = FileOperationScanner(usableSpace = { 0L })

        val outcome = scanner.scan(request(source, parent), OperationCancellation())

        assertEquals(
            "可用空间不足，无法安全解压",
            (outcome as ScanOutcome.Rejected).failure.userMessage,
        )
        assertFalse(Files.exists(parent.resolve("photos")))
    }

    private fun request(source: java.nio.file.Path, parent: java.nio.file.Path) =
        FileOperationRequest.transfer("test-task", FileOperationType.EXTRACT, listOf(source), parent)

    private fun ready(itemCount: Int, totalBytes: Long) = ScanOutcome.Ready(itemCount, totalBytes)

    private fun createZip(parent: File, name: String, vararg contents: Pair<String, String>): java.nio.file.Path {
        val source = File(parent, name)
        ZipOutputStream(source.outputStream()).use { output ->
            contents.forEach { (entryName, content) ->
                output.putNextEntry(ZipEntry(entryName))
                output.write(content.toByteArray())
                output.closeEntry()
            }
        }
        return source.toPath()
    }

    private fun assertNoTransactionDirectories(parent: java.nio.file.Path) {
        Files.list(parent).use { paths ->
            assertFalse(paths.anyMatch { it.fileName.toString().contains(".watchfiles-") })
        }
    }

    private fun readText(path: java.nio.file.Path): String = String(Files.readAllBytes(path))
}
