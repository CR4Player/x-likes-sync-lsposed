package com.gdlm.xlikessync.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SettingsApplications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.gdlm.xlikessync.BuildConfig
import com.gdlm.xlikessync.UiSnapshot
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val SettingsTitleMargin = PaddingValues(horizontal = 16.dp, vertical = 4.dp)

// Mirrors Config.K_SYNC_INTERVAL_MIN: 0 means "only when I ask".
private val INTERVAL_MINUTES = intArrayOf(15, 30, 60, 120, 360, 0)

// Mirrors HistoryStore.maxRecords(). 0 is not a valid size: the log would lose every row.
private val HISTORY_LIMITS = intArrayOf(100, 200, 300, 500, 1000, 2000)

internal fun LazyListScope.SettingsTab(
    snapshot: UiSnapshot,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleGuardUnfavorite: (Boolean) -> Unit,
    onTogglePushLikes: (Boolean) -> Unit,
    onToggleShowToast: (Boolean) -> Unit,
    onSelectInterval: (Int) -> Unit,
    onSelectHistoryMax: (Int) -> Unit,
    onClearHistory: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenXAppDetails: () -> Unit,
) {
    item { SmallTitle(text = "模块功能", insideMargin = SettingsTitleMargin) }

    item {
        Card {
            SuperSwitch(
                title = "启用红心修正",
                summary = "模块总开关；关闭后暂停红心补亮、防误删与点赞回传",
                startAction = { SettingIcon(Icons.Rounded.Favorite) },
                checked = snapshot.enabled,
                onCheckedChange = onToggleEnabled,
            )
            SuperSwitch(
                title = "防误取消历史点赞",
                summary = "点击已归档红心时拦截取消操作，保护远端记录",
                startAction = { SettingIcon(Icons.Rounded.Security) },
                checked = snapshot.guardUnfavorite,
                enabled = snapshot.enabled,
                onCheckedChange = onToggleGuardUnfavorite,
            )
            SuperSwitch(
                title = "新点赞实时回传",
                summary = "在 X 点赞后自动 POST 到 NAS，仅限已绑定凭据的账号",
                startAction = { SettingIcon(Icons.Rounded.CloudUpload) },
                checked = snapshot.pushLikes,
                enabled = snapshot.enabled,
                onCheckedChange = onTogglePushLikes,
            )
            SuperSwitch(
                title = "拦截提示 Toast",
                summary = "阻止误取消操作时弹出简短提示",
                startAction = { SettingIcon(Icons.Rounded.NotificationsActive) },
                checked = snapshot.showToast,
                enabled = snapshot.enabled,
                onCheckedChange = onToggleShowToast,
            )
            // Applies the moment it is picked, unlike the NAS address and token above, because
            // there is nothing to validate: the choice only schedules the next check.
            val intervalIndex = INTERVAL_MINUTES.indexOf(snapshot.syncIntervalMin).let {
                if (it >= 0) it else 1
            }
            OverlaySpinnerPreference(
                title = "自动同步间隔",
                summary = "X 启动读取配置时按此间隔检查 NAS 更新",
                startAction = { SettingIcon(Icons.Rounded.Schedule) },
                items = listOf(
                    DropdownItem("15 分钟"),
                    DropdownItem("30 分钟 (推荐)"),
                    DropdownItem("1 小时"),
                    DropdownItem("2 小时"),
                    DropdownItem("6 小时"),
                    DropdownItem("仅手动同步"),
                ),
                selectedIndex = intervalIndex,
                onSelectedIndexChange = { idx ->
                    onSelectInterval(INTERVAL_MINUTES[idx.coerceIn(0, INTERVAL_MINUTES.lastIndex)])
                },
                enabled = snapshot.enabled,
            )
        }
    }

    item { SmallTitle(text = "历史记录", insideMargin = SettingsTitleMargin) }

    item {
        var confirmClear by rememberSaveable { mutableStateOf(false) }
        val limitIndex = HISTORY_LIMITS.indexOf(snapshot.historyMaxRecords).let {
            if (it >= 0) it else 2
        }
        Card {
            // The size is a display cap, not an archive switch: shrinking it trims the local log
            // on the next read and never touches what is already archived on the NAS.
            OverlaySpinnerPreference(
                title = "保留记录条数",
                summary = "仅影响本机展示日志，超出部分自动丢弃最早记录",
                startAction = { SettingIcon(Icons.Rounded.History) },
                items = HISTORY_LIMITS.map { DropdownItem("$it 条") },
                selectedIndex = limitIndex,
                onSelectedIndexChange = { idx ->
                    onSelectHistoryMax(HISTORY_LIMITS[idx.coerceIn(0, HISTORY_LIMITS.lastIndex)])
                },
            )
            ArrowPreference(
                title = "清空历史记录",
                summary = if (snapshot.history.isEmpty()) {
                    "当前没有记录"
                } else {
                    "共 ${snapshot.history.size} 条，仅清理本地展示日志"
                },
                startAction = { SettingIcon(Icons.Rounded.DeleteSweep) },
                onClick = { confirmClear = true },
                enabled = snapshot.history.isNotEmpty(),
            )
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

    item { SmallTitle(text = "外观与交互", insideMargin = SettingsTitleMargin) }

    item {
        Card {
            ArrowPreference(
                title = "外观与主题",
                summary = formatAppearanceSummary(
                    colorMode = snapshot.colorMode,
                    blurEnabled = snapshot.blurEnabled,
                    floatingBar = snapshot.floatingBar,
                    liquidGlass = snapshot.liquidGlass,
                    uiScale = snapshot.uiScale,
                ),
                startAction = { SettingIcon(Icons.Rounded.Palette) },
                onClick = onOpenAppearance,
            )
        }
    }

    item { SmallTitle(text = "系统与关于", insideMargin = SettingsTitleMargin) }

    item {
        Card {
            ArrowPreference(
                title = "打开 X 应用信息",
                summary = "强行停止并重启 X，以加载新版模块 Hook",
                startAction = { SettingIcon(Icons.Rounded.SettingsApplications) },
                onClick = onOpenXAppDetails,
            )
            BasicComponent(
                title = "运行环境",
                summary = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MODEL}",
                startAction = { SettingIcon(Icons.Rounded.PhoneAndroid) },
            )
            BasicComponent(
                title = "模块信息",
                summary = "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) · 兼容 Re:X 与 XBlocker",
                startAction = { SettingIcon(Icons.Rounded.Info) },
            )
        }
    }
}

@Composable
private fun SettingIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp),
        tint = MiuixTheme.colorScheme.onBackground,
    )
}
