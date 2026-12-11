package com.udpxyscanner.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.udpxyscanner.app.data.AppLog
import com.udpxyscanner.app.data.LocalDb
import com.udpxyscanner.app.data.ScanEngine
import com.udpxyscanner.app.data.SubItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SubscriptionsScreen(snackbar: SnackbarHostState, onEditorOpenChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val db = remember { LocalDb.get(context) }
    val scope = rememberCoroutineScope()

    var subs by remember { mutableStateOf<List<SubItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var editing by remember { mutableStateOf<SubItem?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SubItem?>(null) }
    LaunchedEffect(showEditor) { onEditorOpenChange(showEditor) }

    val runs by ScanEngine.subRuns.collectAsState()
    val running by ScanEngine.subsRunning.collectAsState()
    val queuedIds by ScanEngine.subQueuedIds.collectAsState()

    suspend fun reload() {
        try {
            subs = withContext(LocalDb.DbIo) { db.subscriptions() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("读取订阅失败：${e.message}")
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }
    LaunchedEffect(running) { reload() }
    LaunchedEffect(runs) { if (runs.isEmpty() && !running) reload() }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(4000)
            if (!loading) reload()
        }
    }

    if (pendingDelete != null) {
        ConfirmDialog(
            title = "删除订阅",
            text = "删除「${pendingDelete!!.name}」会同时清理该 uid 的游离主机（若没有其他订阅共用）。",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                val target = pendingDelete
                pendingDelete = null
                if (target != null) {
                    scope.launch {
                        withContext(LocalDb.DbIo) { db.deleteSub(target.id) }
                        ScanEngine.cancelQueuedSub(target.id)
                        reload()
                        snackbar.showSnackbar("订阅已删除")
                    }
                }
            },
            onDismiss = { pendingDelete = null },
        )
    }

    if (showEditor) {
        SubscriptionEditorPage(
            initial = editing ?: SubItem(),
            onDismiss = { showEditor = false },
            onSave = { item ->
                scope.launch {
                    withContext(LocalDb.DbIo) { db.saveSub(item) }
                    reload()
                    snackbar.showSnackbar("订阅已保存")
                }
                showEditor = false
            },
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "订阅源",
            "${subs.size} 个数据源" +
                (if (running) runs.values.firstOrNull()?.name?.takeIf { it.isNotBlank() }?.let { " · 拉取中：$it" } ?: "" else "") +
                (if (queuedIds.isNotEmpty()) " · 排队 ${queuedIds.size}" else ""),
        ) {
            if (running) {
                IosIconButton(Icons.Outlined.Stop, "停止", tint = Ios.danger(), iconSize = 21) {
                    ScanEngine.stopAllSubscriptions()
                }
            } else {
                IosIconButton(Icons.Outlined.PlayArrow, "全部拉取", tint = Ios.accent(), iconSize = 21) {
                    scope.launch {
                        val ids = withContext(LocalDb.DbIo) {
                            db.subscriptions().filter { it.enabled && it.url.isNotBlank() }.map { it.id }
                        }
                        if (ids.isEmpty()) snackbar.showSnackbar("没有可拉取的订阅")
                        else {
                            ScanEngine.fetchSubscriptions(ids)
                            snackbar.showSnackbar(if (running) "已加入拉取队列" else "开始拉取")
                        }
                    }
                }
            }
            IosIconButton(Icons.Outlined.Add, "新建", tint = Ios.accent(), iconSize = 22) {
                editing = SubItem(); showEditor = true
            }
        }

        if (loading && subs.isEmpty()) {
            IosLoading()
        } else if (subs.isEmpty()) {
            EmptyHint("还没有订阅源\n添加 API(JSON) 或文本(m3u) 订阅地址")
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 100.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                subs.forEachIndexed { index, sub ->
                    item {
                        val subRun = runs[sub.id]
                        val subQueued = sub.id in queuedIds
                        IosCard(background = when {
                            subRun != null -> Ios.accent().copy(alpha = 0.08f)
                            subQueued -> Ios.warn().copy(alpha = 0.08f)
                            else -> Ios.card()
                        }) {
                            SubCard(
                                sub = sub,
                                run = subRun,
                                queued = subQueued,
                                onFetch = {
                                    if (running) scope.launch { snackbar.showSnackbar("已加入拉取队列") }
                                    else scope.launch { snackbar.showSnackbar("开始拉取") }
                                    ScanEngine.fetchSubscriptions(listOf(sub.id))
                                },
                                onCancelQueue = {
                                    ScanEngine.cancelQueuedSub(sub.id)
                                    scope.launch { snackbar.showSnackbar("已取消排队") }
                                },
                                onStop = {
                                    ScanEngine.stopSubscription(sub.id)
                                    scope.launch { snackbar.showSnackbar("已停止拉取") }
                                },
                                onOpen = { editing = sub; showEditor = true },
                                onDelete = { pendingDelete = sub },
                            )
                        }
                    }
                }
            }
        }
    }

}

