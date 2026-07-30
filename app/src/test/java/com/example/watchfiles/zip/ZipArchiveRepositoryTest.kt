package com.example.watchfiles.zip

import java.io.File
import java.nio.file.Paths
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZipArchiveRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val repository = ZipArchiveRepository()

    @Test
    fun inspect_whenZipHasImplicitDirectories_buildsBrowsableTree() {
        val file = createZip(
            "implicit.zip",
            "notes/today.txt" to "watch files",
            "root.txt" to "root",
        )

        val result = repository.inspectBlocking(file.toPath())

        assertTrue(result is ZipArchiveInspection.Success)
        val contents = (result as ZipArchiveInspection.Success).contents
        assertEquals(2, contents.summary.entryCount)
        assertEquals(15L, contents.summary.uncompressedSizeBytes)
        assertEquals(listOf("notes", "root.txt", "today.txt"), contents.entries.map { it.name }.sorted())
        val notes = contents.entries.single { it.path == "notes" }
        val today = contents.entries.single { it.path == "notes/today.txt" }
        assertTrue(notes.isDirectory)
        assertEquals("notes", today.parentPath)
        assertFalse(today.isDirectory)
        assertEquals(listOf("notes", "root.txt"), contents.entriesInDirectory("").map { it.name })
    }

    @Test
    fun inspect_whenArchiveContainsTraversalPath_rejectsWholeArchive() {
        val file = createZip("traversal.zip", "../escape.txt" to "no")

        val result = repository.inspectBlocking(file.toPath())

        assertEquals("ZIP 包含不安全的条目路径", (result as ZipArchiveInspection.Failure).userMessage)
    }

    @Test
    fun inspect_whenCentralDirectoryMarksEntryEncrypted_rejectsArchive() {
        val file = createZip("encrypted.zip", "note.txt" to "secret")
        val bytes = file.readBytes()
        val centralDirectory = bytes.indices.first { index ->
            index + 4 <= bytes.size &&
                bytes[index] == 0x50.toByte() &&
                bytes[index + 1] == 0x4b.toByte() &&
                bytes[index + 2] == 0x01.toByte() &&
                bytes[index + 3] == 0x02.toByte()
        }
        bytes[centralDirectory + 8] = (bytes[centralDirectory + 8].toInt() or 1).toByte()
        file.writeBytes(bytes)

        val result = repository.inspectBlocking(file.toPath())

        assertEquals("不支持加密 ZIP", (result as ZipArchiveInspection.Failure).userMessage)
    }

    @Test
    fun inspect_whenArchiveExceedsEntryLimit_rejectsArchive() {
        val file = temporaryFolder.newFile("many.zip")
        ZipOutputStream(file.outputStream()).use { output ->
            repeat(MAX_ZIP_ENTRY_COUNT + 1) { index ->
                output.putNextEntry(ZipEntry("item-$index.txt"))
                output.closeEntry()
            }
        }

        val result = repository.inspectBlocking(file.toPath())

        assertEquals("压缩包条目超过 5,000 项，无法安全浏览", (result as ZipArchiveInspection.Failure).userMessage)
    }

    @Test
    fun identifiesZipExtensionWithoutClassifyingOtherArchivesAsZip() {
        assertTrue(isZipFile(Paths.get("archive.ZIP")))
        assertFalse(isZipFile(Paths.get("archive.jar")))
    }

    private fun createZip(name: String, vararg entries: Pair<String, String>): File {
        val file = temporaryFolder.newFile(name)
        ZipOutputStream(file.outputStream()).use { output ->
            entries.forEach { (entryName, content) ->
                output.putNextEntry(ZipEntry(entryName))
                output.write(content.toByteArray())
                output.closeEntry()
            }
        }
        return file
    }
}
