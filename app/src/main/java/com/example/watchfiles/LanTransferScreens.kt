package com.example.watchfiles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.Text
import com.example.watchfiles.transfer.LanTransferProgress
import com.example.watchfiles.transfer.LanTransferState
import java.nio.file.Path

@Composable
internal fun LanTransferScreen(
    state: LanTransferState,
    selectedDirectory: Path,
    onStart: (Path) -> Unit,
    onStop: () -> Unit,
    onRefreshDirectory: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    RoundList {
        item { ListHeader { Text("局域网传输") } }
        when (state) {
            LanTransferState.Stopped -> {
                item {
                    Text(
                        "手表会临时共享当前文件夹。手机或电脑在同一 Wi‑Fi 下用浏览器打开地址并输入访问码。",
                        fontSize = 12.sp,
                    )
                }
                item {
                    AppChip(
                        label = "开启传输",
                        secondary = selectedDirectory.toString(),
                        onClick = { onStart(selectedDirectory) },
                    )
                }
            }

            is LanTransferState.Starting -> {
                item { Text("正在启动：${state.targetDirectory}", fontSize = 12.sp) }
            }

            is LanTransferState.Running -> {
                item { DetailChip("共享文件夹", state.targetDirectory.toString()) }
                item { DetailChip("浏览器地址", state.browserUrls.joinToString("\n")) }
                item { DetailChip("访问码", state.accessCode) }
                item {
                    LanTransferQrCode(
                        value = lanTransferBrowserUrl(state.browserUrls.first(), state.accessCode),
                    )
                }
                item {
                    Text(
                        "扫描二维码即可打开传输页；浏览器可上传或下载当前文件夹的普通文件。上传不会覆盖同名文件。",
                        fontSize = 12.sp,
                    )
                }
                state.transferProgress?.let { progress ->
                    item { LanTransferProgressIndicator(progress) }
                }
                state.lastReceivedFileName?.let { name ->
                    item { DetailChip("最近接收", "$name（共 ${state.receivedFileCount} 个）") }
                }
                state.lastError?.let { error ->
                    item { DetailChip("最近错误", error) }
                }
                item {
                    AppChip(
                        label = "刷新文件夹",
                        secondary = "显示刚接收的文件",
                        onClick = onRefreshDirectory,
                    )
                }
                item {
                    AppChip(
                        label = "停止传输",
                        secondary = "关闭局域网访问",
                        onClick = onStop,
                    )
                }
            }

            is LanTransferState.Failed -> {
                item { Text(state.userMessage, fontSize = 12.sp) }
                item {
                    AppChip(
                        label = "重新开启",
                        secondary = state.targetDirectory.toString(),
                        onClick = { onStart(state.targetDirectory) },
                    )
                }
            }
        }
        item {
            AppChip(
                label = "返回文件夹",
                secondary = "传输运行时不会自动停止",
                onClick = onNavigateBack,
            )
        }
    }
}

@Composable
private fun LanTransferProgressIndicator(progress: LanTransferProgress) {
    Chip(
        modifier = Modifier.fillMaxWidth(0.9f),
        onClick = {},
        label = {
            Text(
                text = "${progress.direction.displayName} · ${progress.percent}%",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RectangleShape)
                    .background(Color.DarkGray)
                    .semantics {
                        progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(
                            current = progress.fraction,
                            range = 0f..1f,
                        )
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.fraction)
                        .height(8.dp)
                        .background(Color(0xFF80CBC4)),
                )
            }
        },
        colors = ChipDefaults.secondaryChipColors(),
    )
}
