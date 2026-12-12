package com.udpxyscanner.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.udpxyscanner.app.data.AppLog
import com.udpxyscanner.app.data.Counts
import com.udpxyscanner.app.data.LocalDb
import com.udpxyscanner.app.data.PipelineRunner
import com.udpxyscanner.app.data.ScanEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(snackbar: SnackbarHostState, onOpenLogs: () -> Unit, onNavigate: (Int, Int) -> Unit) {
    val context = LocalContext.current
    val db = remember { LocalDb.get(context) }
    val scope = rememberCoroutineScope()

    var counts by remember { mutableStateOf(Counts()) }
    var loaded by remember { mutableStateOf(false) }
    val scan by ScanEngine.scanState.collectAsState()
    val subsRunning by ScanEngine.subsRunning.collectAsState()
    val subRuns by ScanEngine.subRuns.collectAsState()
    val pipelineRunning by PipelineRunner.running.collectAsState()
    val logs by AppLog.lines.collectAsState()

    LaunchedEffect(Unit) {
        while (true) {
            try {
                counts = withContext(LocalDb.DbIo) { db.counts() }
                loaded = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("统计刷新失败：${e.message}")
            }
            delay(2000)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            ScreenHeader("概览")
        }

        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatCard(
                    "可用主机", counter(counts.hosts, loaded), "",
                    tint = Ios.blue, icon = Icons.Outlined.Dns, modifier = Modifier.weight(1f),
                ) { onNavigate(3, 0) }
                StatCard(
                    "游离主机", counter(counts.orphans, loaded), "",
                    tint = Ios.orange, icon = Icons.Outlined.CloudQueue, modifier = Modifier.weight(1f),
                ) { onNavigate(3, 1) }
            }
        }

        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatCard(
                    "订阅源", counter(counts.subs, loaded), "",
                    tint = Ios.green, icon = Icons.Outlined.RssFeed, modifier = Modifier.weight(1f),
                ) { onNavigate(2, 0) }
                StatCard(
                    "扫描配置", counter(counts.configs, loaded), "",
                    tint = Ios.purple, icon = Icons.Outlined.TravelExplore, modifier = Modifier.weight(1f),
                ) { onNavigate(1, 0) }
            }
        }

        if (scan.running) {
            item {
                TaskCard(
                    isScan = true,
                    title = "扫描中",
                    name = scan.name,
                    phase = scan.phase,
                    done = scan.done,
                    total = scan.candidates,
                    subCount = 0,
                )
            }
        }
        if (subsRunning) {
            val subRun = subRuns.values.firstOrNull()
            item {
                TaskCard(
                    isScan = false,
                    title = "拉取中",
                    name = subRun?.name.orEmpty(),
                    phase = subRun?.phase.orEmpty().ifBlank { "准备中" },
                    done = subRun?.checked ?: 0,
                    total = subRun?.total ?: 0,
                    subCount = subRuns.size,
                )
            }
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                IosGroup("快捷操作") {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (scan.running) {
                                IosSecondaryButton(
                                    "停止扫描",
                                    modifier = Modifier.weight(1f),
                                    icon = Icons.Outlined.Stop,
                                ) {
                                    scope.launch {
                                        ScanEngine.stopScan()
                                        snackbar.showSnackbar("已请求停止扫描")
                                    }
                                }
                            } else {
                                IosPrimaryButton(
                                    "扫描全部",
                                    modifier = Modifier.weight(1f),
                                    icon = Icons.Outlined.PlayArrow,
                                ) {
                                    scope.launch {
                                        val ids = withContext(LocalDb.DbIo) { db.enabledConfigIds() }
                                        if (ids.isEmpty()) snackbar.showSnackbar("没有启用的扫描配置")
                                        else {
                                            ScanEngine.runConfigs(ids)
                                            snackbar.showSnackbar("开始扫描全部")
                                        }
                                    }
                                }
                            }
                            if (subsRunning) {
                                IosSecondaryButton(
                                    "停止拉取",
                                    modifier = Modifier.weight(1f),
                                    icon = Icons.Outlined.Stop,
                                ) {
                                    scope.launch {
                                        ScanEngine.stopAllSubscriptions()
                                        snackbar.showSnackbar("已请求停止拉取")
                                    }
                                }
                            } else {
                                IosPrimaryButton(
                                    "拉取全部",
                                    modifier = Modifier.weight(1f),
                                    icon = Icons.Outlined.PlayArrow,
                                    background = Ios.green,
                                ) {
                                    scope.launch {
                                        val ids = withContext(LocalDb.DbIo) {
                                            db.subscriptions().filter { it.enabled && it.url.isNotBlank() }.map { it.id }
                                        }
                                        if (ids.isEmpty()) snackbar.showSnackbar("没有可拉取的订阅")
                                        else {
                                            ScanEngine.fetchSubscriptions(ids)
                                            snackbar.showSnackbar("开始拉取")
                                        }
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            IosSecondaryButton(
                                if (pipelineRunning) "后台任务运行中…" else "立即跑一次（自动流程）",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !pipelineRunning,
                                icon = Icons.Outlined.PlayArrow,
                            ) {
                                val started = PipelineRunner.start(context, "manual")
                                scope.launch {
                                    snackbar.showSnackbar(
                                        if (started) "已开始：拉订阅 → 扫描 → 复测 → 上报" else "后台任务已在运行"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                IosGroup("最近日志") {
                    if (logs.isEmpty()) {
                        Text(
                            "暂无日志",
                            style = MaterialTheme.typography.bodySmall,
                            color = Ios.secondaryLabel(),
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        logs.takeLast(3).forEachIndexed { index, line ->
                            if (index > 0) IosDivider()
                            Text(
                                line.text,
                                style = MonoStyle,
                                color = when (line.level) {
                                    "E" -> Ios.danger()
                                    "W" -> Ios.orange
                                    "S" -> Ios.green
                                    else -> Ios.secondaryLabel()
                                },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                            )
                        }
                    }
                    IosDivider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpenLogs() }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Outlined.Description,
                            contentDescription = null,
                            tint = Ios.accent(),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            "查看全部日志",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Ios.accent(),
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun counter(value: Int, loaded: Boolean): String = if (loaded) "$value" else "—"

@Composable
private fun TaskCard(
    isScan: Boolean,
    title: String,
    name: String,
    phase: String,
    done: Int,
    total: Int,
    subCount: Int,
) {
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Ios.card())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val pct = if (total > 0) (done * 100 / total).coerceIn(0, 100) else 0
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isScan) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, tint = Ios.accent(), modifier = Modifier.size(18.dp))
            } else {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Ios.accent())
            }
            val label = title + if (name.isNotBlank()) " · $name" else ""
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                color = Ios.label(),
                modifier = Modifier.padding(start = 7.dp).weight(1f),
            )
            if (total > 0) {
                Text(
                    "$pct%",
                    style = MaterialTheme.typography.titleSmall,
                    color = Ios.accent(),
                )
            }
        }
        if (total > 0) {
            Text(
                "$phase · $done/$total · 剩余 ${total - done}",
                style = MaterialTheme.typography.bodySmall,
                color = Ios.secondaryLabel(),
            )
            val progress = (done.toFloat() / total).coerceIn(0f, 1f)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Ios.separator()),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(progress)
                        .height(3.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Ios.accent()),
                )
            }
        } else {
            Text(
                if (isScan) phase else "正在处理 $subCount 个订阅",
                style = MaterialTheme.typography.bodySmall,
                color = Ios.secondaryLabel(),
            )
        }
    }
}
