package com.udpxyscanner.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.udpxyscanner.app.data.AppLog
import com.udpxyscanner.app.data.LocalDb
import com.udpxyscanner.app.data.REGION_OPTIONS
import com.udpxyscanner.app.data.ScanConfig
import com.udpxyscanner.app.data.ScanEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 运营商模板的常用选项（其余选项从已有配置里取）。 */
private val OPERATOR_PRESETS = listOf("中国电信", "中国联通", "中国移动")


@Composable
fun ConfigsScreen(snackbar: SnackbarHostState, onEditorOpenChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val db = remember { LocalDb.get(context) }
    val scope = rememberCoroutineScope()

    var configs by remember { mutableStateOf<List<ScanConfig>>(emptyList()) }
    var uids by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var editing by remember { mutableStateOf<ScanConfig?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ScanConfig?>(null) }
    LaunchedEffect(showEditor) { onEditorOpenChange(showEditor) }
    var statusFilter by rememberSaveable { mutableStateOf(0) }
    var regionFilter by rememberSaveable { mutableStateOf("") }
    var operatorFilter by rememberSaveable { mutableStateOf("") }
    var keyword by rememberSaveable { mutableStateOf("") }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    val scan by ScanEngine.scanState.collectAsState()
    val scanQueuedIds by ScanEngine.scanQueuedIds.collectAsState()

    suspend fun reload() {
        try {
            configs = withContext(LocalDb.DbIo) { db.configs() }
            uids = withContext(LocalDb.DbIo) { db.enabledUids() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("读取扫描配置失败：${e.message}")
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }
    LaunchedEffect(scan.running, scan.name) { reload() }

    val operators = (OPERATOR_PRESETS + configs.map { it.operator }).filter { it.isNotBlank() }.distinct()

    val shown = configs.filter { cfg ->
        (statusFilter == 0 || (statusFilter == 1 && cfg.enabled) || (statusFilter == 2 && !cfg.enabled)) &&
            (regionFilter.isEmpty() || cfg.region == regionFilter) &&
            (operatorFilter.isEmpty() || cfg.operator == operatorFilter) &&
            (keyword.isBlank() || listOf(cfg.name, cfg.targetName, cfg.targetAddress)
                .any { it.contains(keyword.trim(), ignoreCase = true) })
    }

    if (pendingDelete != null) {
        ConfirmDialog(
            title = "删除配置",
            text = "确定删除「${pendingDelete!!.name}」？主机池中的数据不受影响。",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                val target = pendingDelete
                pendingDelete = null
                if (target != null) {
                    scope.launch {
                        withContext(LocalDb.DbIo) { db.deleteConfig(target.id) }
                        ScanEngine.cancelQueuedConfig(target.id)
                        reload()
                        snackbar.showSnackbar("配置已删除")
                    }
                }
            },
            onDismiss = { pendingDelete = null },
        )
    }

    if (showEditor) {
        ConfigEditorPage(
            initial = editing ?: ScanConfig(),
            dataSources = if (uids.isEmpty()) db.subscriptions().map { it.uid }.distinct() else uids,
            operatorOptions = (OPERATOR_PRESETS + configs.map { it.operator })
                .filter { it.isNotBlank() }
                .distinct(),
            regionOptions = REGION_OPTIONS,
            onDismiss = { showEditor = false },
            onSave = { saved ->
                scope.launch {
                    withContext(LocalDb.DbIo) { db.saveConfig(saved) }
                    reload()
                    snackbar.showSnackbar("配置已保存")
                }
                showEditor = false
            },
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "扫描配置",
            (if (shown.size == configs.size) "${configs.size} 个配置" else "${shown.size} / ${configs.size} 个配置") +
                (if (scan.running && scan.name.isNotBlank()) " · 扫描中：${scan.name}" else "") +
                (if (scanQueuedIds.isNotEmpty()) " · 排队 ${scanQueuedIds.size}" else ""),
        ) {
            if (scan.running) {
                IosIconButton(Icons.Outlined.Stop, "停止", tint = Ios.danger(), iconSize = 21) {
                    ScanEngine.stopScan()
                }
            } else {
                IosIconButton(Icons.Outlined.PlayArrow, "扫描全部", tint = Ios.accent(), iconSize = 21) {
                    scope.launch {
                        val ids = withContext(LocalDb.DbIo) { db.enabledConfigIds() }
                        if (ids.isEmpty()) snackbar.showSnackbar("没有启用的配置")
                        else {
                            ScanEngine.runConfigs(ids)
                            snackbar.showSnackbar(if (scan.running) "已加入扫描队列" else "开始扫描全部")
                        }
                    }
                }
            }
            IosIconButton(Icons.Outlined.Add, "新建", tint = Ios.accent(), iconSize = 22) {
                editing = ScanConfig(); showEditor = true
            }
        }

        if (loading && configs.isEmpty()) {
            IosLoading()
        } else if (configs.isEmpty()) {
            EmptyHint("还没有扫描配置\n新建一个：不选数据源默认用全部订阅")
        } else {
            Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterPill(
                        label = when (statusFilter) {
                            1 -> "启用"
                            2 -> "停用"
                            else -> "状态"
                        },
                        active = statusFilter != 0,
                        onClick = { picker = "status" },
                    )
                    FilterPill(
                        label = regionFilter.ifEmpty { "地区" },
                        active = regionFilter.isNotEmpty(),
                        onClick = { picker = "region" },
                    )
                    FilterPill(
                        label = operatorFilter.ifEmpty { "运营商" },
                        active = operatorFilter.isNotEmpty(),
                        onClick = { picker = "operator" },
                    )
                    if (statusFilter != 0 || regionFilter.isNotEmpty() || operatorFilter.isNotEmpty() || keyword.isNotEmpty()) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Ios.fill())
                                .iosClickable {
                                    statusFilter = 0
                                    regionFilter = ""
                                    operatorFilter = ""
                                    keyword = ""
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("重置", style = MaterialTheme.typography.bodyMedium, color = Ios.secondaryLabel())
                        }
                    }
                }
                IosSearchField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    placeholder = "搜索配置名称 / 目标名称 / 目标地址",
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (shown.isEmpty()) {
                EmptyHint("没有匹配的配置\n试试切换状态、地区或清空搜索")
            } else {
                val listState = rememberLazyListState()
                LaunchedEffect(scan.id) {
                    val i = shown.indexOfFirst { it.id == scan.id }
                    if (scan.id != 0L && i >= 0) listState.animateScrollToItem(i)
                }
                LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 100.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                shown.forEachIndexed { index, cfg ->
                    item {
                        val isCurrent = scan.running && scan.id == cfg.id
                        val isQueued = cfg.id in scanQueuedIds
                        IosCard(background = when {
                            isCurrent -> Ios.accent().copy(alpha = 0.08f)
                            isQueued -> Ios.warn().copy(alpha = 0.08f)
                            else -> Ios.card()
                        }) {
                            ConfigCard(
                                cfg = cfg,
                                running = isCurrent,
                                queued = isQueued,
                                progress = if (isCurrent) scan else null,
                                onRun = {
                                    if (scan.running) scope.launch { snackbar.showSnackbar("已加入扫描队列") }
                                    else scope.launch { snackbar.showSnackbar("开始扫描：${cfg.name}") }
                                    ScanEngine.runConfigs(listOf(cfg.id))
                                },
                                onStop = {
                                    ScanEngine.stopConfig(cfg.id)
                                    scope.launch { snackbar.showSnackbar("已停止当前配置") }
                                },
                                onCancelQueue = {
                                    ScanEngine.cancelQueuedConfig(cfg.id)
                                    scope.launch { snackbar.showSnackbar("已取消排队") }
                                },
                                onEdit = { editing = cfg; showEditor = true },
                                onDelete = { pendingDelete = cfg },
                            )
                        }
                    }
                }
                }
            }
        }
    }

    when (picker) {
        "status" -> IosSelectSheet(
            title = "选择状态",
            options = listOf("全部状态", "启用", "停用"),
            selected = setOf(
                when (statusFilter) {
                    1 -> "启用"
                    2 -> "停用"
                    else -> "全部状态"
                }
            ),
            onSelect = { picked ->
                statusFilter = when (picked) {
                    "启用" -> 1
                    "停用" -> 2
                    else -> 0
                }
                picker = null
            },
            onDismiss = { picker = null },
        )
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

}

