package com.example.watchfiles.transfer

import com.example.watchfiles.lanTransferBrowserUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class LanTransferModelsTest {
    @Test
    fun browserUrl_embedsAccessCodeAfterNormalizedEndpoint() {
        assertEquals(
            "http://192.168.1.2:4567/?code=012345",
            lanTransferBrowserUrl("http://192.168.1.2:4567/", "012345"),
        )
    }

    @Test
    fun progress_clampsFractionAndFormatsIntegerPercent() {
        val progress = LanTransferProgress(
            direction = LanTransferDirection.UPLOAD,
            fileName = "photo.jpg",
            transferredBytes = 15L,
            totalBytes = 10L,
        )

        assertEquals(1f, progress.fraction)
        assertEquals(100, progress.percent)
    }
}
