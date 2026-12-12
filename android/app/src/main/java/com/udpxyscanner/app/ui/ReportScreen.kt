package com.udpxyscanner.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.udpxyscanner.app.data.AppLog
import com.udpxyscanner.app.data.LocalDb
import com.udpxyscanner.app.data.Reporter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 数据上报配置页（独立于扫描参数保存）。
 * 上报接口地址与密钥保存在本机；上报由 Reporter 独立后台协程执行，退出本页不会中断，
 * 重进页面会恢复「上报中 / 上次上报时间与结果」状态。
 */
@Composable
fun ReportConfigPage(onDismiss: () -> Unit, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val db = remember { LocalDb.get(context) }
    val scope = rememberCoroutineScope()

    var endpoint by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var dbLastAt by remember { mutableStateOf(0L) }
    var dbLastResult by remember { mutableStateOf("") }

    // Reporter 内存状态优先；本次进程还没上报过时，用本机数据库里的上次记录兜底
    val state by Reporter.uiState.collectAsState()
    val pushing = state.running
    val lastAt = if (state.lastAt > 0L) state.lastAt else dbLastAt
    val lastResult = if (state.lastAt > 0L) state.lastResult else dbLastResult

    suspend fun reload() = withContext(LocalDb.DbIo) {
        try {
            endpoint = db.setting(LocalDb.KEY_REPORT_ENDPOINT)
            secret = db.setting(LocalDb.KEY_REPORT_SECRET)
            dbLastAt = db.setting(LocalDb.KEY_REPORT_LAST_AT, "0").toLongOrNull() ?: 0L
            dbLastResult = db.setting(LocalDb.KEY_REPORT_RESULT)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("读取上报配置失败：${e.message}")
        }
    }

    /** 只保存接口地址与密钥到本机，不触发上报。 */
    fun saveConfig() {
        if (pushing) return
        scope.launch {
            val e = endpoint.trim()
            val s = secret.trim()
            when {
                e.isEmpty() -> snackbar.showSnackbar("请填写上报接口地址")
                s.isEmpty() -> snackbar.showSnackbar("请填写接口密钥")
                else -> {
                    withContext(LocalDb.DbIo) {
                        db.setSettings(
                            mapOf(
                                LocalDb.KEY_REPORT_ENDPOINT to e,
                                LocalDb.KEY_REPORT_SECRET to s,
                            )
                        )
                    }
                    snackbar.showSnackbar("配置已保存")
                }
            }
        }
    }

    fun doPush() {
        if (pushing) return
        val bad = Reporter.check(endpoint, secret)
        if (bad != null) {
            scope.launch { snackbar.showSnackbar(bad.message) }
            return
        }
        Reporter.start(db, endpoint, secret)
    }

    LaunchedEffect(Unit) { reload() }
    BackHandler { onDismiss() }

    Column(
        Modifier
            .fillMaxSize()
            .background(Ios.background())
            .statusBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("数据上报", style = MaterialTheme.typography.titleLarge, color = Ios.label())
                Text(
                    "上报接口与密钥保存在本机，GitHub 凭证由 Worker 保管",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ios.secondaryLabel(),
                )
            }
            IosIconButton(Icons.Outlined.Close, "关闭", tint = Ios.accent(), iconSize = 20, onClick = onDismiss)
        }
        HorizontalDivider(thickness = 0.5.dp, color = Ios.separator())

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        ) {
            item {
                IosGroup("上报配置") {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IosRow(
                            "上次上报",
                            subtitle = if (lastAt > 0) "${formatTime(lastAt)} · ${lastResult.ifBlank { "—" }}" else "尚未上报",
                        )
                        IosDivider(inset = 0)
                        IosTextField("上报接口地址（Cloudflare Worker）", endpoint, { endpoint = it }, placeholder = "https://your-worker.your-account.workers.dev")
                        IosTextField("接口密钥", secret, { secret = it }, placeholder = "与 Worker 环境变量 REPORT_SECRET 一致")
                        IosSecondaryButton(
                            "保存配置",
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !pushing,
                        ) { saveConfig() }
                        IosPrimaryButton(
                            if (pushing) "上报中…" else "立即上报",
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !pushing,
                        ) { doPush() }
                        Text(
                            "仅上报主机记录：按 地区+运营商 分成 省份拼音-运营商.json（如 shanxi-telecom.json），另生成 data/index.json 索引清单。",
                            style = MaterialTheme.typography.bodySmall,
                            color = Ios.secondaryLabel(),
                        )
                    }
                }
            }
        }
    }
}
