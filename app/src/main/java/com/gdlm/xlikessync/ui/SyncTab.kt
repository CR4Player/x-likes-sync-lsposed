package com.gdlm.xlikessync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gdlm.xlikessync.UiSnapshot
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val INTERVAL_MINUTES = intArrayOf(15, 30, 60, 120, 360, 0)

internal fun LazyListScope.SyncTab(
    snapshot: UiSnapshot,
    serverUrl: String,
    syncToken: String,
    syncing: Boolean,
    onServerUrlChange: (String) -> Unit,
    onSyncTokenChange: (String) -> Unit,
    onSaveConfig: () -> Unit,
    onSyncNow: () -> Unit,
    onForceSync: () -> Unit,
    onPickLikeJs: () -> Unit,
    onSelectInterval: (Int) -> Unit,
) {
    item {
        Card(insideMargin = PaddingValues(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "NAS 同步服务 (gallery-dl-manager)",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                TextField(
                    value = serverUrl,
                    onValueChange = onServerUrlChange,
                    label = "服务地址 (例如 http://192.168.1.10:8766)",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextField(
                    value = syncToken,
                    onValueChange = onSyncTokenChange,
                    label = "同步 Token (对应设置页 twitter_sync_token)",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(
                        text = "保存配置",
                        onClick = onSaveConfig,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                    TextButton(
                        text = if (syncing) "同步中..." else "立即同步",
                        onClick = onSyncNow,
                        enabled = !syncing,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(
                        text = "强制全量同步",
                        onClick = onForceSync,
                        enabled = !syncing,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "导入 like.js",
                        onClick = onPickLikeJs,
                        enabled = !syncing,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    item {
        val selectedIndex = INTERVAL_MINUTES.indexOf(snapshot.syncIntervalMin).let {
            if (it >= 0) it else 1
        }
        Card {
            OverlaySpinnerPreference(
                title = "自动同步周期",
                summary = "X 启动读取配置时按设定间隔自动检查 NAS 更新",
                startAction = {
                    Icon(
                        Icons.Rounded.Schedule,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp),
                        tint = MiuixTheme.colorScheme.onBackground,
                    )
                },
                items = listOf(
                    DropdownItem("15 分钟"),
                    DropdownItem("30 分钟 (推荐)"),
                    DropdownItem("1 小时"),
                    DropdownItem("2 小时"),
                    DropdownItem("6 小时"),
                    DropdownItem("仅手动同步"),
                ),
                selectedIndex = selectedIndex,
                onSelectedIndexChange = { idx ->
                    onSelectInterval(INTERVAL_MINUTES[idx.coerceIn(0, INTERVAL_MINUTES.lastIndex)])
                },
            )
            BasicComponent(
                title = "本地归档与队列",
                summary = "已缓存 ${snapshot.idsCount} 条 (v${snapshot.idsVersion}) · 待补传 ${snapshot.pendingPushCount} 条",
            )
            BasicComponent(
                title = "最近同步状态",
                summary = snapshot.lastSyncSummary,
            )
        }
    }
}
