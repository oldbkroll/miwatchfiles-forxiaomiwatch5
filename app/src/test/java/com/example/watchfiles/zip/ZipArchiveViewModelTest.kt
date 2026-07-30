package com.example.watchfiles.zip

import com.example.watchfiles.browser.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.nio.file.Paths
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ZipArchiveViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val source = Paths.get("/storage/emulated/0/Download/archive.zip")

    @Test
    fun open_whenInspectionSucceeds_publishesContentsAndSupportsDirectoryNavigation() = runTest {
        val contents = ZipArchiveContents(
            ZipArchiveSummary(source, 100, 1, 10),
            listOf(
                ZipArchiveEntry("folder", "", "folder", true, null, null, null, null),
                ZipArchiveEntry("folder/file.txt", "folder", "file.txt", false, 10, 8, null, "Deflate"),
            ),
        )
        val viewModel = ZipArchiveViewModel(ZipArchiveReader { ZipArchiveInspection.Success(contents) })

        viewModel.open(source)
        advanceUntilIdle()
        viewModel.openDirectory("folder")

        assertEquals(ZipArchiveLoadState.Ready(contents), viewModel.state.value.loadState)
        assertEquals("folder", viewModel.state.value.currentDirectoryPath)
        assertEquals(true, viewModel.navigateUp())
        assertEquals("", viewModel.state.value.currentDirectoryPath)
        assertEquals(false, viewModel.navigateUp())
    }

    @Test
    fun open_whenInspectionFails_publishesUserFacingFailure() = runTest {
        val viewModel = ZipArchiveViewModel(
            ZipArchiveReader { ZipArchiveInspection.Failure("不支持加密 ZIP") },
        )

        viewModel.open(source)
        advanceUntilIdle()

        assertEquals(
            ZipArchiveLoadState.Failed("不支持加密 ZIP"),
            viewModel.state.value.loadState,
        )
    }
}
