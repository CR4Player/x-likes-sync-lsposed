package com.gdlm.xlikessync.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gdlm.xlikessync.HistoryStore
import com.gdlm.xlikessync.TweetMeta
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
internal fun LazyListScope.HistoryTab(
    entries: List<HistoryStore.Entry>,
    meta: Map<String, TweetMeta>,
    filterIdx: Int,
    onSelectFilter: (Int) -> Unit,
    headerTopInset: Dp = 0.dp,
    onOpenTweet: (String) -> Unit,
) {
    // Every row in this log is one of these three kinds, so an "all" tab would only mix
    // entries the user reads differently. The index lives in the caller: a sticky header cannot
    // hold saved state of its own, and the list would otherwise lose the tab as soon as it scrolls.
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

    // The count rides inside the capsule of its own tab, so the numbers sit exactly where
    // the filter is chosen instead of in a separate summary line that has to be read twice.
    // The strip sticks to the top: scrolling a hundred log lines away should not cost the only
    // control on the page, so it is painted with the page colour and the list runs beneath it.
    stickyHeader {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(MiuixTheme.colorScheme.surface)
                .padding(top = headerTopInset),
        ) {
            TabRow(
                tabs = listOf(
                    "补亮 ${patched.size}",
                    "防误删 ${blocked.size}",
                    "回传 ${pushed.size}",
                ),
                selectedTabIndex = filterIdx,
                onTabSelected = onSelectFilter,
                height = 44.dp,
            )
        }
    }

    item {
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
                filtered.forEachIndexed { index, entry ->
                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(1.dp)
                                .background(
                                    MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.15f),
                                ),
                        )
                    }
                    HistoryRow(
                        entry = entry,
                        meta = meta[entry.tweetId],
                        showAccountId = multiAccount,
                        onOpenTweet = onOpenTweet,
                    )
                }
            }
        }
    }
}

/**
 * One log line, three lines tall.
 *
 * The header carries the post itself - two lines of the body, `[图片]` / `[视频]` for posts without
 * text, or a note when nothing was captured. The tail of the row is a small stack on the right: how
 * often it happened, when the post went out, when the record was written. The account sits on the
 * row's last line so it lines up with the record time instead of floating next to the badge.
 *
 * Both timestamps use a monospaced face: a proportional one makes two rows of dates look ragged
 * even when every character is in place.
 */
@Composable
private fun HistoryRow(
    entry: HistoryStore.Entry,
    meta: TweetMeta?,
    showAccountId: Boolean,
    onOpenTweet: (String) -> Unit,
) {
    val isDark = LocalDarkTheme.current
    val preview = meta?.preview().orEmpty()
    val title = when {
        preview.isNotEmpty() -> preview
        entry.tweetId.isNotEmpty() -> "未采集到正文"
        else -> "同步事件"
    }
    val postTime = meta?.createdAt?.takeIf { it > 0L }?.let { formatStamp(it) }
    val recordTime = formatStamp(entry.ts)
    // The operation name the patch happened on ("UserProfileOriginalsTimelineQuery" etc.) stays in
    // the stored detail for troubleshooting but is never shown: it changes with whichever timeline
    // the heart was rewritten on and means nothing to the reader.
    val detail = when (entry.type) {
        // The capsule already states the outcome, so the successful case only has to name the
        // archive it landed in; failures keep their message because it says why.
        HistoryStore.TYPE_PUSH_OK -> entry.detail.trim()
            .removePrefix("已回传至「")
            .removeSuffix("」")
        HistoryStore.TYPE_PUSH_REJECTED,
        HistoryStore.TYPE_PUSH_FAILED -> entry.detail.trim()
        else -> ""
    }
    val account = buildList {
        if (!meta?.author.isNullOrEmpty()) {
            add("@${meta.author}")
        }
        if (showAccountId && entry.accountId.isNotEmpty()) {
            add("UID ${entry.accountId}")
        }
        if (detail.isNotEmpty()) {
            add(detail)
        }
    }.joinToString(" · ")
    // Each tab counts a different thing, so each tab words its capsule differently. Pushes happen
    // once per heart by construction, which is why that page keeps the outcome instead of a count.
    val capsule: Triple<String, Color, Color> = when (entry.type) {
        HistoryStore.TYPE_PUSH_OK -> Triple(
            "已回传",
            if (isDark) Color(0xFF1A3825) else Color(0xFFDFFAE4),
            if (isDark) Color(0xFF6BE28D) else Color(0xFF1B7F3B),
        )
        HistoryStore.TYPE_PUSH_REJECTED -> Triple(
            "已拒绝",
            if (isDark) Color(0xFF421E22) else Color(0xFFFDE7E9),
            if (isDark) Color(0xFFFF9AA2) else Color(0xFFC62828),
        )
        HistoryStore.TYPE_PUSH_FAILED -> Triple(
            "回传失败",
            if (isDark) Color(0xFF421E22) else Color(0xFFFDE7E9),
            if (isDark) Color(0xFFFF9AA2) else Color(0xFFC62828),
        )
        HistoryStore.TYPE_UNFAV_BLOCKED -> Triple(
            "阻止 ${entry.count} 次",
            if (isDark) Color(0xFF3B2F16) else Color(0xFFFFF3DC),
            if (isDark) Color(0xFFE8B75B) else Color(0xFF9A6413),
        )
        else -> Triple(
            "补全 ${entry.count} 次",
            if (isDark) Color(0xFF282C34) else Color(0xFFE9EEF5),
            MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = entry.tweetId.isNotEmpty()) {
                onOpenTweet(entry.tweetId)
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = title,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                // Two lines, always: a one-line row next to a two-line row would put the account
                // on a different height for every entry.
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.padding(start = 12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(capsule.second)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = capsule.first,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = capsule.third,
                    )
                }
                if (postTime != null) {
                    Text(
                        text = postTime,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(top = 5.dp),
                    )
                }
            }
        }
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            Text(
                text = account,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = recordTime,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                fontFamily = FontFamily.Monospace,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.7f),
                modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
}

private fun formatStamp(ts: Long): String {
    if (ts <= 0L) {
        return "--"
    }
    // The rows that matter here are the old ones - that is exactly why the module went back to
    // fill them in - so a date without a year is useless information.
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ts))
}
