package com.gdlm.xlikessync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.style.TextOverflow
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

internal fun LazyListScope.HistoryTab(
    entries: List<HistoryStore.Entry>,
    meta: Map<String, TweetMeta>,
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
                            meta = meta[entry.tweetId],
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

/**
 * One log line.
 *
 * The tweet id alone said nothing about which tweet a record was about, so the row leads with the
 * body the hook captured when it rewrote that heart: one line of text, cut with an ellipsis, and
 * `[图片]` / `[视频]` for posts that have no text at all. The original posting time is kept apart
 * from the time the record itself was written, because "when did I like this" and "when did the
 * module touch it" are different questions and only the first one is about the tweet.
 */
@Composable
private fun HistoryRow(
    entry: HistoryStore.Entry,
    meta: TweetMeta?,
    showTypeBadge: Boolean,
    showAccountId: Boolean,
    onOpenTweet: (String) -> Unit,
) {
    val isDark = LocalDarkTheme.current
    val badge = when (entry.type) {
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
        else -> Triple(
            "待补传",
            if (isDark) Color(0xFF282C34) else Color(0xFFE9EEF5),
            MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }

    val preview = meta?.preview().orEmpty()
    // Rows written before the body was captured (or whose response never reached the hook) have
    // nothing to show. The id used to be printed here; it says nothing about the post, so a plain
    // note is all this row can honestly offer.
    val title = when {
        preview.isNotEmpty() -> preview
        entry.tweetId.isNotEmpty() -> "未采集到正文"
        else -> "同步事件"
    }
    val tweetTime = meta?.createdAt?.takeIf { it > 0L }?.let { formatStamp(it) }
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
    val subline = buildList {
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = entry.tweetId.isNotEmpty()) {
                onOpenTweet(entry.tweetId)
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subline.isNotEmpty() || entry.count > 1) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 3.dp),
                ) {
                    if (subline.isNotEmpty()) {
                        Text(
                            text = subline,
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    // A repeated heart is still one post, so the count rides in a capsule next to
                    // the row instead of taking a second log line of its own.
                    if (entry.count > 1) {
                        Box(
                            modifier = Modifier
                                .padding(start = if (subline.isEmpty()) 0.dp else 6.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (isDark) Color(0xFF282C34) else Color(0xFFE9EEF5))
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "共 ${entry.count} 次",
                                fontSize = 11.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
        }
        Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier.padding(start = 10.dp),
        ) {
            // The tab already says what kind of record this is, so only the pushed-to-NAS rows keep
            // a badge: those three outcomes share one tab and have to be told apart from each other.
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
            // The row is one post, so the post's own time leads; the moment the module acted on it
            // follows underneath, quieter, and only when the body was captured - otherwise there is
            // nothing to tell the two apart and the row just carries the record time.
            Text(
                text = tweetTime ?: formatStamp(entry.ts),
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = if (showTypeBadge) 4.dp else 0.dp),
            )
            if (tweetTime != null) {
                Text(
                    text = formatStamp(entry.ts),
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.65f),
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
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
