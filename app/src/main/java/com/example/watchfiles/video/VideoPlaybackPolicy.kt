package com.example.watchfiles.video

import com.example.watchfiles.data.FileCategory
import com.example.watchfiles.data.FileTypeInfo

internal fun shouldUseBuiltInVideoPlayer(typeInfo: FileTypeInfo): Boolean =
    typeInfo.category == FileCategory.VIDEO

internal fun videoPlaybackFailureMessage(): String =
    "无法播放此视频。此手表可能不支持它的编码；可尝试使用其他应用打开。"

internal fun shouldKeepScreenOnDuringVideoPlayback(
    keepScreenOnWhilePlaying: Boolean,
    isPlaying: Boolean,
): Boolean = keepScreenOnWhilePlaying && isPlaying

internal fun formatPlaybackTime(milliseconds: Long?): String {
    val totalSeconds = milliseconds?.div(1_000)?.takeIf { it >= 0 } ?: return "--:--"
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3_600
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}
