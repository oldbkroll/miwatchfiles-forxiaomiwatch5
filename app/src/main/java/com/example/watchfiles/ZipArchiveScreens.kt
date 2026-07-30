package com.example.watchfiles

import androidx.compose.runtime.Composable
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.Text
import com.example.watchfiles.device.formatBytes
import com.example.watchfiles.zip.ZipArchiveEntry
import com.example.watchfiles.zip.ZipArchiveContents
import com.example.watchfiles.zip.ZipArchiveLoadState
import com.example.watchfiles.zip.ZipArchiveSummary
import com.example.watchfiles.zip.ZipArchiveUiState
import com.example.watchfiles.zip.entriesInDirectory
import com.example.watchfiles.zip.zipExtractionDirectoryName
import java.text.DateFormat
import java.nio.file.Path
import java.util.Date

@Composable
internal fun ZipArchiveOperationScreen(
    state: ZipArchiveUiState,
    onBrowseContents: () -> Unit,
    onRequestExtract: (ZipArchiveContents) -> Unit,
    onCancelLoading: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    RoundList {
        item { ListHeader { Text("ZIP 操作") } }
        item {
            AppChip(
                label = "返回文件夹",
                secondary = state.sourcePath?.fileName?.toString() ?: "未选择文件",
                onClick = onNavigateBack,
            )
        }
        when (val loadState = state.loadState) {
            ZipArchiveLoadState.Idle -> item { Text("等待读取 ZIP 信息…") }
            ZipArchiveLoadState.Loading -> {
                item { Text("正在检查 ZIP 压缩包…") }
                item { AppChip("取消", "停止检查并返回文件夹", onClick = onCancelLoading) }
            }
            is ZipArchiveLoadState.Failed -> {
                item { AppChip("无法浏览", loadState.userMessage, onClick = {}) }
            }
            is ZipArchiveLoadState.Ready -> {
                val summary = loadState.contents.summary
                item {
                    AppChip(
                        label = "浏览内容",
                        secondary = "${summary.entryCount} 个 ZIP 条目",
                        onClick = onBrowseContents,
                    )
                }
                item {
                    AppChip(
                        label = "解压到 ${zipExtractionDirectoryName(summary.sourcePath)}/",
                        secondary = "在当前文件夹创建同名目录",
                        onClick = { onRequestExtract(loadState.contents) },
                    )
                }
                ZipSummaryItems(summary)
            }
        }
    }
}

@Composable
internal fun ZipExtractionConfirmationScreen(
    contents: ZipArchiveContents,
    destination: Path,
    destinationExists: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    RoundList {
        item { ListHeader { Text("确认解压") } }
        item { AppChip("目标文件夹", destination.fileName.toString(), onClick = {}) }
        item { AppChip("ZIP 条目", "${contents.summary.entryCount} 项", onClick = {}) }
        item { AppChip("预计解压后大小", formatBytes(contents.summary.uncompressedSizeBytes), onClick = {}) }
        if (destinationExists) {
            item { AppChip("覆盖警告", "同名文件夹将整体替换", onClick = {}) }
        }
        item { AppChip("开始解压", "先写入临时目录，成功后发布", onClick = onConfirm) }
        item { AppChip("取消", "不写入任何文件", onClick = onCancel) }
    }
}

@Composable
internal fun ZipArchiveContentsScreen(
    state: ZipArchiveUiState,
    onNavigateUp: () -> Unit,
    onOpenDirectory: (String) -> Unit,
    onOpenEntry: (ZipArchiveEntry) -> Unit,
) {
    val contents = (state.loadState as? ZipArchiveLoadState.Ready)?.contents ?: return
    val currentPath = state.currentDirectoryPath
    val entries = contents.entriesInDirectory(currentPath)
    RoundList {
        item { ListHeader { Text("ZIP 内容") } }
        item {
            AppChip(
                label = if (currentPath.isEmpty()) "返回 ZIP 操作" else "返回上级",
                secondary = if (currentPath.isEmpty()) contents.summary.sourcePath.fileName.toString() else currentPath,
                onClick = onNavigateUp,
            )
        }
        if (entries.isEmpty()) {
            item { Text("此目录为空") }
        }
        items(entries, key = { it.path }) { entry ->
            AppChip(
                label = entry.name,
                secondary = if (entry.isDirectory) "文件夹" else entry.sizeBytes?.let(::formatBytes) ?: "大小未知",
                onClick = {
                    if (entry.isDirectory) onOpenDirectory(entry.path) else onOpenEntry(entry)
                },
            )
        }
    }
}

@Composable
internal fun ZipArchiveEntryDetailsScreen(
    entry: ZipArchiveEntry,
    onNavigateBack: () -> Unit,
) {
    RoundList {
        item { ListHeader { Text("ZIP 条目详情") } }
        item { AppChip("返回 ZIP 内容", entry.name, onClick = onNavigateBack) }
        item { AppChip("名称", entry.name, onClick = {}) }
        item { AppChip("路径", entry.path, onClick = {}) }
        item { AppChip("原始大小", entry.sizeBytes?.let(::formatBytes) ?: "未知", onClick = {}) }
        item { AppChip("压缩后大小", entry.compressedSizeBytes?.let(::formatBytes) ?: "未知", onClick = {}) }
        item { AppChip("压缩方式", entry.compressionMethod ?: "未知", onClick = {}) }
        item { AppChip("修改时间", formatZipModifiedTime(entry.modifiedAtMillis), onClick = {}) }
    }
}

private fun androidx.wear.compose.foundation.lazy.ScalingLazyListScope.ZipSummaryItems(summary: ZipArchiveSummary) {
    item { AppChip("压缩包信息", "只读，不会解压到存储", onClick = {}) }
    item { AppChip("文件大小", formatBytes(summary.sourceSizeBytes), onClick = {}) }
    item { AppChip("ZIP 条目", "${summary.entryCount} 项", onClick = {}) }
    item { AppChip("解压后总大小", formatBytes(summary.uncompressedSizeBytes), onClick = {}) }
}

private fun formatZipModifiedTime(value: Long?): String = value?.let {
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))
} ?: "未知"
