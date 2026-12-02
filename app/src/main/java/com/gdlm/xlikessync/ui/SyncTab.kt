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
import top.yukonga.miuix.kmp.preference.SwitchPreference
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
    onRefreshProfiles: () -> Unit,
    onToggleProfileFilter: (Int, Boolean) -> Unit,
    onSelectImportProfile: (Int) -> Unit,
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
        Card {
            if (snapshot.profiles.isEmpty()) {
                BasicComponent(
                    title = "服务器 Twitter 凭据筛选",
                    summary = "暂未获取凭据列表；拉取后可按账号独立筛选红心补亮范围并选择 like.js 导入目标",
                )
            } else {
                snapshot.profiles.forEach { prof ->
                    val checked = !snapshot.profileFilterCustom || snapshot.selectedProfileIds.contains(prof.id)
                    val idInfo = buildString {
                        append("${prof.count} 条记录")
                        if (prof.accountHandle.isNotEmpty()) append(" · @${prof.accountHandle}")
                        if (prof.accountId.isNotEmpty()) append(" · UID ${prof.accountId}")
                        if (!prof.identityReady) append(" · 未绑校验身份")
                    }
                    SwitchPreference(
                        title = if (prof.isDefault) "${prof.name} (默认)" else prof.name,
                        summary = idInfo,
                        checked = checked,
                        onCheckedChange = { isChecked -> onToggleProfileFilter(prof.id, isChecked) },
                    )
                }
                val selectedImportIdx = snapshot.profiles.indexOfFirst { it.id == snapshot.importProfileId }.let { idx ->
                    if (idx >= 0) idx else snapshot.profiles.indexOfFirst { it.identityReady && it.isDefault }
                        .takeIf { it >= 0 } ?: 0
                }
                OverlaySpinnerPreference(
                    title = "like.js 上传目标凭据",
                    summary = "手机端导入 like.js 时优先写入所选服务器凭据（需已绑定 UID / @handle）",
                    items = snapshot.profiles.map { prof ->
                        DropdownItem(prof.displayLabel() + if (!prof.identityReady) " [未绑身份]" else "")
                    },
                    selectedIndex = selectedImportIdx.coerceIn(0, snapshot.profiles.lastIndex),
                    onSelectedIndexChange = { idx ->
                        val picked = snapshot.profiles.getOrNull(idx)
                        if (picked != null) {
                            onSelectImportProfile(picked.id)
                        }
                    },
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = if (syncing) "处理中..." else "刷新凭据列表",
                    onClick = onRefreshProfiles,
                    enabled = !syncing,
                    modifier = Modifier.weight(1f),
                )
                if (snapshot.profiles.isNotEmpty()) {
                    TextButton(
                        text = "应用筛选并同步",
                        onClick = onForceSync,
                        enabled = !syncing,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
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
            if (snapshot.lastPushStatus.isNotBlank()) {
                BasicComponent(
                    title = "最近点赞回传",
                    summary = snapshot.lastPushStatus,
                )
            }
        }
    }
}
