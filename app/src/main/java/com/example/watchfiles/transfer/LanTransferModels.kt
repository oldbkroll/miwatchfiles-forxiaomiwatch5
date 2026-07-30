package com.example.watchfiles.transfer

import java.nio.file.Path

internal sealed interface LanTransferState {
    data object Stopped : LanTransferState

    data class Starting(
        val targetDirectory: Path,
    ) : LanTransferState

    data class Running(
        val targetDirectory: Path,
        val browserUrls: List<String>,
        val accessCode: String,
        val transferProgress: LanTransferProgress? = null,
        val receivedFileCount: Int = 0,
        val lastReceivedFileName: String? = null,
        val lastError: String? = null,
    ) : LanTransferState

    data class Failed(
        val targetDirectory: Path,
        val userMessage: String,
    ) : LanTransferState
}

internal enum class LanTransferDirection(
    val displayName: String,
) {
    UPLOAD("正在接收"),
    DOWNLOAD("正在发送"),
}

internal data class LanTransferProgress(
    val direction: LanTransferDirection,
    val fileName: String,
    val transferredBytes: Long,
    val totalBytes: Long,
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 1f else (transferredBytes.toFloat() / totalBytes).coerceIn(0f, 1f)

    val percent: Int
        get() = (fraction * 100f).toInt()
}

internal const val MAX_LAN_TRANSFER_FILE_BYTES = 512L * 1024L * 1024L
internal const val LAN_TRANSFER_SPACE_RESERVE_BYTES = 16L * 1024L * 1024L
