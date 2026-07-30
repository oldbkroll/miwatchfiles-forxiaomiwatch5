package com.example.watchfiles.zip

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.util.Calendar

internal fun interface ZipArchiveReader {
    suspend fun inspect(path: Path): ZipArchiveInspection
}

internal class ZipArchiveRepository : ZipArchiveReader {
    override suspend fun inspect(path: Path): ZipArchiveInspection = withContext(Dispatchers.IO) {
        inspectBlocking(path)
    }

    internal fun inspectBlocking(path: Path): ZipArchiveInspection = try {
        val sourceSize = Files.size(path)
        when {
            !Files.isRegularFile(path) -> ZipArchiveInspection.Failure("这不是可浏览的 ZIP 文件")
            sourceSize > MAX_ZIP_SOURCE_BYTES -> ZipArchiveInspection.Failure("压缩包超过 512 MiB，无法安全浏览")
            else -> RandomAccessFile(path.toFile(), "r").use { file ->
                ZipCentralDirectoryReader(file, path, sourceSize).read()
            }
        }
    } catch (error: ZipArchiveException) {
        ZipArchiveInspection.Failure(error.userMessage, error.message)
    } catch (error: IOException) {
        ZipArchiveInspection.Failure("无法读取 ZIP 压缩包", error.message)
    } catch (error: SecurityException) {
        ZipArchiveInspection.Failure("系统拒绝读取此 ZIP 文件", error.message)
    }
}

