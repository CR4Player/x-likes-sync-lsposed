package com.gdlm.xlikessync.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gdlm.xlikessync.UiSnapshot
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun LazyListScope.OverviewTab(
    snapshot: UiSnapshot,
    isDark: Boolean,
    isMonet: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onGoSyncTab: () -> Unit,
    onSyncNow: () -> Unit,
    onLaunchX: () -> Unit,
) {
    item {
        OverviewHeroRow(
            snapshot = snapshot,
            isDark = isDark,
            isMonet = isMonet,
            onGoSyncTab = onGoSyncTab,
        )
    }

    item {
        Card {
            SwitchPreference(
                title = "启用红心状态修正",
                summary = "拦截 X GraphQL 响应，将命中本地归档的推文修正为原生红心",
                startAction = {
                    Icon(
                        Icons.Rounded.Favorite,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp),
                        tint = MiuixTheme.colorScheme.onBackground,
                    )
                },
                checked = snapshot.enabled,
                onCheckedChange = onToggleEnabled,
            )
            BasicComponent(
                title = "Hook 目标与心跳",
                summary = buildString {
                    append(snapshot.hookTarget.ifBlank { "等待 X 加载 OkHttp / GraphQL 链路" })
                    if (snapshot.lastHeartbeatTs > 0L) {
                        val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                            .format(Date(snapshot.lastHeartbeatTs))
                        append(" · $timeStr")
                    }
                },
            )
            BasicComponent(
                title = "运行统计",
                summary = "扫描 ${snapshot.responsesScanned} · 补亮 ${snapshot.tweetsPatched} · 防误取消 ${snapshot.unfavBlocked} · 回传 ${snapshot.likesPushed}",
            )
            BasicComponent(
                title = "当前 X 账号校验 UID",
                summary = if (snapshot.lastAccountId.isNotBlank()) {
                    val matched = snapshot.profiles.firstOrNull { it.accountId == snapshot.lastAccountId }
                    if (matched != null) "UID ${snapshot.lastAccountId} · 匹配凭据「${matched.name}」"
                    else if (snapshot.profiles.isNotEmpty()) "UID ${snapshot.lastAccountId} · 未匹配服务器凭据（回传将被拒绝）"
                    else "UID ${snapshot.lastAccountId}"
                } else {
                    "等待 X 发起请求时自动识别"
                },
            )
            if (snapshot.lastPushStatus.isNotBlank()) {
                BasicComponent(
                    title = "最近点赞回传",
                    summary = snapshot.lastPushStatus,
                )
            }
            BasicComponent(
                title = "本地保护与待传",
                summary = "保护缓存 ${snapshot.patchedCacheSize} 条 · 待补传 ${snapshot.pendingPushCount} 条",
            )
            BasicComponent(
                title = "运行环境",
                summary = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MODEL}",
            )
            if (snapshot.lastError.isNotBlank()) {
                BasicComponent(
                    title = "最近错误",
                    summary = snapshot.lastError,
                )
            }
        }
    }

    item {
        Card {
            ArrowPreference(
                title = "立即同步 NAS 归档",
                summary = snapshot.lastSyncSummary,
                startAction = {
                    Icon(
                        Icons.Rounded.Sync,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp),
                        tint = MiuixTheme.colorScheme.onBackground,
                    )
                },
                onClick = onSyncNow,
            )
            ArrowPreference(
                title = "打开 X (Twitter)",
                summary = "浏览时间线或点赞页验证历史红心状态与回传计数",
                startAction = {
                    Icon(
                        Icons.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp),
                        tint = MiuixTheme.colorScheme.onBackground,
                    )
                },
                onClick = onLaunchX,
            )
        }
    }
}

@Composable
private fun OverviewHeroRow(
    snapshot: UiSnapshot,
    isDark: Boolean,
    isMonet: Boolean,
    onGoSyncTab: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val active = snapshot.hookActive && snapshot.enabled
    val title = when {
        !snapshot.enabled -> "修正已暂停"
        active -> "模块已激活"
        else -> "等待 X 启动"
    }
    val subtitle = when {
        !snapshot.enabled -> "总开关已关闭，不改写红心状态"
        snapshot.xVersion.isNotBlank() -> "X ${snapshot.xVersion}"
        snapshot.hookActive -> "已接入 OkHttp / GraphQL"
        else -> "请在 LSPosed 勾选 com.twitter.android 后打开 X"
    }
    val heroCardColor = when {
        !active -> colors.surfaceContainer
        isMonet -> colors.secondaryContainer
        isDark -> Color(0xFF1A3825)
        else -> Color(0xFFDFFAE4)
    }
    val iconTint = when {
        !active -> colors.onSurfaceVariantActions.copy(alpha = 0.22f)
        isMonet -> colors.primary.copy(alpha = 0.8f)
        else -> Color(0xFF36D167)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            colors = CardDefaults.defaultColors(color = heroCardColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .heightIn(min = 174.dp),
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .offset(36.dp, 42.dp),
                    contentAlignment = Alignment.BottomEnd,
                ) {
                    Icon(
                        imageVector = if (active) Icons.Rounded.CheckCircleOutline else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        modifier = Modifier.size(164.dp),
                        tint = iconTint,
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) {
                    Text(
                        text = title,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MetricCard(
                title = "本地归档 ID",
                value = snapshot.idsCount.toString(),
                modifier = Modifier.weight(1f),
                onClick = onGoSyncTab,
            )
            MetricCard(
                title = "补亮 / 防误删",
                value = "${snapshot.tweetsPatched} / ${snapshot.unfavBlocked}",
                modifier = Modifier.weight(1f),
                onClick = {},
            )
        }
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp),
        onClick = onClick,
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}
