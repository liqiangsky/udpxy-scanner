package com.udpxyscanner.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.udpxyscanner.app.data.AppLog
import com.udpxyscanner.app.data.CachedEntry
import com.udpxyscanner.app.data.HostItem
import com.udpxyscanner.app.data.LocalDb
import com.udpxyscanner.app.data.REGION_OPTIONS
import com.udpxyscanner.app.data.ScanEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HostsScreen(
    snackbar: SnackbarHostState,
    tab: Int,
    onTabChange: (Int) -> Unit,
) {
    val context = LocalContext.current
    val db = remember { LocalDb.get(context) }
    val scope = rememberCoroutineScope()

    val scan by ScanEngine.scanState.collectAsState()

    val clipboard = LocalClipboardManager.current

    var hosts by remember { mutableStateOf<List<HostItem>>(emptyList()) }
    var hostTotal by remember { mutableIntStateOf(0) }
    var hostPage by remember { mutableIntStateOf(1) }
    var regionFilter by rememberSaveable { mutableStateOf("") }
    var operatorFilter by rememberSaveable { mutableStateOf("") }
    var keyword by rememberSaveable { mutableStateOf("") }
    var operators by remember { mutableStateOf<List<String>>(emptyList()) }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }

    var orphans by remember { mutableStateOf<List<CachedEntry>>(emptyList()) }
    var orphanTotal by remember { mutableIntStateOf(0) }
    var orphanPage by remember { mutableIntStateOf(1) }

    var loading by remember { mutableStateOf(true) }
    var clearOrphansConfirm by remember { mutableStateOf(false) }
    var deleteHostTarget by remember { mutableStateOf<HostItem?>(null) }
    // 每台主机 / 游离主机的复测忙碌状态各自独立：多台同时测试时互不覆盖
    var busyHostIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var busyOrphanIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    suspend fun loadHosts(reset: Boolean) {
        val page = if (reset) 1 else hostPage
        try {
            val (items, total) = withContext(LocalDb.DbIo) {
                db.hostPage(regionFilter, page, 50, operatorFilter, "", keyword)
            }
            hosts = if (reset) items else hosts + items
            hostTotal = total
            hostPage = page
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("读取主机池失败：${e.message}")
        } finally {
            loading = false
        }
    }

    suspend fun loadOrphans(reset: Boolean) {
        val page = if (reset) 1 else orphanPage
        try {
            val (items, total) = withContext(LocalDb.DbIo) {
                db.cachePage(true, page, 50, keyword)
            }
            orphans = if (reset) items else orphans + items
            orphanTotal = total
            orphanPage = page
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("读取游离主机失败：${e.message}")
        } finally {
            loading = false
        }
    }

    suspend fun loadFilterOptions() {
        operators = withContext(LocalDb.DbIo) { db.hostOperators() }
    }

    LaunchedEffect(Unit) {
        loadFilterOptions()
        loadHosts(true)
        loadOrphans(true)
    }
    LaunchedEffect(regionFilter, operatorFilter) {
        loadHosts(true)
    }
    LaunchedEffect(keyword) {
        delay(300)
        loadHosts(true)
        loadOrphans(true)
    }
    LaunchedEffect(scan.running) {
        if (!scan.running) {
            loadFilterOptions()
            loadHosts(true)
            loadOrphans(true)
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("主机") {
            IosIconButton(Icons.Outlined.Refresh, "复测", tint = Ios.accent(), enabled = !scan.running, iconSize = 21) {
                ScanEngine.recheck()
                scope.launch { snackbar.showSnackbar("开始复测") }
            }
            if (tab == 1) {
                IosIconButton(
                    Icons.Outlined.DeleteSweep,
                    "清空游离主机",
                    tint = Ios.danger(),
                    enabled = orphanTotal > 0,
                    iconSize = 21,
                ) { clearOrphansConfirm = true }
            }
        }

        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            IosSegmented(
                options = listOf("可用主机 $hostTotal", "游离主机 $orphanTotal"),
                selected = tab,
                onSelect = onTabChange,
            )
        }

        if (scan.running) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp, color = Ios.accent())
                Text(
                    "${scan.phase} ${scan.done}/${scan.candidates}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Ios.accent(),
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }

        if (tab == 0) {
            HostFilterBar(
                region = regionFilter,
                onRegionClick = { picker = "region" },
                operatorName = operatorFilter,
                onOperatorClick = { picker = "operator" },
                keyword = keyword,
                onKeyword = { keyword = it },
                onReset = {
                    regionFilter = ""
                    operatorFilter = ""
                    keyword = ""
                },
            )

            if (loading && hosts.isEmpty()) {
                IosLoading()
            } else if (hosts.isEmpty()) {
                EmptyHint("主机池为空\n拉取订阅后运行扫描即可入库")
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 100.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    hosts.forEachIndexed { index, host ->
                        item {
                            IosCard(
                                background = if (host.delay < 0) Ios.danger().copy(alpha = 0.08f) else Ios.card(),
                            ) {
                        HostCard(
                            host = host,
                            busy = busyHostIds.contains(host.id),
                            onCopy = {
                                val source = listOf(host.region, host.operator)
                                    .filter { it.isNotBlank() }.joinToString(" · ")
                                val text = buildString {
                                    appendLine("节点：${host.host}")
                                    appendLine("频道：${host.channelName.ifEmpty { "未命名频道" }}")
                                    appendLine("地址：/${host.protocol}/${host.target.trimStart('/')}")
                                    appendLine("播放：${host.playUrl}")
                                    if (source.isNotEmpty()) appendLine("来源：$source")
                                    append("延迟：${formatDuration(host.delay)} · ${formatTime(host.updatedAt)}")
                                }
                                clipboard.setText(AnnotatedString(text))
                                scope.launch { snackbar.showSnackbar("已复制全部信息") }
                            },
                            onTest = {
                                scope.launch {
                                    busyHostIds = busyHostIds + host.id
                                    try {
                                        val delayMs = withContext(Dispatchers.IO) {
                                            ScanEngine.testDelay(host.host, host.target, host.protocol)
                                        }
                                        withContext(LocalDb.DbIo) {
                                            db.updateHostDelay(host.id, if (delayMs != null) delayMs else -1)
                                        }
                                        snackbar.showSnackbar(if (delayMs != null) "延迟 ${delayMs}ms" else "连接失败")
                                    } finally {
                                        busyHostIds = busyHostIds - host.id
                                        loadHosts(true)
                                    }
                                }
                            },
                            onDelete = { deleteHostTarget = host },
                        )
                            }
                        }
                    }
                    if (hosts.size < hostTotal) {
                        item {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { scope.launch { loadHosts(false) } }
                                    .padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    "加载更多（${hosts.size}/$hostTotal）",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Ios.accent(),
                                )
                            }
                        }
                    }
                }
            }
        } else {
            HostFilterBar(
                region = "",
                onRegionClick = {},
                operatorName = "",
                onOperatorClick = {},
                keyword = keyword,
                onKeyword = { keyword = it },
                onReset = { keyword = "" },
                showFilters = false,
            )
            if (loading && orphans.isEmpty()) {
                IosLoading()
            } else if (orphans.isEmpty()) {
                EmptyHint("没有游离主机\n订阅拉取后未参与扫描的主机显示在这里")
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 100.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    orphans.forEachIndexed { index, entry ->
                        item {
                            IosCard {
                        OrphanCard(
                            entry = entry,
                            busy = busyOrphanIds.contains(entry.id),
                            onCheck = {
                                scope.launch {
                                    busyOrphanIds = busyOrphanIds + entry.id
                                    try {
                                        val online = withContext(Dispatchers.IO) {
                                            ScanEngine.healthCheck(entry.host, db.intSetting(LocalDb.KEY_TIMEOUT, 5) * 1000)
                                        }
                                        withContext(LocalDb.DbIo) {
                                            db.updateCacheStatus(entry.id, if (online) 1 else -1)
                                        }
                                        snackbar.showSnackbar(if (online) "在线" else "离线")
                                    } finally {
                                        busyOrphanIds = busyOrphanIds - entry.id
                                        loadOrphans(true)
                                    }
                                }
                            },
                            onDelete = {
                                scope.launch {
                                    withContext(LocalDb.DbIo) { db.deleteCache(listOf(entry.id)) }
                                    loadOrphans(true)
                                    snackbar.showSnackbar("已删除")
                                }
                            },
                        )
                            }
                        }
                    }
                    if (orphans.size < orphanTotal) {
                        item {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { scope.launch { loadOrphans(false) } }
                                    .padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    "加载更多（${orphans.size}/$orphanTotal）",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Ios.accent(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    when (picker) {
        "region" -> IosSelectSheet(
            title = "选择地区",
            options = listOf("全部地区") + REGION_OPTIONS,
            selected = setOf(regionFilter.ifEmpty { "全部地区" }),
            onSelect = { picked ->
                regionFilter = if (picked == "全部地区") "" else picked
                picker = null
            },
            onDismiss = { picker = null },
        )
        "operator" -> IosSelectSheet(
            title = "选择运营商",
            options = listOf("全部运营商") + operators,
            selected = setOf(operatorFilter.ifEmpty { "全部运营商" }),
            onSelect = { picked ->
                operatorFilter = if (picked == "全部运营商") "" else picked
                picker = null
            },
            onDismiss = { picker = null },
        )
    }

    deleteHostTarget?.let { host ->
        ConfirmDialog(
            title = "删除主机",
            text = "删除 ${host.host}？若这是该主机最后一条记录，对应游离主机也会一起清理。",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                scope.launch {
                    withContext(LocalDb.DbIo) { db.deleteHost(host.id) }
                    loadHosts(true)
                    snackbar.showSnackbar("主机已删除")
                }
            },
            onDismiss = { deleteHostTarget = null },
        )
    }

    if (clearOrphansConfirm) {
        ConfirmDialog(
            title = "清空游离主机",
            text = "将删除全部 $orphanTotal 条未被扫描采用的主机记录，无法恢复。",
            confirmText = "清空",
            destructive = true,
            onConfirm = {
                scope.launch {
                    withContext(LocalDb.DbIo) { db.clearOrphans() }
                    loadOrphans(true)
                    snackbar.showSnackbar("游离主机已清空")
                }
            },
            onDismiss = { clearOrphansConfirm = false },
        )
    }
}

@Composable
private fun HostFilterBar(
    region: String,
    onRegionClick: () -> Unit,
    operatorName: String,
    onOperatorClick: () -> Unit,
    keyword: String,
    onKeyword: (String) -> Unit,
    onReset: () -> Unit,
    showFilters: Boolean = true,
) {
    val filtered = region.isNotEmpty() || operatorName.isNotEmpty() || keyword.isNotEmpty()
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showFilters) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterPill(
                    label = region.ifEmpty { "地区" },
                    active = region.isNotEmpty(),
                    onClick = onRegionClick,
                )
                FilterPill(
                    label = operatorName.ifEmpty { "运营商" },
                    active = operatorName.isNotEmpty(),
                    onClick = onOperatorClick,
                )
                if (filtered) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Ios.fill())
                            .iosClickable { onReset() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("重置", style = MaterialTheme.typography.bodyMedium, color = Ios.secondaryLabel())
                    }
                }
            }
        }
        IosSearchField(
            value = keyword,
            onValueChange = onKeyword,
            placeholder = "搜索 IP / 频道 / 播放地址",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun FilterPill(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) Ios.tint() else Ios.fill())
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (active) FontWeight.SemiBold else null,
                color = if (active) Ios.accent() else Ios.label(),
                maxLines = 1,
            )
            Icon(
                Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = if (active) Ios.accent() else Ios.secondaryLabel(),
                modifier = Modifier.padding(start = 2.dp).size(16.dp),
            )
    }
}

