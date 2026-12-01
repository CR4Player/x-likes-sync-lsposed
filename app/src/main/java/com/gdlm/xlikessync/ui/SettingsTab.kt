package com.gdlm.xlikessync.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SettingsApplications
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.gdlm.xlikessync.BuildConfig
import com.gdlm.xlikessync.UiSnapshot
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun LazyListScope.SettingsTab(
    snapshot: UiSnapshot,
    onSelectColorMode: (Int) -> Unit,
    onToggleGuardUnfavorite: (Boolean) -> Unit,
    onTogglePushLikes: (Boolean) -> Unit,
    onToggleShowToast: (Boolean) -> Unit,
    onOpenXAppDetails: () -> Unit,
) {
    item {
        Card {
            OverlaySpinnerPreference(
                title = "界面主题",
                summary = "支持浅色、AMOLED 纯黑与动态莫奈取色",
                startAction = { SettingIcon(Icons.Rounded.Palette) },
                items = listOf(
                    DropdownItem("跟随系统"),
                    DropdownItem("浅色模式"),
                    DropdownItem("深色模式"),
                    DropdownItem("动态取色 · 跟随系统"),
                    DropdownItem("动态取色 · 浅色"),
                    DropdownItem("动态取色 · 深色"),
                ),
                selectedIndex = snapshot.colorMode.coerceIn(0, 5),
                onSelectedIndexChange = onSelectColorMode,
            )
        }
    }

    item {
        Card {
            SwitchPreference(
                title = "保护历史归档点赞，拦截误取消",
                summary = "点击被本模块补亮的红心触发 UnfavoriteMutation 时拦截请求，防止误删远端记录",
                startAction = { SettingIcon(Icons.Rounded.Security) },
                checked = snapshot.guardUnfavorite,
                onCheckedChange = onToggleGuardUnfavorite,
            )
            SwitchPreference(
                title = "新点赞自动回传 NAS",
                summary = "在 X App 内正常点赞后写入本地缓存，并自动 POST 到 NAS；离线时排队补传",
                startAction = { SettingIcon(Icons.Rounded.CloudUpload) },
                checked = snapshot.pushLikes,
                onCheckedChange = onTogglePushLikes,
            )
            SwitchPreference(
                title = "提示拦截与回传通知",
                summary = "拦截误取消或同步异常时弹出简短 Toast 提示",
                startAction = { SettingIcon(Icons.Rounded.NotificationsActive) },
                checked = snapshot.showToast,
                onCheckedChange = onToggleShowToast,
            )
        }
    }

    item {
        Card {
            BasicComponent(
                title = "模块版本",
                summary = "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) · Miuix 0.9.3",
                startAction = { SettingIcon(Icons.Rounded.Info) },
            )
            BasicComponent(
                title = "多模块共存说明",
                summary = "Re:X 仅作用于客户端 View/布局；XBlocker 在 OkHttp/GraphQL 过滤词条；本模块仅修改 favorited 字段并防误取消，互不冲突。",
                startAction = { SettingIcon(Icons.Rounded.Layers) },
            )
            ArrowPreference(
                title = "打开 X 应用信息",
                summary = "前往系统设置强制停止并重启 X，以应用新的作用域或模块更新",
                startAction = { SettingIcon(Icons.Rounded.SettingsApplications) },
                onClick = onOpenXAppDetails,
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