@Composable
private fun SubCard(
    sub: SubItem,
    run: ScanEngine.SubRun?,
    queued: Boolean,
    onFetch: () -> Unit,
    onCancelQueue: () -> Unit,
    onStop: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val dim = !sub.enabled
    Column(Modifier.fillMaxWidth().iosPress(onClick = { menu = true })) {
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        sub.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (dim) Ios.secondaryLabel() else Ios.label(),
                        modifier = Modifier.weight(1f),
                    )
                    val statusText = when {
                        run != null -> "拉取中"
                        queued -> "排队中"
                        else -> null
                    }
                    if (statusText != null) {
                        Text(
                            statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (run != null) Ios.accent() else Ios.warn(),
                        )
                    }
                }
                Text(
                    sub.url.ifBlank { "纯推送型订阅（无 URL）" },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (dim) Ios.tertiaryLabel() else Ios.secondaryLabel(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val metaParts = buildList {
                    if (!sub.type.equals("api", true)) add("类型 ${sub.type}")
                    add("上次 ${formatTime(sub.lastFetchAt)}")
                    if (sub.uid.isNotBlank()) add("UID ${sub.uid.trim()}")
                }
                Text(
                    metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (dim) Ios.tertiaryLabel() else Ios.secondaryLabel(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (run != null) {
                    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp, color = Ios.accent())
                        Text(
                            "${run.phase} ${run.checked}/${run.total}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Ios.accent(),
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }
        }
        }
    if (menu) {
        val actions = buildList {
            when {
                run != null -> add(SheetAction("停止拉取", Icons.Outlined.Stop) { onStop() })
                queued -> add(SheetAction("取消排队", Icons.Outlined.Schedule) { onCancelQueue() })
                sub.enabled && sub.url.isNotBlank() ->
                    add(SheetAction("开始拉取", Icons.Outlined.PlayArrow) { onFetch() })
            }
            if (run == null && !queued) {
                add(SheetAction("编辑订阅", Icons.Outlined.Edit) { onOpen() })
            }
            if (run == null) {
                add(SheetAction("删除订阅", Icons.Outlined.Delete, destructive = true) { onDelete() })
            }
        }
        IosActionSheet(title = sub.name, actions = actions, onDismiss = { menu = false })
    }
}

@Composable
private fun SubscriptionEditorPage(
    initial: SubItem,
    onDismiss: () -> Unit,
    onSave: (SubItem) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var uid by remember { mutableStateOf(initial.uid) }
    var url by remember { mutableStateOf(initial.url) }
    var type by remember { mutableStateOf(initial.type) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var confirmExit by remember { mutableStateOf(false) }

    fun isDirty() = name.trim() != initial.name.trim() || uid.trim() != initial.uid.trim() ||
        url.trim() != initial.url.trim() || type != initial.type || enabled != initial.enabled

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
            title = if (initial.id == 0L) "新建订阅" else "编辑订阅",
            confirmEnabled = name.trim().isNotEmpty() && uid.trim().isNotEmpty(),
            onCancel = { if (isDirty()) confirmExit = true else onDismiss() },
            onConfirm = {
                onSave(
                    initial.copy(
                        name = name.trim(),
                        uid = uid.trim(),
                        url = url.trim(),
                        type = type,
                        fetchCron = "",
                        enabled = enabled,
                    )
                )
            },
        )
        FormContentScroll {
        IosTextField(
            label = "名称",
            value = name,
            onValueChange = { name = it },
            placeholder = "如 GitHub",
            modifier = Modifier.fillMaxWidth(),
        )
        IosTextField(
            label = "来源标识 uid（如 github）",
            value = uid,
            onValueChange = { uid = it },
            placeholder = "github",
            modifier = Modifier.fillMaxWidth(),
        )
        IosTextField(
            label = "订阅地址（纯推送型留空）",
            value = url,
            onValueChange = { url = it },
            placeholder = "https://…/api/pull",
            modifier = Modifier.fillMaxWidth(),
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("格式", style = MaterialTheme.typography.labelMedium, color = Ios.secondaryLabel())
            IosSegmented(
                options = listOf("API / JSON", "文本 / m3u"),
                selected = if (type == "text") 1 else 0,
                onSelect = { type = if (it == 1) "text" else "api" },
            )
        }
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