@Composable
private fun SmallIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: androidx.compose.ui.graphics.Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IosIconButton(
        icon = icon,
        description = description,
        tint = tint,
        enabled = enabled,
        iconSize = 18,
        onClick = onClick,
    )
}

@Composable
private fun HostCard(
    host: HostItem,
    busy: Boolean,
    onCopy: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().iosPress(onClick = { if (!busy) menu = true })) {
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        host.host,
                        style = MonoStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                        color = if (host.delay < 0) Ios.danger() else Ios.label(),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Ios.accent())
                    }
                }
                val source = listOf(host.region, host.operator)
                    .filter { it.isNotBlank() }.joinToString(" · ")
                if (source.isNotBlank()) {
                    Text(
                        source,
                        style = MaterialTheme.typography.bodySmall,
                        color = Ios.secondaryLabel(),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                if (host.updatedAt > 0) {
                    Text(
                        formatTime(host.updatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = Ios.tertiaryLabel(),
                        maxLines = 1,
                    )
                }
            }
        }
    }
    if (menu) {
        IosActionSheet(
            title = host.host,
            detail = {
                SheetDetailRow("地区", host.region.ifEmpty { "未设置" })
                SheetDetailRow("运营商", host.operator.ifEmpty { "未设置" })
                SheetDetailRow("目标名称", host.channelName.ifEmpty { "未命名目标" })
                SheetDetailRow("目标地址", host.target.trimStart('/'), mono = true)
                SheetDetailRow("播放地址", host.playUrl, mono = true)
                SheetDetailRow("延迟", formatDuration(host.delay))
                SheetDetailRow("更新时间", formatTime(host.updatedAt))
            },
            actions = listOf(
                SheetAction("测延迟", Icons.Outlined.Speed) { onTest() },
                SheetAction("复制全部信息", Icons.Outlined.ContentCopy) { onCopy() },
                SheetAction("删除主机", Icons.Outlined.Delete, destructive = true) { onDelete() },
            ),
            onDismiss = { menu = false },
        )
    }
}

@Composable
private fun OrphanCard(entry: CachedEntry, busy: Boolean, onCheck: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    entry.host,
                    style = MonoStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                    color = Ios.label(),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    "uid ${entry.uid.ifEmpty { "-" }} · " + when (entry.status) {
                        1 -> "在线"
                        -1 -> "离线"
                        else -> "未检测"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = Ios.tertiaryLabel(),
                )
            }
            Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (busy) {
                    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Ios.accent())
                    }
                } else {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onCheck() }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text("检测", style = MaterialTheme.typography.bodyMedium, color = Ios.accent())
                    }
                }
                SmallIconButton(Icons.Outlined.Delete, "删除", Ios.danger(), onClick = onDelete)
            }
        }
    }
}
