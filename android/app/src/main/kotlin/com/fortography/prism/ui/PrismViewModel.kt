package com.fortography.prism.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fortography.prism.bridge.PrismBridge
import com.fortography.prism.ui.theme.PrismAccent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import uniffi.prism_ffi.FfiProbeResult

class PrismViewModel(private val bridge: PrismBridge) : ViewModel() {
    val snapshot = bridge.snapshot

    private val _darkTheme = MutableStateFlow(true)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _accent = MutableStateFlow(PrismAccent.SAPPHIRE)
    val accent: StateFlow<PrismAccent> = _accent.asStateFlow()

    private val _probeResult = MutableStateFlow<FfiProbeResult?>(null)
    val probeResult: StateFlow<FfiProbeResult?> = _probeResult.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    fun toggleTheme() {
        _darkTheme.value = !_darkTheme.value
    }

    fun selectAccent(next: PrismAccent) {
        _accent.value = next
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun probe(url: String) {
        viewModelScope.launch {
            runCatching { bridge.probeUrl(url) }
                .onSuccess { _probeResult.value = it }
                .onFailure { _errorMessage.value = it.message }
        }
    }

    fun addDownload(
        url: String,
        filename: String?,
        queueId: String?,
        threads: Int,
        onAdded: () -> Unit,
    ) {
        viewModelScope.launch {
            runCatching {
                bridge.addDownload(
                    url = url.trim(),
                    filename = filename?.takeIf { it.isNotBlank() },
                    queueId = queueId,
                    threads = threads.toUInt(),
                    startImmediately = true,
                )
            }
                .onSuccess {
                    _probeResult.value = null
                    onAdded()
                }
                .onFailure { _errorMessage.value = it.message }
        }
    }

    fun addMagnet(uri: String, queueId: String? = null, onAdded: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching { bridge.addMagnetOrTorrent(uri.trim(), queueId) }
                .onSuccess { onAdded() }
                .onFailure { _errorMessage.value = it.message }
        }
    }

    fun pause(taskId: String) {
        viewModelScope.launch {
            runCatching { bridge.pauseTask(taskId) }
                .onFailure { _errorMessage.value = it.message }
        }
    }

    fun resume(taskId: String) {
        viewModelScope.launch {
            runCatching { bridge.resumeTask(taskId) }
                .onFailure { _errorMessage.value = it.message }
        }
    }

    fun delete(taskId: String, deleteFile: Boolean = false) {
        viewModelScope.launch {
            runCatching { bridge.deleteTask(taskId, deleteFile) }
                .onFailure { _errorMessage.value = it.message }
        }
    }

    fun setGlobalLimit(kbps: Long) {
        viewModelScope.launch {
            runCatching { bridge.setGlobalSpeedLimit(kbps.toULong()) }
                .onFailure { _errorMessage.value = it.message }
        }
    }

    fun updateQueue(
        queueId: String,
        maxConcurrent: Int,
        speedLimitKbps: Long,
        scheduleEnabled: Boolean,
        scheduleStart: String,
        scheduleStop: String,
    ) {
        viewModelScope.launch {
            runCatching {
                bridge.updateQueueConfig(
                    queueId,
                    maxConcurrent.toUInt(),
                    speedLimitKbps.toULong(),
                    scheduleEnabled,
                    scheduleStart,
                    scheduleStop,
                )
            }.onFailure { _errorMessage.value = it.message }
        }
    }

    class Factory(private val bridge: PrismBridge) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = PrismViewModel(bridge) as T
    }
}
