package com.fortography.prism.bridge

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.prism_ffi.FfiProbeResult
import uniffi.prism_ffi.FfiSnapshot
import uniffi.prism_ffi.FfiTask
import uniffi.prism_ffi.PrismCoreHandle
import uniffi.prism_ffi.PrismProgressListener

sealed class PrismCoreEvent {
    data class Completed(val taskId: String, val filename: String, val savePath: String) : PrismCoreEvent()
    data class Failed(val taskId: String, val reason: String) : PrismCoreEvent()
}

class PrismBridge(
    dataDir: String,
    defaultDownloadDir: String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handle = PrismCoreHandle(dataDir, defaultDownloadDir)

    private val _snapshot = MutableStateFlow(handle.getSnapshot())
    val snapshot: StateFlow<FfiSnapshot> = _snapshot.asStateFlow()

    private val _events = MutableSharedFlow<PrismCoreEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<PrismCoreEvent> = _events.asSharedFlow()

    init {
        handle.setListener(object : PrismProgressListener {
            override fun onSnapshotUpdated(snapshot: FfiSnapshot) {
                _snapshot.value = snapshot
            }

            override fun onTaskCompleted(taskId: String, filename: String, savePath: String) {
                scope.launch {
                    _events.emit(PrismCoreEvent.Completed(taskId, filename, savePath))
                }
            }

            override fun onTaskFailed(taskId: String, reason: String) {
                scope.launch {
                    _events.emit(PrismCoreEvent.Failed(taskId, reason))
                }
            }
        })
    }

    suspend fun probeUrl(url: String): FfiProbeResult = withContext(Dispatchers.IO) {
        handle.probeUrl(url)
    }

    /** Switch the folder new downloads go to (see PrismApp.refreshDownloadDir). */
    fun setDefaultDownloadDir(path: String) {
        handle.setDefaultDownloadDir(path)
    }

    suspend fun addDownload(
        url: String,
        filename: String? = null,
        queueId: String? = null,
        threads: UInt = 8u,
        startImmediately: Boolean = true,
    ): FfiTask = withContext(Dispatchers.IO) {
        val task = handle.addDownload(url, filename, queueId, threads, startImmediately)
        _snapshot.value = handle.getSnapshot()
        task
    }

    suspend fun addMagnetOrTorrent(
        magnetOrPath: String,
        queueId: String? = null,
    ): FfiTask = withContext(Dispatchers.IO) {
        val task = handle.addMagnetOrTorrent(magnetOrPath, queueId)
        _snapshot.value = handle.getSnapshot()
        task
    }

    suspend fun pauseTask(taskId: String) = withContext(Dispatchers.IO) {
        handle.pauseTask(taskId)
        _snapshot.value = handle.getSnapshot()
    }

    suspend fun resumeTask(taskId: String) = withContext(Dispatchers.IO) {
        handle.resumeTask(taskId)
        _snapshot.value = handle.getSnapshot()
    }

    suspend fun deleteTask(taskId: String, deleteFile: Boolean = false) = withContext(Dispatchers.IO) {
        handle.deleteTask(taskId, deleteFile)
        _snapshot.value = handle.getSnapshot()
    }

    suspend fun setGlobalSpeedLimit(kbps: ULong) = withContext(Dispatchers.IO) {
        handle.setGlobalSpeedLimit(kbps)
        _snapshot.value = handle.getSnapshot()
    }

    suspend fun updateQueueConfig(
        queueId: String,
        maxConcurrent: UInt,
        speedLimitKbps: ULong,
        scheduleEnabled: Boolean,
        scheduleStart: String,
        scheduleStop: String,
    ) = withContext(Dispatchers.IO) {
        handle.updateQueueConfig(
            queueId,
            maxConcurrent,
            speedLimitKbps,
            scheduleEnabled,
            scheduleStart,
            scheduleStop,
        )
        _snapshot.value = handle.getSnapshot()
    }

    suspend fun pauseAllActive() = withContext(Dispatchers.IO) {
        _snapshot.value.tasks
            .filter { it.status == "downloading" || it.status == "queued" }
            .forEach { handle.pauseTask(it.id) }
        _snapshot.value = handle.getSnapshot()
    }
}