private class ZipCentralDirectoryReader(
    private val file: RandomAccessFile,
    private val sourcePath: Path,
    private val sourceSize: Long,
) {
    fun read(): ZipArchiveInspection.Success {
        val end = readEndOfCentralDirectory()
        if (end.entryCount > MAX_ZIP_ENTRY_COUNT) {
            throw ZipArchiveException("压缩包条目超过 5,000 项，无法安全浏览")
        }
        if (end.centralDirectoryOffset + end.centralDirectorySize > sourceSize) {
            throw ZipArchiveException("ZIP 中央目录无效")
        }

        val entries = LinkedHashMap<String, ZipArchiveEntry>()
        var totalUncompressedBytes = 0L
        var position = end.centralDirectoryOffset
        repeat(end.entryCount) {
            if (position + CENTRAL_DIRECTORY_HEADER_SIZE > end.centralDirectoryOffset + end.centralDirectorySize) {
                throw ZipArchiveException("ZIP 中央目录不完整")
            }
            file.seek(position)
            if (file.readUnsignedIntLe() != CENTRAL_DIRECTORY_SIGNATURE) {
                throw ZipArchiveException("ZIP 中央目录无效")
            }
            val versionMadeBy = file.readUnsignedShortLe()
            file.skipBytes(2) // version needed
            val flags = file.readUnsignedShortLe()
            val method = file.readUnsignedShortLe()
            val dosTime = file.readUnsignedShortLe()
            val dosDate = file.readUnsignedShortLe()
            file.skipBytes(4) // CRC-32
            val compressedSize = file.readUnsignedIntLe()
            val uncompressedSize = file.readUnsignedIntLe()
            val nameLength = file.readUnsignedShortLe()
            val extraLength = file.readUnsignedShortLe()
            val commentLength = file.readUnsignedShortLe()
            val diskNumber = file.readUnsignedShortLe()
            file.skipBytes(2) // internal attributes
            val externalAttributes = file.readUnsignedIntLe()
            val localHeaderOffset = file.readUnsignedIntLe()
            val recordSize = CENTRAL_DIRECTORY_HEADER_SIZE.toLong() + nameLength + extraLength + commentLength
            if (recordSize > end.centralDirectoryOffset + end.centralDirectorySize - position) {
                throw ZipArchiveException("ZIP 条目元数据不完整")
            }
            if (diskNumber != 0 || localHeaderOffset == UINT32_MAX ||
                compressedSize == UINT32_MAX || uncompressedSize == UINT32_MAX
            ) {
                throw ZipArchiveException("不支持 ZIP64 或分卷 ZIP")
            }
            if ((flags and ENCRYPTED_FLAG) != 0) {
                throw ZipArchiveException("不支持加密 ZIP")
            }
            val nameBytes = ByteArray(nameLength)
            file.readFully(nameBytes)
            val name = decodeName(nameBytes, flags)
            val isDirectory = name.endsWith('/')
            validateEntryKind(versionMadeBy, externalAttributes, isDirectory)
            val pathSegments = validatePath(name, isDirectory)
            totalUncompressedBytes = safeAdd(totalUncompressedBytes, uncompressedSize)
            if (totalUncompressedBytes > MAX_ZIP_UNCOMPRESSED_BYTES) {
                throw ZipArchiveException("压缩包解压后超过 2 GiB，无法安全浏览")
            }
            addEntry(
                entries = entries,
                pathSegments = pathSegments,
                isDirectory = isDirectory,
                sizeBytes = if (isDirectory) null else uncompressedSize,
                compressedSizeBytes = if (isDirectory) null else compressedSize,
                modifiedAtMillis = dosTimestampOrNull(dosDate, dosTime),
                compressionMethod = if (isDirectory) null else compressionMethodLabel(method),
            )
            position += recordSize
        }
        if (position != end.centralDirectoryOffset + end.centralDirectorySize) {
            throw ZipArchiveException("ZIP 中央目录大小不匹配")
        }
        return ZipArchiveInspection.Success(
            ZipArchiveContents(
                summary = ZipArchiveSummary(
                    sourcePath = sourcePath,
                    sourceSizeBytes = sourceSize,
                    entryCount = end.entryCount,
                    uncompressedSizeBytes = totalUncompressedBytes,
                ),
                entries = entries.values.sortedWith(
                    compareBy<ZipArchiveEntry>({ it.parentPath }, { !it.isDirectory }, { it.name.lowercase() }),
                ),
            ),
        )
    }

    private fun readEndOfCentralDirectory(): EndOfCentralDirectory {
        if (sourceSize < END_OF_CENTRAL_DIRECTORY_SIZE) throw ZipArchiveException("不是有效的 ZIP 文件")
        val searchSize = minOf(sourceSize, MAX_END_OF_CENTRAL_DIRECTORY_SEARCH).toInt()
        val bytes = ByteArray(searchSize)
        file.seek(sourceSize - searchSize)
        file.readFully(bytes)
        for (index in bytes.size - END_OF_CENTRAL_DIRECTORY_SIZE downTo 0) {
            if (bytes.readUIntLe(index) != END_OF_CENTRAL_DIRECTORY_SIGNATURE) continue
            val commentLength = bytes.readUShortLe(index + 20)
            if (index + END_OF_CENTRAL_DIRECTORY_SIZE + commentLength != bytes.size) continue
            file.seek(sourceSize - searchSize + index)
            file.skipBytes(4)
            val diskNumber = file.readUnsignedShortLe()
            val centralDirectoryDisk = file.readUnsignedShortLe()
            val entriesOnDisk = file.readUnsignedShortLe()
            val entryCount = file.readUnsignedShortLe()
            val centralDirectorySize = file.readUnsignedIntLe()
            val centralDirectoryOffset = file.readUnsignedIntLe()
            if (diskNumber != 0 || centralDirectoryDisk != 0 || entriesOnDisk != entryCount) {
                throw ZipArchiveException("不支持分卷 ZIP")
            }
            if (entryCount == USHORT_MAX || centralDirectorySize == UINT32_MAX || centralDirectoryOffset == UINT32_MAX) {
                throw ZipArchiveException("不支持 ZIP64")
            }
            return EndOfCentralDirectory(entryCount, centralDirectorySize, centralDirectoryOffset)
        }
        throw ZipArchiveException("不是有效的 ZIP 文件")
    }

    private fun addEntry(
        entries: MutableMap<String, ZipArchiveEntry>,
        pathSegments: List<String>,
        isDirectory: Boolean,
        sizeBytes: Long?,
        compressedSizeBytes: Long?,
        modifiedAtMillis: Long?,
        compressionMethod: String?,
    ) {
        var parent = ""
        pathSegments.dropLast(if (isDirectory) 0 else 1).forEach { segment ->
            val path = childPath(parent, segment)
            val existing = entries[path]
            if (existing != null && !existing.isDirectory) throw ZipArchiveException("ZIP 包含冲突的文件路径")
            if (existing == null) {
                entries[path] = ZipArchiveEntry(
                    path = path,
                    parentPath = parent,
                    name = segment,
                    isDirectory = true,
                    sizeBytes = null,
                    compressedSizeBytes = null,
                    modifiedAtMillis = null,
                    compressionMethod = null,
                )
            }
            parent = path
        }
        if (isDirectory) return
        val path = childPath(parent, pathSegments.last())
        if (entries.containsKey(path)) throw ZipArchiveException("ZIP 包含重复或冲突的文件路径")
        entries[path] = ZipArchiveEntry(
            path = path,
            parentPath = parent,
            name = pathSegments.last(),
            isDirectory = false,
            sizeBytes = sizeBytes,
            compressedSizeBytes = compressedSizeBytes,
            modifiedAtMillis = modifiedAtMillis,
            compressionMethod = compressionMethod,
        )
    }
}

