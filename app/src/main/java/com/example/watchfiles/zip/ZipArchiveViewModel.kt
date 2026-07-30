package com.example.watchfiles.zip

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.nio.file.Path

internal class ZipArchiveViewModel(
    private val repository: ZipArchiveReader = ZipArchiveRepository(),
) : ViewModel() {
    private val _state = MutableStateFlow(ZipArchiveUiState())
    val state: StateFlow<ZipArchiveUiState> = _state.asStateFlow()
    private var inspectJob: Job? = null

    fun open(path: Path) {
        inspectJob?.cancel()
        _state.value = ZipArchiveUiState(sourcePath = path, loadState = ZipArchiveLoadState.Loading)
        inspectJob = viewModelScope.launch {
            when (val inspection = repository.inspect(path)) {
                is ZipArchiveInspection.Success -> _state.update {
                    it.copy(loadState = ZipArchiveLoadState.Ready(inspection.contents))
                }
                is ZipArchiveInspection.Failure -> _state.update {
                    it.copy(loadState = ZipArchiveLoadState.Failed(inspection.userMessage))
                }
            }
        }
    }

    fun cancel() {
        inspectJob?.cancel()
        inspectJob = null
        _state.update { it.copy(loadState = ZipArchiveLoadState.Idle) }
    }

    fun openDirectory(path: String) {
        _state.update { it.copy(currentDirectoryPath = path) }
    }

    fun navigateUp(): Boolean {
        val current = _state.value.currentDirectoryPath
        if (current.isEmpty()) return false
        _state.update { it.copy(currentDirectoryPath = current.substringBeforeLast('/', missingDelimiterValue = "")) }
        return true
    }
}
