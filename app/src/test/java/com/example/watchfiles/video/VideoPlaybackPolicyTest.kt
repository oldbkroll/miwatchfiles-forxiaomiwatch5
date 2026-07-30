package com.example.watchfiles.video

import com.example.watchfiles.data.FileCategory
import com.example.watchfiles.data.FileTypeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlaybackPolicyTest {
    @Test
    fun usesBuiltInPlayerOnlyForVideoFiles() {
        assertTrue(shouldUseBuiltInVideoPlayer(FileTypeInfo("video/mp4", FileCategory.VIDEO)))
        assertFalse(shouldUseBuiltInVideoPlayer(FileTypeInfo("image/jpeg", FileCategory.IMAGE)))
        assertFalse(shouldUseBuiltInVideoPlayer(FileTypeInfo("application/octet-stream", FileCategory.OTHER)))
    }

    @Test
    fun failureMessageExplainsTheExternalPlayerFallback() {
        assertEquals(
            "无法播放此视频。此手表可能不支持它的编码；可尝试使用其他应用打开。",
            videoPlaybackFailureMessage(),
        )
    }

    @Test
    fun keepsScreenOnOnlyWhenThePreferenceAndPlaybackAreBothActive() {
        assertTrue(shouldKeepScreenOnDuringVideoPlayback(true, true))
        assertFalse(shouldKeepScreenOnDuringVideoPlayback(false, true))
        assertFalse(shouldKeepScreenOnDuringVideoPlayback(true, false))
    }

    @Test
    fun formatsKnownAndUnknownPlaybackTimesForTheCompactControls() {
        assertEquals("01:05", formatPlaybackTime(65_000L))
        assertEquals("1:01:05", formatPlaybackTime(3_665_000L))
        assertEquals("--:--", formatPlaybackTime(null))
    }
}
