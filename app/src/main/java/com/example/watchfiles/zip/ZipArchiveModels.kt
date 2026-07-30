package com.example.watchfiles.zip

import java.nio.file.Path

internal const val MAX_ZIP_SOURCE_BYTES = 512L * 1024L * 1024L
internal const val MAX_ZIP_ENTRY_COUNT = 5_000
internal const val MAX_ZIP_UNCOMPRESSED_BYTES = 2L * 1024L * 1024L * 1024L

internal data class ZipArchiveSummary(
    val sourcePath: Path,
    val sourceSizeBytes: Long,
    val entryCount: Int,
    val uncompressedSizeBytes: Long,
)

internal data class ZipArchiveEntry(
    val path: String,
    val parentPath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long?,
    val compressedSizeBytes: Long?,
    val modifiedAtMillis: Long?,
    val compressionMethod: String?,
)

internal data class ZipArchiveContents(
    val summary: ZipArchiveSummary,
    val entries: List<ZipArchiveEntry>,
)

internal fun ZipArchiveContents.entriesInDirectory(directoryPath: String): List<ZipArchiveEntry> = entries
    .asSequence()
    .filter { it.parentPath == directoryPath }
    .sortedWith(compareBy<ZipArchiveEntry>({ !it.isDirectory }, { it.name.lowercase() }))
    .toList()

internal sealed interface ZipArchiveInspection {
    data class Success(val contents: ZipArchiveContents) : ZipArchiveInspection
    data class Failure(
        val userMessage: String,
        val technicalMessage: String? = null,
    ) : ZipArchiveInspection
}

internal sealed interface ZipArchiveLoadState {
    data object Idle : ZipArchiveLoadState
    data object Loading : ZipArchiveLoadState
    data class Ready(val contents: ZipArchiveContents) : ZipArchiveLoadState
    data class Failed(val userMessage: String) : ZipArchiveLoadState
}

internal data class ZipArchiveUiState(
    val sourcePath: Path? = null,
    val loadState: ZipArchiveLoadState = ZipArchiveLoadState.Idle,
    val currentDirectoryPath: String = "",
)

internal fun isZipFile(path: Path): Boolean = path.fileName
    ?.toString()
    ?.endsWith(".zip", ignoreCase = true) == true

internal fun zipExtractionDirectoryName(path: Path): String {
    val name = path.fileName?.toString().orEmpty()
    val stem = name.dropLast(4)
    return stem.takeUnless { it.isBlank() || it == "." } ?: "解压内容"
}
