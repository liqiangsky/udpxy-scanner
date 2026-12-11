package com.udpxyscanner.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.udpxyscanner.app.data.Notifier
import com.udpxyscanner.app.data.Reporter
import com.udpxyscanner.app.data.ScanEngine
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private data class TabItem(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val TABS = listOf(
    TabItem("概览", Icons.Outlined.Home, Icons.Filled.Home),
    TabItem("扫描", Icons.Outlined.TravelExplore, Icons.Filled.TravelExplore),
    TabItem("订阅", Icons.Outlined.RssFeed, Icons.Filled.RssFeed),
    TabItem("主机", Icons.Outlined.Dns, Icons.Filled.Dns),
    TabItem("设置", Icons.Outlined.Settings, Icons.Filled.Settings),
)

@Composable
fun AppRoot() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showLogs by remember { mutableStateOf(false) }
    var showReportConfig by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val sheetHost = remember { SheetHost() }
    // 切换 Tab 时保留各屏的筛选 / 分段等交互状态
    val stateHolder = rememberSaveableStateHolder()

    var editorOpen by remember { mutableStateOf(false) }
    // 主机页内部「可用主机 / 游离主机」分段，提升到根节点，便于从概览卡片直接定位到对应分段
    var hostSubTab by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    var lastBackPress by remember { mutableStateOf(0L) }
    // 仅在编辑器、日志页、动作弹层都关闭时接管返回：第一次提示，2 秒内再按一次才退出 App
    BackHandler(enabled = !editorOpen && !showLogs && !sheetHost.visible && !showReportConfig) {
        val now = System.currentTimeMillis()
        if (now - lastBackPress < 2000) {
            (context as? ComponentActivity)?.finish()
        } else {
            lastBackPress = now
            Toast.makeText(context, "再按一次退出应用", Toast.LENGTH_SHORT).show()
        }
    }
    // 引擎结束 / 结果事件统一在这里弹 toast：非当前 Tab 的页面不在组合中，挂到各页会收不到
    LaunchedEffect(Unit) {
        launch {
            ScanEngine.scanEvent.collect { msg ->
                if (!msg.isNullOrBlank()) {
                    snackbar.showSnackbar(msg)
                    ScanEngine.scanEvent.value = null
                }
            }
        }
        launch {
            ScanEngine.subEvent.collect { msg ->
                if (!msg.isNullOrBlank()) {
                    snackbar.showSnackbar(msg)
                    ScanEngine.subEvent.value = null
                }
            }
        }
        launch {
            Reporter.pushEvent.collect { ev ->
                if (ev != null) {
                    snackbar.showSnackbar(if (ev.ok) "上报成功" else "上报失败：${ev.message}")
                    Reporter.pushEvent.value = null
                }
            }
        }
        // 扫描 / 拉取进度同步到通知栏：有任务在跑就刷新常驻通知，全部空闲后移除
        launch {
            combine(
                ScanEngine.scanState,
                ScanEngine.subsRunning,
                ScanEngine.subRuns,
                ScanEngine.subQueuedIds,
            ) { scan, subRunning, subs, queued ->
                Notifier.post(scan, subRunning, subs, queued.size)
            }.collect { }
        }
    }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    CompositionLocalProvider(LocalSheetHost provides sheetHost) {
        Box(
            Modifier
                .fillMaxSize()
                // 点输入框以外的空白处：清焦点、收键盘；点按钮/行等子控件由其自身 clickable 消费，这里不会重复触发
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    focusManager.clearFocus()
                    keyboard?.hide()
                },
        ) {
            Scaffold(
                containerColor = Ios.background(),
                snackbarHost = { },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when (tab) {
                        0 -> stateHolder.SaveableStateProvider(0) {
                            HomeScreen(
                                snackbar = snackbar,
                                onOpenLogs = { showLogs = true },
                                onNavigate = { top, sub ->
                                    if (top == 3) hostSubTab = sub
                                    tab = top
                                },
                            )
                        }
                        1 -> stateHolder.SaveableStateProvider(1) { ConfigsScreen(snackbar, onEditorOpenChange = { editorOpen = it }) }
                        2 -> stateHolder.SaveableStateProvider(2) { SubscriptionsScreen(snackbar, onEditorOpenChange = { editorOpen = it }) }
                        3 -> stateHolder.SaveableStateProvider(3) { HostsScreen(snackbar, tab = hostSubTab, onTabChange = { hostSubTab = it }) }
                        else -> stateHolder.SaveableStateProvider(4) { SettingsScreen(snackbar, onOpenLogs = { showLogs = true }, onOpenReport = { showReportConfig = true }) }
                    }
                }
            }
            // 胶囊导航浮在内容最上层，不占用列表布局位置：列表可滚动到胶囊下方，胶囊盖在其上
            if (!editorOpen && !showLogs && !showReportConfig) {
                Box(Modifier.align(Alignment.BottomCenter)) {
                    IosTabBar(tab) { tab = it }
                }
            }
            // 日志全屏页面覆盖在列表与胶囊之上，与新建/编辑页同一层级；弹层仍在其最上层
            if (showLogs) {
                LogsPage(onDismiss = { showLogs = false })
            }
            // 上报配置全屏页：与日志页同一层级，盖住底部胶囊导航
            if (showReportConfig) {
                ReportConfigPage(onDismiss = { showReportConfig = false }, snackbar = snackbar)
            }
            // 长按弹层铺在整页最上层，盖住底部导航
            SheetHostLayer(sheetHost)
            // 提示浮层放在所有全屏页（日志、上报配置）与弹层之上，避免被盖住看不见
            IosSnackbarHost(snackbar)
        }
    }
}

