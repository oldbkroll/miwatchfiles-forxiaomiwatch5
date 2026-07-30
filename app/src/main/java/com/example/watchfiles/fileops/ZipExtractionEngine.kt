package com.example.watchfiles.fileops

import com.example.watchfiles.zip.ZipArchiveInspection
import com.example.watchfiles.zip.ZipArchiveRepository
import com.example.watchfiles.zip.zipExtractionDirectoryName
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.zip.ZipFile

class ZipExtractionEngine {
    private val archiveRepository = ZipArchiveRepository()
    fun extract(
        request: FileOperationRequest,
        scan: ScanOutcome.Ready,
        cancellation: OperationCancellation,
        onProgress: (OperationProgress) -> Unit,
    ): EngineOutcome {
        val source = request.sources.singleOrNull()
            ?: return failed(null, "一次只能解压一个 ZIP 文件")
        val targetParent = request.targetDirectory
            ?: return failed(source, "缺少解压目标目录")
        var staging: Path? = null
        return try {
            cancellation.throwIfRequested()
            val contents = when (val inspection = archiveRepository.inspectBlocking(source)) {
                is ZipArchiveInspection.Success -> inspection.contents
                is ZipArchiveInspection.Failure -> return failed(source, inspection.userMessage)
            }
            val target = targetParent.resolve(zipExtractionDirectoryName(source))
            val required = Math.addExact(contents.summary.uncompressedSizeBytes, ZIP_EXTRACTION_SPACE_RESERVE_BYTES)
            val available = runCatching { Files.getFileStore(targetParent).usableSpace }.getOrNull()
            if (available != null && available < required) {
                return failed(targetParent, "可用空间不足，无法安全解压")
            }

            staging = targetParent.resolve(".${target.fileName}.watchfiles-extract-${request.taskId}")
            if (Files.exists(staging, NOFOLLOW_LINKS)) throw FileAlreadyExistsException(staging.toString())
            Files.createDirectory(staging)
            var processedItems = 0
            var processedBytes = 0L
            ZipFile(source.toFile()).use { archive ->
                val entries = archive.entries()
                while (entries.hasMoreElements()) {
                    cancellation.throwIfRequested()
                    val entry = entries.nextElement()
                    val entryTarget = staging.resolve(entry.name).normalize()
                    if (!entryTarget.startsWith(staging)) throw IOException("ZIP 条目路径不安全")
                    if (entry.isDirectory) {
                        Files.createDirectories(entryTarget)
                    } else {
                        val parent = entryTarget.parent ?: throw IOException("ZIP 条目路径无效")
                        Files.createDirectories(parent)
                        archive.getInputStream(entry).use { input ->
                            Files.newOutputStream(entryTarget, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { output ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                while (true) {
                                    cancellation.throwIfRequested()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                    processedBytes = Math.addExact(processedBytes, count.toLong())
                                    onProgress(
                                        OperationProgress(
                                            entry.name,
                                            processedItems,
                                            scan.itemCount,
                                            processedBytes,
                                            scan.totalBytes,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    processedItems += 1
                    onProgress(
                        OperationProgress(
                            entry.name,
                            processedItems,
                            scan.itemCount,
                            processedBytes,
                            scan.totalBytes,
                        ),
                    )
                }
            }
            cancellation.throwIfRequested()
            publish(staging, target, request.taskId)
            staging = null
            EngineOutcome.Completed(FileOperationResult(completedItems = 1, failedItems = 0))
        } catch (_: OperationCancelledException) {
            cleanup(staging)
            EngineOutcome.Cancelled(FileOperationResult(completedItems = 0, failedItems = 0))
        } catch (error: PublishedZipExtractionWithBackupCleanupFailure) {
            EngineOutcome.Partial(
                FileOperationResult(
                    completedItems = 1,
                    failedItems = 1,
                    failures = listOf(
                        FileOperationFailure(
                            error.target,
                            "解压结果已发布，但旧目录备份清理失败",
                            "backup=${error.backup}; ${error.cause?.message}",
                        ),
                    ),
                ),
            )
        } catch (error: Exception) {
            cleanup(staging)
            EngineOutcome.Failed(
                FileOperationResult(
                    completedItems = 0,
                    failedItems = 1,
                    failures = listOf(
                        FileOperationFailure(source, "解压失败，原目标保持不变", error.message ?: error.javaClass.simpleName),
                    ),
                ),
            )
        }
    }

    private fun publish(staging: Path, target: Path, taskId: String) {
        if (!Files.exists(target, NOFOLLOW_LINKS)) {
            Files.move(staging, target)
            return
        }
        val backup = target.parent.resolve(".${target.fileName}.watchfiles-backup-$taskId")
        if (Files.exists(backup, NOFOLLOW_LINKS)) throw FileAlreadyExistsException(backup.toString())
        Files.move(target, backup)
        try {
            Files.move(staging, target)
        } catch (publishError: Exception) {
            try {
                Files.move(backup, target)
            } catch (restoreError: Exception) {
                publishError.addSuppressed(restoreError)
            }
            throw publishError
        }
        try {
            deleteTree(backup)
        } catch (cleanupError: Exception) {
            throw PublishedZipExtractionWithBackupCleanupFailure(target, backup, cleanupError)
        }
    }

    private fun cleanup(path: Path?) {
        if (path == null || !Files.exists(path, NOFOLLOW_LINKS)) return
        runCatching { deleteTree(path) }
    }

    private fun deleteTree(path: Path) {
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) {
            Files.deleteIfExists(path)
            return
        }
        Files.newDirectoryStream(path).use { children ->
            children.forEach { deleteTree(it) }
        }
        Files.deleteIfExists(path)
    }

    private fun failed(path: Path?, message: String): EngineOutcome.Failed = EngineOutcome.Failed(
        FileOperationResult(0, 1, listOf(FileOperationFailure(path, message))),
    )
}

private class PublishedZipExtractionWithBackupCleanupFailure(
    val target: Path,
    val backup: Path,
    cause: Exception,
) : IOException(cause)