@Composable
private fun ConfigCard(
    cfg: ScanConfig,
    running: Boolean,
    queued: Boolean,
    progress: ScanEngine.ScanState?,
    onRun: () -> Unit,
    onStop: () -> Unit,
    onCancelQueue: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().iosPress(onClick = { menu = true })) {
        val dim = !cfg.enabled
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        cfg.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (dim) Ios.secondaryLabel() else Ios.label(),
                        modifier = Modifier.weight(1f),
                    )
                    val statusText = when {
                        running -> "扫描中"
                        queued -> "排队中"
                        else -> null
                    }
                    if (statusText != null) {
                        Text(
                            statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (running) Ios.accent() else Ios.warn(),
                        )
                    }
                }
                Text(
                    listOf(cfg.region.ifEmpty { "未设置" }, cfg.operator.ifEmpty { "未设置" })
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (dim) Ios.tertiaryLabel() else Ios.secondaryLabel(),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    listOf(
                        cfg.targetName.ifEmpty { "未命名目标" },
                        cfg.targetAddress.trimStart('/').ifEmpty { "未设置" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (dim) Ios.tertiaryLabel() else Ios.secondaryLabel(),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                if (running && progress != null) {
                    Text(
                        "${progress.phase} ${progress.done}/${progress.candidates}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Ios.accent(),
                    )
                }
            }
        }
    }
    if (menu) {
        val actions = buildList {
            when {
                running -> add(SheetAction("停止扫描", Icons.Outlined.Stop) { onStop() })
                queued -> add(SheetAction("取消排队", Icons.Outlined.Schedule) { onCancelQueue() })
                cfg.enabled -> add(SheetAction("开始扫描", Icons.Outlined.PlayArrow) { onRun() })
            }
            if (!running && !queued) {
                add(SheetAction("编辑配置", Icons.Outlined.Edit) { onEdit() })
            }
            if (!running) {
                add(SheetAction("删除配置", Icons.Outlined.Delete, destructive = true) { onDelete() })
            }
        }
        IosActionSheet(
            title = cfg.name,
            actions = actions,
            onDismiss = { menu = false },
            detail = {
                SheetDetailRow("地区", cfg.region.ifEmpty { "未设置" })
                SheetDetailRow("运营商", cfg.operator.ifEmpty { "未设置" })
                SheetDetailRow("目标名称", cfg.targetName.ifEmpty { "未命名目标" })
                SheetDetailRow("目标地址", cfg.targetAddress.trimStart('/'), mono = true)
                SheetDetailRow("数据源", cfg.dataSource.ifBlank { "全部启用订阅" })
                if (cfg.createdAt > 0) SheetDetailRow("创建时间", formatTime(cfg.createdAt))
                if (running && progress != null) {
                    SheetDetailRow("进度", "${progress.phase} ${progress.done}/${progress.candidates}")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfigEditorPage(
    initial: ScanConfig,
    dataSources: List<String>,
    operatorOptions: List<String>,
    regionOptions: List<String>,
    onDismiss: () -> Unit,
    onSave: (ScanConfig) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var region by remember { mutableStateOf(initial.region) }
    var operator by remember { mutableStateOf(initial.operator) }
    var targetName by remember { mutableStateOf(initial.targetName) }
    var targetAddress by remember { mutableStateOf(initial.targetAddress) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var selected by remember {
        mutableStateOf(initial.dataSource.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet())
    }
    var sourceMenu by remember { mutableStateOf(false) }
    var regionMenu by remember { mutableStateOf(false) }
    var operatorMenu by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }

    fun isDirty() = name.trim() != initial.name.trim() || region != initial.region ||
        operator != initial.operator || targetName.trim() != initial.targetName.trim() ||
        targetAddress.trim() != initial.targetAddress.trim() || enabled != initial.enabled ||
        selected != initial.dataSource.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    val valid = name.trim().isNotEmpty() && operator.trim().isNotEmpty() &&
        targetName.trim().isNotEmpty() && targetAddress.trim().isNotEmpty()

    // 系统返回 / 侧滑返回：未保存先弹离开确认，无改动才关闭编辑器；不要再让返回一路退出 App
    androidx.activity.compose.BackHandler {
        when {
            confirmExit -> confirmExit = false
            isDirty() -> confirmExit = true
            else -> onDismiss()
        }
    }

    Column(Modifier.fillMaxSize().background(Ios.background()).imePadding()) {
        FormPageHeader(
            title = if (initial.id == 0L) "新建扫描配置" else "编辑扫描配置",
            confirmEnabled = valid,
            onCancel = { if (isDirty()) confirmExit = true else onDismiss() },
            onConfirm = {
                onSave(
                    initial.copy(
                        name = name.trim(),
                        dataSource = selected.joinToString(","),
                        region = region.trim(),
                        operator = operator.trim(),
                        targetName = targetName.trim(),
                        targetAddress = targetAddress.trim(),
                        enabled = enabled,
                    )
                )
            },
        )
        FormContentScroll {
        IosTextField(
            label = "配置名称",
            value = name,
            onValueChange = { name = it },
            placeholder = "如 湖南移动",
            modifier = Modifier.fillMaxWidth(),
        )

        IosPickerField(
            label = "数据源（不选 = 全部启用订阅）",
            value = when {
                selected.isEmpty() -> "全部启用订阅"
                else -> dataSources.filter { it in selected }.joinToString(", ")
                    .ifEmpty { "已选 ${selected.size} 项" }
            },
            onClick = { if (dataSources.isNotEmpty()) sourceMenu = true },
            modifier = Modifier.fillMaxWidth(),
        )
        if (sourceMenu) {
            IosSelectSheet(
                title = "选择数据源",
                options = listOf("全部启用订阅") + dataSources,
                selected = if (selected.isEmpty()) setOf("全部启用订阅") else selected,
                multi = true,
                onSelect = { picked ->
                    selected = when {
                        picked == "全部启用订阅" -> emptySet()
                        picked in selected -> selected - picked
                        else -> selected + picked
                    }
                },
                onDismiss = { sourceMenu = false },
            )
        }

        IosPickerField(
            label = "地区",
            value = region.ifEmpty { "请选择地区" },
            onClick = { regionMenu = true },
            modifier = Modifier.fillMaxWidth(),
        )
        if (regionMenu) {
            IosSelectSheet(
                title = "选择地区",
                options = regionOptions,
                selected = setOf(region),
                onSelect = { picked ->
                    region = picked
                    regionMenu = false
                },
                onDismiss = { regionMenu = false },
            )
        }

        IosPickerField(
            label = "运营商",
            value = operator.ifEmpty { "请选择运营商" },
            onClick = { operatorMenu = true },
            modifier = Modifier.fillMaxWidth(),
        )
        if (operatorMenu) {
            IosSelectSheet(
                title = "选择运营商",
                options = operatorOptions,
                selected = setOf(operator),
                onSelect = { picked ->
                    operator = picked
                    operatorMenu = false
                },
                onDismiss = { operatorMenu = false },
            )
        }
        IosTextField(
            label = "目标名称",
            value = targetName,
            onValueChange = { targetName = it },
            placeholder = "CCTV1",
            modifier = Modifier.fillMaxWidth(),
        )
        IosTextField(
            label = "目标地址（如 239.1.1.1:5000）",
            value = targetAddress,
            onValueChange = { targetAddress = it },
            placeholder = "239.1.1.1:5000",
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("启用", style = MaterialTheme.typography.bodyLarge, color = Ios.label(), modifier = Modifier.weight(1f))
            IosSwitch(enabled, onCheckedChange = { enabled = it })
        }
        }
    }
    if (confirmExit) {
        ConfirmDialog(
            title = "放弃更改？",
            text = "已填写的内容还没保存，确定离开吗？",
            confirmText = "放弃",
            destructive = true,
            onConfirm = onDismiss,
            onDismiss = { confirmExit = false },
        )
    }
}
