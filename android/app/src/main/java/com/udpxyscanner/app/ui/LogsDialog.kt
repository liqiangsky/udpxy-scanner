package com.udpxyscanner.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.udpxyscanner.app.data.AppLog

/** 运行日志：与新建/编辑页一致的全屏页面覆盖（不再使用独立 Dialog 窗口）。 */
@Composable
fun LogsPage(onDismiss: () -> Unit) {
    val logs by AppLog.lines.collectAsState()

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
                Text("运行日志", style = MaterialTheme.typography.titleLarge, color = Ios.label())
                Text(
                    "${logs.size} 条 · 含时间与级别",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ios.secondaryLabel(),
                )
            }
            IosIconButton(Icons.Outlined.DeleteSweep, "清空", iconSize = 20) { AppLog.clear() }
            IosIconButton(Icons.Outlined.Close, "关闭", tint = Ios.accent(), iconSize = 20, onClick = onDismiss)
        }
        HorizontalDivider(thickness = 0.5.dp, color = Ios.separator())

        if (logs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无日志", style = MaterialTheme.typography.bodyMedium, color = Ios.secondaryLabel())
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                reverseLayout = true,
            ) {
                items(logs.asReversed()) { line ->
                    Text(
                        line.text,
                        style = MonoStyle,
                        color = when (line.level) {
                            "E" -> Ios.danger()
                            "W" -> Ios.orange
                            "S" -> Ios.green
                            "D" -> Ios.tertiaryLabel()
                            else -> Ios.secondaryLabel()
                        },
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        }
    }
}
