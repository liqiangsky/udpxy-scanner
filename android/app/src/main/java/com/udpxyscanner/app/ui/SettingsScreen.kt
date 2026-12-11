package com.udpxyscanner.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(snackbar: SnackbarHostState, onOpenLogs: () -> Unit, onOpenReport: () -> Unit) {
    val context = LocalContext.current
    val db = remember { LocalDb.get(context) }
    val scope = rememberCoroutineScope()

    var concurrency by remember { mutableIntStateOf(30) }
    var timeout by remember { mutableIntStateOf(5) }
    var configDelay by remember { mutableIntStateOf(3) }

    suspend fun reload() = withContext(LocalDb.DbIo) {
        try {
            concurrency = db.intSetting(LocalDb.KEY_CONCURRENCY, 30)
            timeout = db.intSetting(LocalDb.KEY_TIMEOUT, 5)
            configDelay = db.intSetting(LocalDb.KEY_CONFIG_DELAY, 3).coerceIn(3, 10)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("读取设置失败：${e.message}")
        }
    }

    LaunchedEffect(Unit) { reload() }

    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item { ScreenHeader("设置") }

        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                IosGroup("扫描参数") {
                    SettingSlider(
                        title = "并发数",
                        value = concurrency.toFloat(),
                        display = "$concurrency",
                        range = 20f..64f,
                        steps = 43,
                        onChange = { concurrency = it.roundToInt() },
                    )
                    IosDivider()
                    SettingSlider(
                        title = "请求超时",
                        value = timeout.toFloat(),
                        display = "${timeout}s",
                        range = 2f..10f,
                        steps = 7,
                        onChange = { timeout = it.roundToInt() },
                    )
                    IosDivider()
                    SettingSlider(
                        title = "配置间隔",
                        value = configDelay.toFloat(),
                        display = "${configDelay}s",
                        range = 3f..10f,
                        steps = 7,
                        onChange = { configDelay = it.roundToInt() },
                    )
                }
            }
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                IosPrimaryButton("保存参数", modifier = Modifier.fillMaxWidth()) {
                    scope.launch {
                        withContext(LocalDb.DbIo) {
                            db.setSettings(
                                mapOf(
                                    LocalDb.KEY_CONCURRENCY to concurrency.toString(),
                                    LocalDb.KEY_TIMEOUT to timeout.toString(),
                                    LocalDb.KEY_CONFIG_DELAY to configDelay.toString(),
                                )
                            )
                        }
                        snackbar.showSnackbar("参数已保存")
                    }
                }
            }
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                IosGroup("数据上报") {
                    IosRow(
                        "上报配置",
                        subtitle = "GitHub 仓库、Token 与主机上报",
                        onClick = onOpenReport,
                        trailing = { Text("›", style = MaterialTheme.typography.titleLarge, color = Ios.tertiaryLabel()) },
                    )
                }
            }
        }

        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                IosGroup("关于") {
                    IosRow("UDPXY 扫描", subtitle = "纯本地运行：SQLite 本地存储，无需服务器", detail = "v0.0.1")
                    IosDivider()
                    IosRow(
                        "运行日志",
                        onClick = onOpenLogs,
                        trailing = { Text("›", style = MaterialTheme.typography.titleLarge, color = Ios.tertiaryLabel()) },
                    )
                }
            }
        }
    }

}

@Composable
private fun SettingSlider(
    title: String,
    value: Float,
    display: String,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Ios.label(), modifier = Modifier.weight(1f))
            Text(display, style = MaterialTheme.typography.bodyMedium, color = Ios.secondaryLabel())
        }
        Spacer(Modifier.height(2.dp))
        IosSlider(
            value = value,
            range = range,
            steps = steps,
            onValueChange = onChange,
        )
    }
}