/** iOS 风深色 HUD 浮层：圆角胶囊、白字、底部居中；宿主自行计时 3 秒后主动关闭。 */
@Composable
private fun IosSnackbarHost(state: SnackbarHostState) {
    val data = state.currentSnackbarData
    var message by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    // 不依赖 Material3 SnackbarHost 的内置计时：这里自己控制显示时长并主动 dismiss，
    // 否则只挂自定义浮层时 currentSnackbarData 不会被清除，提示会一直常驻。
    LaunchedEffect(data) {
        if (data == null) {
            visible = false
            return@LaunchedEffect
        }
        message = data.visuals.message
        visible = true
        // delay 被取消（连续提示、页面切换、组合重启等）时也要复位隐藏；finally 兜底，避免浮层常驻
        try {
            kotlinx.coroutines.delay(3000)
        } finally {
            visible = false
        }
        data.dismiss()
    }
    if (visible) {
        Box(
            Modifier.fillMaxSize().padding(bottom = 92.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                Modifier
                    .padding(horizontal = 32.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xE61C1C1E))
                    .padding(horizontal = 18.dp, vertical = 11.dp),
            ) {
                Text(
                    message,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun IosTabBar(selected: Int, onSelect: (Int) -> Unit) {
    val dark = isSystemInDarkTheme()
    // Android 无法对下层滚动内容做系统级高斯模糊，这里用半透明磨砂色 + 细边框模拟 iOS 毛玻璃：
    // 滚到胶囊下方的列表卡片颜色会透过半透明背景显现出来。
    val barColor = Ios.card().copy(alpha = if (dark) 0.82f else 0.88f)
    val borderColor = Ios.separator().copy(alpha = if (dark) 0.25f else 0.4f)
    Box(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .shadow(elevation = 10.dp, shape = RoundedCornerShape(30.dp), clip = false)
                .clip(RoundedCornerShape(30.dp))
                .background(barColor)
                .border(1.dp, borderColor, RoundedCornerShape(30.dp)),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TABS.forEachIndexed { index, item ->
                val active = index == selected
                // 激活色对应概览模块配色：扫描=紫、订阅=绿、主机=蓝；概览/设置无对应模块，用默认蓝
                val activeColor = when (index) {
                    1 -> Ios.purple
                    2 -> Ios.green
                    3 -> Ios.blue
                    else -> Ios.accent()
                }
                Column(
                    Modifier
                        .weight(1f)
                        .iosClickable { onSelect(index) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        if (active) item.selectedIcon else item.icon,
                        contentDescription = item.label,
                        tint = if (active) activeColor else Ios.secondaryLabel(),
                        modifier = Modifier.size(23.dp),
                    )
                    Text(
                        item.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (active) activeColor else Ios.secondaryLabel(),
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}
