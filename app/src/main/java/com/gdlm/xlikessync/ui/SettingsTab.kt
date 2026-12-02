package com.gdlm.xlikessync.ui

import android.os.Build
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhoneAndroid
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
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val SettingsTitleMargin = PaddingValues(horizontal = 16.dp, vertical = 4.dp)

internal fun LazyListScope.SettingsTab(
    snapshot: UiSnapshot,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleGuardUnfavorite: (Boolean) -> Unit,
    onTogglePushLikes: (Boolean) -> Unit,
    onToggleShowToast: (Boolean) -> Unit,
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
