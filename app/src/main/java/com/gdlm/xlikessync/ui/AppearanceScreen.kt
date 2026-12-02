package com.gdlm.xlikessync.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.CallToAction
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.shader.isRenderEffectSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

internal val LocalDarkTheme = staticCompositionLocalOf { false }

@Composable
internal fun SuperSwitch(
    title: String,
    summary: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    startAction: (@Composable () -> Unit)? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    BasicComponent(
        title = title,
        summary = summary,
        enabled = enabled,
        startAction = startAction,
        onClick = { if (enabled) onCheckedChange(!checked) },
        role = Role.Switch,
        endActions = {
            Switch(
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange,
            )
        },
    )
}

@Composable
internal fun rememberBlurBackdrop(enableBlur: Boolean): LayerBackdrop? {
    if (!enableBlur || Build.VERSION.SDK_INT < 33 || !isRenderEffectSupported()) return null
    val surfaceColor = MiuixTheme.colorScheme.surface
    return rememberLayerBackdrop {
        drawRect(surfaceColor)
        drawContent()
    }
}

@Composable
internal fun BlurredBar(
    backdrop: LayerBackdrop?,
    blurActive: Boolean = true,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = if (blurActive && backdrop != null) {
            Modifier.textureBlur(
                backdrop = backdrop,
                shape = RectangleShape,
                blurRadius = 25f,
                colors = BlurColors(
                    blendColors = listOf(
                        BlendColorEntry(color = MiuixTheme.colorScheme.surface.copy(alpha = 0.87f)),
                    ),
                ),
            )
        } else {
            Modifier
        },
    ) {
        content()
    }
}

internal fun formatAppearanceSummary(
    colorMode: Int,
    blurEnabled: Boolean,
    floatingBar: Boolean,
    liquidGlass: Boolean,
    uiScale: Float,
): String {
    val modeLabel = when (colorMode % 3) {
        1 -> "浅色"
        2 -> "深色"
        else -> "跟随系统"
    }
    val monetLabel = if (colorMode >= 3) "莫奈" else null
    val barLabel = if (floatingBar) "悬浮底栏" else "经典底栏"
    val blurSupported = Build.VERSION.SDK_INT >= 33
    val effectLabel = when {
        floatingBar && blurEnabled && liquidGlass && blurSupported -> "液态玻璃"
        blurEnabled && blurSupported -> "高斯模糊"
        else -> null
    }
    val scaleLabel = "${(uiScale * 100f).roundToInt()}%"
    return listOfNotNull(modeLabel, monetLabel, barLabel, effectLabel, scaleLabel).joinToString(" · ")
}

