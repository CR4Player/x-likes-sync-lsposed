package com.gdlm.xlikessync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun LazyListScope.HistoryTab(
    entries: List<HistoryStore.Entry>,
    onOpenTweet: (String) -> Unit,
) {
    item {
        // Every row in this log is one of these three kinds, so an "all" tab would only mix
        // entries the user reads differently. The filter index stays saveable across rotation.
        var filterIdx by rememberSaveable { mutableIntStateOf(0) }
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
        // The account id only disambiguates when more than one account shows up in the log;
        // with a single account every row would repeat the same number.
        val multiAccount = entries
            .mapNotNull { it.accountId.takeIf { id -> id.isNotEmpty() } }
            .distinct()
            .size > 1

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // The count rides inside the capsule of its own tab, so the numbers sit exactly where
            // the filter is chosen instead of in a separate summary line that has to be read twice.
            TabRow(
                tabs = listOf(
                    "补亮 ${patched.size}",
                    "防误删 ${blocked.size}",
                    "回传 ${pushed.size}",
                ),
                selectedTabIndex = filterIdx,
                onTabSelected = { filterIdx = it },
                height = 44.dp,
            )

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
                        HistoryRow(
                            entry = entry,
                            showTypeBadge = filterIdx == 2,
                            showAccountId = multiAccount,
                            onOpenTweet = onOpenTweet,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryStore.Entry,
    showTypeBadge: Boolean,
    showAccountId: Boolean,
    onOpenTweet: (String) -> Unit,
) {
    val isDark = LocalDarkTheme.current
    val badge = when (entry.type) {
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
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(entry.ts))
    } else {
        "--"
    }
    // The tab already says what kind of record this is, so only the pushed-to-NAS rows keep a
    // badge: those three outcomes share one tab and have to be told apart from each other.
    val title = buildString {
        append(if (entry.tweetId.isNotEmpty()) "#${entry.tweetId}" else "同步事件")
        if (entry.count > 1 && !showTypeBadge) {
            append(" · 共 ${entry.count} 条")
        }
    }
    // The operation name the patch happened on ("UserProfileOriginalsTimelineQuery" etc.) stays in
    // the stored detail for troubleshooting but is never shown: it changes with whichever timeline
    // the heart was rewritten on and means nothing to the reader.
    val detail = when (entry.type) {
        // The badge already states the outcome, so the successful case only has to name the
        // archive it landed in; failures keep their message because it says why.
        HistoryStore.TYPE_PUSH_OK -> entry.detail.trim()
            .removePrefix("已回传至「")
            .removeSuffix("」")
        HistoryStore.TYPE_PUSH_REJECTED,
        HistoryStore.TYPE_PUSH_FAILED -> entry.detail.trim()
        else -> ""
    }
    val summary = buildList {
        if (showAccountId && entry.accountId.isNotEmpty()) {
            add("UID ${entry.accountId}")
        }
        if (detail.isNotEmpty()) {
            add(detail)
        }
    }.joinToString(" · ").ifEmpty { null }

    BasicComponent(
        title = title,
        summary = summary,
        onClick = {
            if (entry.tweetId.isNotEmpty()) {
                onOpenTweet(entry.tweetId)
            }
        },
        endActions = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showTypeBadge) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badge.second)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = badge.first,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = badge.third,
                        )
                    }
                }
                Text(
                    text = timeStr,
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        },
    )
}
