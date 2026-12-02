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
import androidx.compose.ui.unit.dp
import com.gdlm.xlikessync.UiSnapshot
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val INTERVAL_MINUTES = intArrayOf(15, 30, 60, 120, 360, 0)
private val SyncTitleMargin = PaddingValues(horizontal = 16.dp, vertical = 4.dp)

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
    onSelectInterval: (Int) -> Unit,
    onRefreshProfiles: () -> Unit,
    onToggleProfileFilter: (Int, Boolean) -> Unit,
) {
    item { SmallTitle(text = "NAS 同步服务", insideMargin = SyncTitleMargin) }

    item {
        Card(insideMargin = PaddingValues(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(
                    value = serverUrl,
                    onValueChange = onServerUrlChange,
                    label = "服务地址（如 http://192.168.1.10:8766）",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextField(
                    value = syncToken,
                    onValueChange = onSyncTokenChange,
                    label = "Sync Token（控制台 Twitter 同步页获取）",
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
                        text = "全量同步",
                        onClick = onForceSync,
                        enabled = !syncing,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "刷新凭据",
                        onClick = onRefreshProfiles,
                        enabled = !syncing,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    item { SmallTitle(text = "凭据展示范围", insideMargin = SyncTitleMargin) }

    item {
        Card {
            if (snapshot.profiles.isEmpty()) {
                BasicComponent(
                    title = "暂未获取服务器凭据",
                    summary = "配置地址与 Token 后点击「刷新凭据」，可按账号筛选补亮范围",
                )
            } else {
                snapshot.profiles.forEach { prof ->
                    val checked = !snapshot.profileFilterCustom || snapshot.selectedProfileIds.contains(prof.id)
                    val summary = buildString {
                        append("${prof.count} 条")
                        if (prof.accountHandle.isNotEmpty()) append(" · @${prof.accountHandle}")
                        else if (prof.accountId.isNotEmpty()) append(" · UID ${prof.accountId}")
                        if (!prof.identityReady) append(" · 未绑校验身份")
                    }
                    SuperSwitch(
                        title = if (prof.isDefault) "${prof.name} (默认)" else prof.name,
                        summary = summary,
                        checked = checked,
                        onCheckedChange = { isChecked -> onToggleProfileFilter(prof.id, isChecked) },
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    TextButton(
                        text = if (syncing) "同步中..." else "应用筛选并同步",
                        onClick = onForceSync,
                        enabled = !syncing,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    }

    item { SmallTitle(text = "同步策略与状态", insideMargin = SyncTitleMargin) }

    item {
        val selectedIndex = INTERVAL_MINUTES.indexOf(snapshot.syncIntervalMin).let {
            if (it >= 0) it else 1
        }
        Card {
            OverlaySpinnerPreference(
                title = "自动同步间隔",
                summary = "X 启动读取配置时按此间隔检查更新",
                startAction = {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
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
                title = "本地缓存",
                summary = "归档 ${snapshot.idsCount} 条 (v${snapshot.idsVersion}) · 保护 ${snapshot.patchedCacheSize} 条 · 待补传 ${snapshot.pendingPushCount} 条",
            )
            BasicComponent(
                title = "最近同步",
                summary = snapshot.lastSyncSummary,
            )
            if (snapshot.lastPushStatus.isNotBlank()) {
                BasicComponent(
                    title = "最近回传",
                    summary = snapshot.lastPushStatus,
                )
            }
        }
    }
}
