package com.fortography.prism.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fortography.prism.ui.theme.PrismAccent
import uniffi.prism_ffi.FfiSegment
import uniffi.prism_ffi.FfiTask

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrismRootScreen(
    viewModel: PrismViewModel,
    initialSharedUrl: String?,
    onClearSharedUrl: () -> Unit,
) {
    val snapshot by viewModel.snapshot.collectAsState()
    val darkTheme by viewModel.darkTheme.collectAsState()
    val accent by viewModel.accent.collectAsState()
    val probeResult by viewModel.probeResult.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showNewSheet by remember(initialSharedUrl) { mutableStateOf(initialSharedUrl != null) }
    var selectedTask by remember { mutableStateOf<FfiTask?>(null) }

    val totalSpeed = snapshot.tasks.filter { it.status == "downloading" }.sumOf { it.speedBps }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Prism",
                        fontWeight = FontWeight.Bold,
                    )
                },
                actions = {
                    Text(
                        text = formatSpeed(totalSpeed),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                    IconButton(onClick = { viewModel.toggleTheme() }) {
                        Icon(
                            imageVector = if (darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                            contentDescription = "切换主题",
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                ExtendedFloatingActionButton(
                    onClick = { showNewSheet = true },
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text("新建下载") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                    label = { Text("下载") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Layers, contentDescription = null) },
                    label = { Text("队列") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Link, contentDescription = null) },
                    label = { Text("解析") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Rounded.BarChart, contentDescription = null) },
                    label = { Text("统计") },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (selectedTab) {
                0 -> DownloadsTab(
                    tasks = snapshot.tasks,
                    onPause = { viewModel.pause(it) },
                    onResume = { viewModel.resume(it) },
                    onSelect = { selectedTask = it },
                )
                1 -> QueuesTab(
                    queues = snapshot.queues,
                    onUpdateQueue = { q, maxC, limit ->
                        viewModel.updateQueue(q.id, maxC, limit, q.scheduleEnabled, q.scheduleStart, q.scheduleStop)
                    },
                )
                2 -> GrabberTab(
                    onSubmitMagnet = { uri ->
                        viewModel.addMagnet(uri) { selectedTab = 0 }
                    },
                )
                3 -> StatsSettingsTab(
                    tasks = snapshot.tasks,
                    globalLimitKbps = snapshot.globalSpeedLimitKbps.toLong(),
                    accent = accent,
                    onSelectAccent = { viewModel.selectAccent(it) },
                    onSetLimit = { viewModel.setGlobalLimit(it) },
                )
            }
        }
    }

    if (showNewSheet) {
        var urlInput by remember(initialSharedUrl) { mutableStateOf(initialSharedUrl.orEmpty()) }
        var nameInput by remember { mutableStateOf("") }
        var threadsSlider by remember { mutableFloatStateOf(snapshot.defaultThreads.toFloat().coerceIn(1f, 32f)) }

        ModalBottomSheet(
            onDismissRequest = {
                showNewSheet = false
                onClearSharedUrl()
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("新建多线程下载", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("HTTP / HTTPS 链接") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { viewModel.probe(urlInput) }) {
                        Text("探测")
                    }
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text(probeResult?.filename ?: "自定义文件名（可选）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    text = "并发分片线程数：${threadsSlider.toInt()} 线程",
                    style = MaterialTheme.typography.labelMedium,
                )
                Slider(
                    value = threadsSlider,
                    onValueChange = { threadsSlider = it },
                    valueRange = 1f..32f,
                )
                Button(
                    onClick = {
                        if (urlInput.isNotBlank()) {
                            viewModel.addDownload(urlInput, nameInput, "main", threadsSlider.toInt()) {
                                showNewSheet = false
                                onClearSharedUrl()
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text("立即开始下载")
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    selectedTask?.let { task ->
        val latest = snapshot.tasks.find { it.id == task.id } ?: task
        ModalBottomSheet(onDismissRequest = { selectedTask = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(latest.filename, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "${formatBytes(latest.downloadedBytes)} / ${formatBytes(latest.totalBytes)} · ${latest.threads} 线程 · ${formatSpeed(latest.speedBps)}",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = statusLine(latest.status, latest.errorMessage, latest.detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (latest.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SegmentedProgressCanvas(
                    segments = latest.segments,
                    totalBytes = latest.totalBytes,
                    accent = MaterialTheme.colorScheme.primary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    if (latest.status == "downloading" || latest.status == "queued" || latest.status == "connecting" || latest.status == "retrying") {
                        OutlinedButton(
                            onClick = { viewModel.pause(latest.id) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("暂停")
                        }
                    } else if (latest.status == "paused" || latest.status == "failed" || latest.status == "idle") {
                        Button(
                            onClick = { viewModel.resume(latest.id) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("继续下载")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.delete(latest.id, deleteFile = true)
                            selectedTask = null
                        },
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(" 删除", modifier = Modifier.padding(start = 4.dp))
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun DownloadsTab(
    tasks: List<FfiTask>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onSelect: (FfiTask) -> Unit,
) {
    var statusFilter by remember { mutableStateOf("all") }
    // "下载中" covers every not-yet-finished state: the engine reports
    // idle/queued/connecting/downloading/retrying/processing separately, and
    // filtering on the literal "downloading" hid stalled tasks entirely.
    val activeStatuses = setOf("idle", "queued", "connecting", "downloading", "retrying", "processing")
    val filtered = tasks.filter {
        statusFilter == "all" ||
            (statusFilter == "downloading" && it.status in activeStatuses) ||
            (statusFilter != "downloading" && it.status == statusFilter)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(listOf("all" to "全部", "downloading" to "下载中", "paused" to "已暂停", "completed" to "已完成")) { (id, label) ->
                FilterChip(
                    selected = statusFilter == id,
                    onClick = { statusFilter = id },
                    label = { Text(label) },
                )
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(filtered, key = { it.id }) { task ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(task) },
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = task.filename,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)} · ${task.threads} 线程 · ${formatSpeed(task.speedBps)}",
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = statusLine(task.status, task.errorMessage, task.detail),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (task.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (task.status == "downloading" || task.status == "queued" || task.status == "connecting" || task.status == "retrying") {
                                IconButton(onClick = { onPause(task.id) }) {
                                    Icon(Icons.Rounded.Pause, contentDescription = "暂停")
                                }
                            } else if (task.status == "paused" || task.status == "failed" || task.status == "idle") {
                                IconButton(onClick = { onResume(task.id) }) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = "继续", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        SegmentedProgressCanvas(
                            segments = task.segments,
                            totalBytes = task.totalBytes,
                            accent = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SegmentedProgressCanvas(
    segments: List<FfiSegment>,
    totalBytes: ULong,
    accent: Color,
) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp),
    ) {
        drawRoundRect(
            color = track,
            size = size,
            cornerRadius = CornerRadius(8f, 8f),
        )
        if (totalBytes == 0uL || segments.isEmpty()) return@Canvas

        val totalF = totalBytes.toFloat()
        segments.forEach { seg ->
            val startX = (seg.startByte.toFloat() / totalF) * size.width
            val segSpan = ((seg.endByte - seg.startByte + 1uL).toFloat() / totalF) * size.width
            val filled = (seg.currentByte.coerceAtLeast(seg.startByte) - seg.startByte).toFloat()
            val spanBytes = (seg.endByte - seg.startByte + 1uL).toFloat().coerceAtLeast(1f)
            val fillWidth = (filled / spanBytes).coerceIn(0f, 1f) * (segSpan - 2f).coerceAtLeast(1f)

            drawRect(
                color = accent,
                topLeft = Offset(startX, 0f),
                size = Size(fillWidth, size.height),
            )
        }
    }
}

@Composable
private fun QueuesTab(
    queues: List<uniffi.prism_ffi.FfiQueue>,
    onUpdateQueue: (uniffi.prism_ffi.FfiQueue, Int, Long) -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(queues, key = { it.id }) { q ->
            var concurrent by remember(q.id, q.maxConcurrent) { mutableFloatStateOf(q.maxConcurrent.toFloat()) }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(q.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("最大同时下载：${concurrent.toInt()} 个任务", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = concurrent,
                        onValueChange = { concurrent = it },
                        onValueChangeFinished = { onUpdateQueue(q, concurrent.toInt(), q.speedLimitKbps.toLong()) },
                        valueRange = 1f..8f,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("定时调度 (${q.scheduleStart} - ${q.scheduleStop})", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = q.scheduleEnabled,
                            onCheckedChange = {
                                onUpdateQueue(q.copy(scheduleEnabled = it), concurrent.toInt(), q.speedLimitKbps.toLong())
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GrabberTab(onSubmitMagnet: (String) -> Unit) {
    var magnetInput by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("磁力链接 / 种子任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            text = "由 Rust prism-core (librqbit) 直接处理磁力与 P2P DHT 节点连接。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = magnetInput,
            onValueChange = { magnetInput = it },
            label = { Text("magnet:?xt=urn:btih:...") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
        )
        Button(
            onClick = { if (magnetInput.isNotBlank()) onSubmitMagnet(magnetInput) },
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Text("解析并加入 Rust 下载引擎")
        }
    }
}

@Composable
private fun StatsSettingsTab(
    tasks: List<FfiTask>,
    globalLimitKbps: Long,
    accent: PrismAccent,
    onSelectAccent: (PrismAccent) -> Unit,
    onSetLimit: (Long) -> Unit,
) {
    val totalDone = tasks.sumOf { it.downloadedBytes }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("累计传输量", style = MaterialTheme.typography.labelMedium)
                    Text(
                        text = formatBytes(totalDone),
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        item {
            Text("全局速度上限", style = MaterialTheme.typography.titleSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                items(listOf(0L to "不限速", 512L to "512 KB/s", 2048L to "2 MB/s", 5120L to "5 MB/s")) { (limit, label) ->
                    FilterChip(
                        selected = globalLimitKbps == limit,
                        onClick = { onSetLimit(limit) },
                        label = { Text(label) },
                    )
                }
            }
        }
        item {
            Text("Prism 主题强调色", style = MaterialTheme.typography.titleSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                items(PrismAccent.entries) { opt ->
                    FilterChip(
                        selected = accent == opt,
                        onClick = { onSelectAccent(opt) },
                        label = { Text(opt.label) },
                    )
                }
            }
        }
    }
}

private fun formatBytes(bytes: ULong): String {
    val v = bytes.toDouble()
    return when {
        v >= 1024 * 1024 * 1024 -> String.format("%.2f GB", v / (1024 * 1024 * 1024))
        v >= 1024 * 1024 -> String.format("%.2f MB", v / (1024 * 1024))
        v >= 1024 -> String.format("%.1f KB", v / 1024)
        else -> "$bytes B"
    }
}

private fun formatSpeed(bps: ULong): String = "${formatBytes(bps)}/s"

/** Chinese label for the engine status string, plus the failure reason when there is one. */
private fun statusLine(status: String, errorMessage: String?, detail: String? = null): String {
    val label = when (status) {
        "idle" -> "未开始"
        "queued" -> "排队中"
        "connecting" -> "连接中"
        "downloading" -> "下载中"
        "retrying" -> "重试中"
        "paused" -> "已暂停"
        "processing" -> "处理中"
        "completed" -> "已完成"
        "failed" -> "失败"
        else -> status
    }
    if (status == "failed" && !errorMessage.isNullOrBlank()) return "$label：$errorMessage"
    // Live job detail ("Retrying in 4 s", "Server allows 4 connections"):
    // a stuck-looking row explains itself instead of just saying 连接中.
    return if (!detail.isNullOrBlank()) "$label · $detail" else label
}