internal fun LazyListScope.AppearanceScreen(
    colorMode: Int,
    isDark: Boolean,
    blurEnabled: Boolean,
    floatingBar: Boolean,
    liquidGlass: Boolean,
    uiScale: Float,
    onSelectColorMode: (Int) -> Unit,
    onToggleBlur: (Boolean) -> Unit,
    onToggleFloatingBar: (Boolean) -> Unit,
    onToggleLiquidGlass: (Boolean) -> Unit,
    onChangeUiScale: (Float) -> Unit,
) {
    item {
        val monet = colorMode >= 3
        val blurSupported = Build.VERSION.SDK_INT >= 33

        Spacer(Modifier.height(16.dp))
        ThemePreviewCardMiuix(
            isDark = isDark,
            miuixMonet = monet,
            enableFloatingBottomBar = floatingBar,
            enableBlur = blurEnabled && blurSupported,
            enableLiquidGlass = floatingBar && liquidGlass && blurEnabled && blurSupported,
        )
        Spacer(Modifier.height(28.dp))

        TabRow(
            tabs = listOf("跟随系统", "浅色", "深色"),
            selectedTabIndex = colorMode % 3,
            onTabSelected = { idx -> onSelectColorMode(idx + if (monet) 3 else 0) },
            height = 48.dp,
        )

        Card(
            modifier = Modifier
                .padding(top = 12.dp)
                .fillMaxWidth(),
        ) {
            SuperSwitch(
                title = "动态莫奈取色",
                summary = if (Build.VERSION.SDK_INT >= 31) {
                    "从系统壁纸提取动态强调色与容器色"
                } else {
                    "需要 Android 12 及以上系统"
                },
                checked = monet,
                enabled = Build.VERSION.SDK_INT >= 31,
                startAction = { AppearanceIcon(Icons.Rounded.Wallpaper) },
                onCheckedChange = { on -> onSelectColorMode((colorMode % 3) + if (on) 3 else 0) },
            )
        }

        Card(
            modifier = Modifier
                .padding(top = 12.dp)
                .fillMaxWidth(),
        ) {
            SuperSwitch(
                title = "顶栏与底栏高斯模糊",
                summary = if (blurSupported) {
                    "为顶部标题栏与底部导航栏启用实时毛玻璃"
                } else {
                    "需要 Android 13 及以上系统"
                },
                checked = blurEnabled && blurSupported,
                enabled = blurSupported,
                startAction = { AppearanceIcon(Icons.Rounded.BlurOn) },
                onCheckedChange = onToggleBlur,
            )
            SuperSwitch(
                title = "悬浮底栏",
                summary = "开启后使用胶囊形悬浮导航栏，关闭则切换为通栏底栏",
                checked = floatingBar,
                startAction = { AppearanceIcon(Icons.Rounded.CallToAction) },
                onCheckedChange = onToggleFloatingBar,
            )
            SuperSwitch(
                title = "液态玻璃",
                summary = if (blurSupported) {
                    "为悬浮底栏启用实时折射透镜与动态高光"
                } else {
                    "需要 Android 13 及以上系统"
                },
                checked = liquidGlass && blurSupported,
                enabled = floatingBar && blurEnabled && blurSupported,
                startAction = { AppearanceIcon(Icons.Rounded.WaterDrop) },
                onCheckedChange = onToggleLiquidGlass,
            )
        }

        Card(
            modifier = Modifier
                .padding(top = 12.dp)
                .fillMaxWidth(),
        ) {
            var sliderValue by remember(uiScale) { mutableFloatStateOf(uiScale.coerceIn(0.8f, 1.1f)) }
            var showScaleDialog by rememberSaveable { mutableStateOf(false) }
            BasicComponent(
                title = "界面缩放",
                summary = "调整全局字体与组件显示比例 (80%–110%)",
                startAction = { AppearanceIcon(Icons.Rounded.AspectRatio) },
                endActions = {
                    Text(
                        text = "${(sliderValue * 100f).roundToInt()}%",
                        color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                    )
                },
                onClick = { showScaleDialog = true },
                bottomAction = {
                    Slider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        onValueChangeFinished = {
                            onChangeUiScale((sliderValue * 100f).roundToInt().coerceIn(80, 110) / 100f)
                        },
                        valueRange = 0.8f..1.1f,
                        showKeyPoints = true,
                        keyPoints = listOf(0.8f, 0.9f, 1f, 1.1f),
                        magnetThreshold = 0.01f,
                        hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                    )
                },
            )

            OverlayDialog(
                show = showScaleDialog,
                title = "自定义界面缩放",
                summary = "输入 80–110 之间的百分比数值",
                onDismissRequest = { showScaleDialog = false },
            ) {
                var input by remember(showScaleDialog) {
                    mutableStateOf((uiScale * 100f).roundToInt().coerceIn(80, 110).toString())
                }
                TextField(
                    value = input,
                    onValueChange = { text ->
                        if (text.length <= 3 && text.all(Char::isDigit)) input = text
                    },
                    singleLine = true,
                )
                Row(
                    modifier = Modifier.padding(top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TextButton(
                        text = "取消",
                        onClick = { showScaleDialog = false },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "确定",
                        enabled = input.toIntOrNull() in 80..110,
                        onClick = {
                            input.toIntOrNull()?.let { pct ->
                                onChangeUiScale(pct.coerceIn(80, 110) / 100f)
                            }
                            showScaleDialog = false
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewCardMiuix(
    isDark: Boolean,
    miuixMonet: Boolean,
    enableFloatingBottomBar: Boolean,
    enableBlur: Boolean,
    enableLiquidGlass: Boolean,
) {
    val colorScheme = MiuixTheme.colorScheme
    val config = LocalConfiguration.current
    val screenRatio = (config.screenWidthDp.toFloat() / config.screenHeightDp.coerceAtLeast(1).toFloat())
        .coerceIn(0.42f, 0.56f)

    val bgColor = colorScheme.surface
    val textColor = colorScheme.onSurface
    val accentCardColor = when {
        miuixMonet -> colorScheme.secondaryContainer
        isDark -> Color(0xFF1A3825)
        else -> Color(0xFFDFFAE4)
    }
    val cardColor = if (miuixMonet) colorScheme.surfaceContainerHighest else colorScheme.surfaceContainer
    val navBarColor = if (miuixMonet) colorScheme.surfaceContainer else colorScheme.surface
    val navSelectedColor = colorScheme.primary
    val navUnselectedColor = colorScheme.onSurfaceContainer.copy(alpha = 0.5f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.42f)
                .aspectRatio(screenRatio)
                .clip(RoundedCornerShape(20.dp))
                .background(bgColor)
                .border(1.dp, colorScheme.outline, RoundedCornerShape(20.dp)),
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "X 永久红心",
                        fontSize = 11.sp,
                        color = textColor,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(6.dp))
                            .background(accentCardColor),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(cardColor),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(cardColor),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.75f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(cardColor),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.25f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(cardColor),
                    )
                }
            }

            if (enableFloatingBottomBar) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .height(26.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(
                                when {
                                    enableLiquidGlass -> navBarColor.copy(alpha = 0.5f)
                                    enableBlur -> navBarColor.copy(alpha = 0.72f)
                                    else -> navBarColor
                                }
                            )
                            .border(0.5.dp, textColor.copy(alpha = 0.12f), RoundedCornerShape(13.dp))
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(3) { idx ->
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (idx == 0) navSelectedColor else navUnselectedColor),
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(textColor.copy(alpha = 0.12f)),
                    )
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .fillMaxWidth()
                            .background(if (enableBlur) navBarColor.copy(alpha = 0.85f) else navBarColor)
                            .padding(top = 2.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(3) { idx ->
                            Box(
                                modifier = Modifier
                                    .size(13.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (idx == 0) navSelectedColor else navUnselectedColor),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp),
        tint = MiuixTheme.colorScheme.onSurface,
    )
}