private data class EndOfCentralDirectory(
    val entryCount: Int,
    val centralDirectorySize: Long,
    val centralDirectoryOffset: Long,
)

private class ZipArchiveException(val userMessage: String) : IOException(userMessage)

private fun validatePath(name: String, isDirectory: Boolean): List<String> {
    if (name.isBlank() || name.startsWith('/') || name.startsWith('\\') || '\\' in name || '\u0000' in name) {
        throw ZipArchiveException("ZIP 包含不安全的条目路径")
    }
    val parts = name.split('/').let { if (isDirectory) it.dropLast(1) else it }
    if (parts.isEmpty() || parts.any { it.isEmpty() || it == "." || it == ".." || ':' in it }) {
        throw ZipArchiveException("ZIP 包含不安全的条目路径")
    }
    return parts
}

private fun safeAdd(left: Long, right: Long): Long {
    if (right > Long.MAX_VALUE - left) throw ZipArchiveException("ZIP 声明的大小无效")
    return left + right
}

private fun validateEntryKind(versionMadeBy: Int, externalAttributes: Long, isDirectory: Boolean) {
    val hostSystem = versionMadeBy ushr 8
    if (hostSystem !in setOf(3, 19)) return // Unix and macOS use POSIX mode bits in the upper word.
    val kind = ((externalAttributes ushr 16).toInt() and 0xf000)
    if (kind != 0 && kind != POSIX_REGULAR_FILE && kind != POSIX_DIRECTORY) {
        throw ZipArchiveException("不支持包含非常规条目的 ZIP")
    }
    if (isDirectory && kind == POSIX_REGULAR_FILE) throw ZipArchiveException("ZIP 条目类型无效")
}

private fun childPath(parent: String, child: String): String = if (parent.isEmpty()) child else "$parent/$child"

private fun decodeName(bytes: ByteArray, flags: Int): String = String(
    bytes,
    if ((flags and UTF8_FLAG) != 0) Charsets.UTF_8 else ZIP_LEGACY_CHARSET,
)

private fun compressionMethodLabel(method: Int): String = when (method) {
    0 -> "存储"
    8 -> "Deflate"
    else -> "方式 $method"
}

private fun dosTimestampOrNull(date: Int, time: Int): Long? = runCatching {
    val day = date and 0x1f
    val month = (date shr 5) and 0x0f
    val year = ((date shr 9) and 0x7f) + 1980
    if (day == 0 || month !in 1..12) return null
    Calendar.getInstance().apply {
        clear()
        set(year, month - 1, day, (time shr 11) and 0x1f, (time shr 5) and 0x3f, (time and 0x1f) * 2)
    }.timeInMillis
}.getOrNull()

private fun RandomAccessFile.readUnsignedShortLe(): Int = readUnsignedByte() or (readUnsignedByte() shl 8)

private fun RandomAccessFile.readUnsignedIntLe(): Long = readUnsignedShortLe().toLong() or (readUnsignedShortLe().toLong() shl 16)

private fun ByteArray.readUShortLe(offset: Int): Int =
    (this[offset].toInt() and 0xff) or ((this[offset + 1].toInt() and 0xff) shl 8)

private fun ByteArray.readUIntLe(offset: Int): Long =
    readUShortLe(offset).toLong() or (readUShortLe(offset + 2).toLong() shl 16)

private const val CENTRAL_DIRECTORY_SIGNATURE = 0x02014b50L
private const val END_OF_CENTRAL_DIRECTORY_SIGNATURE = 0x06054b50L
private const val CENTRAL_DIRECTORY_HEADER_SIZE = 46
private const val END_OF_CENTRAL_DIRECTORY_SIZE = 22
private const val MAX_END_OF_CENTRAL_DIRECTORY_SEARCH = 65_557L
private const val UINT32_MAX = 0xffff_ffffL
private const val USHORT_MAX = 0xffff
private const val ENCRYPTED_FLAG = 1
private const val UTF8_FLAG = 1 shl 11
private const val POSIX_REGULAR_FILE = 0x8000
private const val POSIX_DIRECTORY = 0x4000
private val ZIP_LEGACY_CHARSET: Charset = Charset.forName("IBM437")
