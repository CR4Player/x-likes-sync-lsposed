package com.gdlm.xlikessync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gdlm.xlikessync.HistoryStore
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun LazyListScope.HistoryTab(
    entries: List<HistoryStore.Entry>,
    onOpenTweet: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    item {
        // Every row in this log is one of these three kinds, so an "all" tab would only mix
        // entries the user reads differently. The filter index stays saveable across rotation.
        var filterIdx by rememberSaveable { mutableIntStateOf(0) }
        var confirmClear by rememberSaveable { mutableStateOf(false) }
        val patched = entries.filter { it.type == HistoryStore.TYPE_PATCHED }
        val blocked = entries.filter { it.type == HistoryStore.TYPE_UNFAV_BLOCKED }
        val pushed = entries.filter {
            it.type == HistoryStore.TYPE_PUSH_OK ||
                it.type == HistoryStore.TYPE_PUSH_REJECTED ||
                it.type == HistoryStore.TYPE_PUSH_FAILED
        }
        val filtered = when (filterIdx) {
            1 -> blocked
            2 -> pushed
            else -> patched
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Counts live in the summary line below instead of the tab labels: a tab stays one
            // tappable word, and the row cannot grow into a squeeze at large font scales.
            TabRow(
                tabs = listOf("补亮", "防误删", "回传"),
                selectedTabIndex = filterIdx,
                onTabSelected = { filterIdx = it },
                height = 44.dp,
            )

            Card(insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (filterIdx == 2) {
                            "共 ${filtered.size} 条回传记录（最多保留 ${HistoryStore.MAX_RECORDS} 条）"
                        } else {
                            "共 ${filtered.size} 条记录 · ${filtered.sumOf { it.count }} 条推文（最多保留 ${HistoryStore.MAX_RECORDS} 条）"
                        },
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    if (entries.isNotEmpty()) {
                        TextButton(
                            text = "清空",
                            onClick = { confirmClear = true },
                        )
                    }
                }
            }

            Card {
                if (filtered.isEmpty()) {
                    BasicComponent(
                        title = "暂无记录",
                        summary = when (filterIdx) {
                            1 -> "在 X 客户端取消历史归档点赞时被模块拦下后在此显示"
                            2 -> "点赞回传到 NAS 后在此显示"
                            else -> "在 X 客户端浏览时间线补亮红心后在此显示"
                        },
                    )
                } else {
                    filtered.forEach { entry ->
                        HistoryRow(entry = entry, onOpenTweet = onOpenTweet)
                    }
                }
            }
        }

        OverlayDialog(
            show = confirmClear,
            title = "清空历史记录",
            summary = "仅清理本地展示日志，不影响 NAS 归档与防误删缓存",
            onDismissRequest = { confirmClear = false },
        ) {
            Row(
                modifier = Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    text = "取消",
                    onClick = { confirmClear = false },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "确认清空",
                    onClick = {
                        confirmClear = false
                        onClearHistory()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryStore.Entry,
    onOpenTweet: (String) -> Unit,
) {
    val isDark = LocalDarkTheme.current
    val (label, bg, fg) = when (entry.type) {
        HistoryStore.TYPE_PATCHED -> Triple(
            if (entry.count > 1) "补亮 ×${entry.count}" else "补亮",
            if (isDark) Color(0xFF3A223D) else Color(0xFFF5E6FA),
            if (isDark) Color(0xFFE9A8F2) else Color(0xFF8E24AA),
        )
        HistoryStore.TYPE_UNFAV_BLOCKED -> Triple(
            "防误删",
            if (isDark) Color(0xFF3E2D14) else Color(0xFFFFF3CD),
            if (isDark) Color(0xFFFFD56B) else Color(0xFF9A6700),
        )
        HistoryStore.TYPE_PUSH_OK -> Triple(
            if (entry.count > 1) "已回传 ×${entry.count}" else "已回传",
            if (isDark) Color(0xFF1A3825) else Color(0xFFDFFAE4),
            if (isDark) Color(0xFF6BE28D) else Color(0xFF1B7F3B),
        )
        HistoryStore.TYPE_PUSH_REJECTED -> Triple(
            "已拒绝",
            if (isDark) Color(0xFF421E22) else Color(0xFFFDE7E9),
            if (isDark) Color(0xFFFF9AA2) else Color(0xFFC62828),
        )
        else -> Triple(
            "待补传",
            if (isDark) Color(0xFF282C34) else Color(0xFFE9EEF5),
            MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }

    val timeStr = if (entry.ts > 0L) {
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(entry.ts))
    } else {
        "--"
    }
    val title = buildString {
        if (entry.tweetId.isNotEmpty()) {
            append("#${entry.tweetId}")
        } else {
            append("同步事件")
        }
        if (entry.accountId.isNotEmpty()) {
            append(" · UID ${entry.accountId}")
        }
    }
    val summary = if (entry.detail.isNotBlank()) "$timeStr · ${entry.detail}" else timeStr

    BasicComponent(
        title = title,
        summary = summary,
        onClick = {
            if (entry.tweetId.isNotEmpty()) {
                onOpenTweet(entry.tweetId)
            }
        },
        endActions = {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(bg)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = label,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = fg,
                )
            }
        },
    )
}
