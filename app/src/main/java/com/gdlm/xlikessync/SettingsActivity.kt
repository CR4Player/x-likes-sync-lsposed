package com.gdlm.xlikessync

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.gdlm.xlikessync.ui.AppearanceScreen
import com.gdlm.xlikessync.ui.BlurredBar
import com.gdlm.xlikessync.ui.HistoryTab
import com.gdlm.xlikessync.ui.LocalDarkTheme
import com.gdlm.xlikessync.ui.NoRubberBandOverscroll
import com.gdlm.xlikessync.ui.OverviewTab
import com.gdlm.xlikessync.ui.SettingsTab
import com.gdlm.xlikessync.ui.SyncTab
import com.gdlm.xlikessync.ui.pageStretch
import com.gdlm.xlikessync.ui.component.FloatingBottomBar
import com.gdlm.xlikessync.ui.component.FloatingBottomBarItem
import com.gdlm.xlikessync.ui.rememberBlurBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class UiSnapshot(
    val serverUrl: String = "",
    val syncToken: String = "",
    val syncIntervalMin: Int = 30,
    val enabled: Boolean = true,
    val guardUnfavorite: Boolean = true,
    val pushLikes: Boolean = true,
    val showToast: Boolean = true,
    val colorMode: Int = 0,
    val blurEnabled: Boolean = true,
    val floatingBar: Boolean = true,
    val liquidGlass: Boolean = true,
    val uiScale: Float = 1f,
    val hookActive: Boolean = false,
    val xVersion: String = "",
    val hookTarget: String = "",
    val responsesScanned: Long = 0L,
    val tweetsPatched: Long = 0L,
    val unfavBlocked: Long = 0L,
    val likesPushed: Long = 0L,
    val patchedCacheSize: Int = 0,
    val lastError: String = "",
    val lastHeartbeatTs: Long = 0L,
    val idsCount: Int = 0,
    val idsVersion: Long = 0L,
    val pendingPushCount: Int = 0,
    val lastSyncTs: Long = 0L,
    val lastSyncStatus: String = "",
    val profiles: List<NasSyncClient.ProfileInfo> = emptyList(),
    val profileFilterCustom: Boolean = false,
    val selectedProfileIds: Set<Int> = emptySet(),
    val lastAccountId: String = "",
    val lastPushStatus: String = "",
    val historyMaxRecords: Int = HistoryStore.DEFAULT_MAX_RECORDS,
    val history: List<HistoryStore.Entry> = emptyList(),
    /** Bodies of the tweets the rows above reference, keyed by tweet id. */
    val tweetMeta: Map<String, TweetMeta> = emptyMap(),
) {
    val lastSyncSummary: String
        get() {
            val timeStr = if (lastSyncTs > 0L) {
                SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(lastSyncTs))
            } else {
                "尚未同步"
            }
            val statusStr = lastSyncStatus.ifBlank { "无记录" }
            return "$timeStr · $statusStr"
        }
}

class SettingsActivity : ComponentActivity() {

    override fun onResume() {
        super.onResume()
        BridgeVisibility.grant(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialColorMode = runCatching {
            Config.prefs(this).getInt(Config.K_COLOR_MODE, 0)
        }.getOrDefault(0)
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars =
            !isDarkMode(initialColorMode, systemDark)
        setContent {
            XLikesSyncApp(initialColorMode)
        }
    }
}

private fun isDarkMode(colorMode: Int, systemDark: Boolean): Boolean = when (colorMode) {
    1, 4 -> false
    2, 5 -> true
    else -> systemDark
}

@Composable
private fun XLikesSyncApp(initialColorMode: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var snapshot by remember { mutableStateOf(loadSnapshot(context).copy(colorMode = initialColorMode)) }
    var serverInput by rememberSaveable { mutableStateOf(snapshot.serverUrl) }
    var tokenInput by rememberSaveable { mutableStateOf(snapshot.syncToken) }
    var syncing by remember { mutableStateOf(false) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }

    fun reloadSnapshot() {
        snapshot = loadSnapshot(context)
    }

    LaunchedEffect(Unit) {
        reloadSnapshot()
    }

    // The panel cannot change while it is on screen: the counters only move inside the X
    // process, and a sync started from here keeps writing history after the activity is gone.
    // Read the snapshot once on first composition and again whenever we return to the
    // foreground -- a polling timer would just repeat that read for nothing.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                reloadSnapshot()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val colorMode = snapshot.colorMode
    val darkTheme = isDarkMode(colorMode, isSystemInDarkTheme())
    val controller = ThemeController(
        colorSchemeMode = when (colorMode) {
            1 -> ColorSchemeMode.Light
            2 -> ColorSchemeMode.Dark
            3 -> ColorSchemeMode.MonetSystem
            4 -> ColorSchemeMode.MonetLight
            5 -> ColorSchemeMode.MonetDark
            else -> ColorSchemeMode.System
        },
        darkColors = darkColorScheme(background = Color.Black),
        lightColors = lightColorScheme(),
        isDark = darkTheme,
    )

    LaunchedEffect(darkTheme) {
        val window = (context as? ComponentActivity)?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }

    fun persistPref(block: android.content.SharedPreferences.Editor.() -> Unit) {
        Config.prefs(context).edit().apply(block).apply()
        BridgeVisibility.grant(context)
        reloadSnapshot()
    }

    fun saveServerAndToken(showToast: Boolean) {
        val normalized = Config.normalizeServerUrl(serverInput)
        val trimmedToken = tokenInput.trim()
        serverInput = normalized
        tokenInput = trimmedToken
        persistPref {
            putString(Config.K_SERVER_URL, normalized)
            putString(Config.K_SYNC_TOKEN, trimmedToken)
        }
        if (showToast) {
            Toast.makeText(context, "配置已保存", Toast.LENGTH_SHORT).show()
        }
    }

    fun testConnection() {
        if (syncing) return
        saveServerAndToken(showToast = false)
        syncing = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                NasSyncClient.testConnection(context.applicationContext)
            }
            syncing = false
            reloadSnapshot()
            Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
        }
    }

    fun runSync(force: Boolean) {
        if (syncing) return
        saveServerAndToken(showToast = false)
        syncing = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                NasSyncClient.syncNow(context.applicationContext, force)
            }
            syncing = false
            reloadSnapshot()
            val msg = if (result.ok) {
                if (result.notModified) "数据已是最新（${result.count} 条）" else "同步完成：${result.count} 条"
            } else {
                result.message
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    fun refreshProfiles() {
        if (syncing) return
        saveServerAndToken(showToast = false)
        syncing = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                NasSyncClient.fetchProfiles(context.applicationContext)
            }
            syncing = false
            reloadSnapshot()
            Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
        }
    }

    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity, snapshot.uiScale) {
        val factor = snapshot.uiScale.coerceIn(0.8f, 1.1f)
        Density(baseDensity.density * factor, baseDensity.fontScale)
    }

    CompositionLocalProvider(
        LocalDarkTheme provides darkTheme,
        LocalDensity provides scaledDensity,
    ) {
        MiuixTheme(controller = controller) {
            // MiuixTheme installs a rubber band that lets any list travel a third of the
            // screen. Nothing on this page scrolls past its own end, so every scrollable here
            // gets the tight stretch instead: the page still reacts to a hard pull, it just no
            // longer slides away. Must sit inside MiuixTheme, which provides the default factory.
            NoRubberBandOverscroll {
                val pageTitles = listOf("XHeart", "同步与归档", "历史详情", "模块设置")
                val tabLabels = listOf("概览", "同步", "历史", "设置")
                val tabIcons = listOf(
                    Icons.Rounded.Favorite,
                    Icons.Rounded.Sync,
                    Icons.Rounded.History,
                    Icons.Rounded.Settings,
                )
                val pagerState = rememberPagerState(initialPage = 0, pageCount = { tabLabels.size })
                val listStates = List(tabLabels.size) { rememberLazyListState() }
                val scrollBehaviors = List(tabLabels.size) { MiuixScrollBehavior() }
                val appearanceListState = rememberLazyListState()
                val appearanceScrollBehavior = MiuixScrollBehavior()
                val pageSwitchAnimationSpec = remember {
                    spring<Float>(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = 260f,
                    )
                }
                val subPageEasing = remember { CubicBezierEasing(0.18f, 0.92f, 0.22f, 1.0f) }
                var selectedTab by rememberSaveable { mutableIntStateOf(0) }
                var scrollJob by remember { mutableStateOf<Job?>(null) }

                LaunchedEffect(pagerState) {
                    snapshotFlow {
                        Triple(pagerState.currentPage, pagerState.settledPage, pagerState.isScrollInProgress)
                    }.collect { (current, settled, scrolling) ->
                        if (scrollJob == null) {
                            selectedTab = if (scrolling) current else settled
                        }
                    }
                }

                BackHandler(enabled = showAppearance) {
                    showAppearance = false
                }

                fun navigateToPage(target: Int) {
                    if (target !in tabLabels.indices) return
                    selectedTab = target
                    scrollJob?.cancel()
                    var launched: Job? = null
                    launched = scope.launch {
                        try {
                            pagerState.animateScrollToPage(
                                page = target,
                                animationSpec = pageSwitchAnimationSpec,
                            )
                        } finally {
                            if (scrollJob === launched) {
                                scrollJob = null
                            }
                        }
                    }
                    scrollJob = launched
                }

                AnimatedContent(
                    targetState = showAppearance,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MiuixTheme.colorScheme.surface),
                    transitionSpec = {
                        if (targetState) {
                            (slideInHorizontally(animationSpec = tween(380, easing = subPageEasing)) { it / 3 } +
                                fadeIn(animationSpec = tween(320, easing = subPageEasing))) togetherWith
                                (slideOutHorizontally(animationSpec = tween(380, easing = subPageEasing)) { -it / 5 } +
                                    fadeOut(animationSpec = tween(260, easing = subPageEasing)))
                        } else {
                            (slideInHorizontally(animationSpec = tween(380, easing = subPageEasing)) { -it / 5 } +
                                fadeIn(animationSpec = tween(320, easing = subPageEasing))) togetherWith
                                (slideOutHorizontally(animationSpec = tween(380, easing = subPageEasing)) { it / 3 } +
                                    fadeOut(animationSpec = tween(260, easing = subPageEasing)))
                        }
                    },
                    label = "rootNavigation",
                ) { onAppearancePage ->
                    if (onAppearancePage) {
                        val backdrop = rememberBlurBackdrop(snapshot.blurEnabled)
                        val surfaceColor = MiuixTheme.colorScheme.surface
                        Scaffold(
                            topBar = {
                                BlurredBar(backdrop) {
                                    // Same reason as the main bar: a large title spends a row on
                                    // nothing but the back arrow.
                                    SmallTopAppBar(
                                        title = "外观与主题",
                                        color = if (backdrop != null) Color.Transparent else surfaceColor,
                                        scrollBehavior = appearanceScrollBehavior,
                                        navigationIcon = {
                                            IconButton(onClick = { showAppearance = false }) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                                    contentDescription = "返回设置",
                                                    tint = MiuixTheme.colorScheme.onSurface,
                                                )
                                            }
                                        },
                                    )
                                }
                            },
                        ) { innerPadding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pageStretch()
                                    .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
                            ) {
                                LazyColumn(
                                    state = appearanceListState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(surfaceColor)
                                        .imePadding()
                                        .nestedScroll(appearanceScrollBehavior.nestedScrollConnection)
                                        .padding(horizontal = 12.dp),
                                    contentPadding = PaddingValues(
                                        top = innerPadding.calculateTopPadding() + 8.dp,
                                        bottom = innerPadding.calculateBottomPadding() + 28.dp,
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    AppearanceScreen(
                                        colorMode = snapshot.colorMode,
                                        isDark = darkTheme,
                                        blurEnabled = snapshot.blurEnabled,
                                        floatingBar = snapshot.floatingBar,
                                        liquidGlass = snapshot.liquidGlass,
                                        uiScale = snapshot.uiScale,
                                        onSelectColorMode = { mode ->
                                            persistPref { putInt(Config.K_COLOR_MODE, mode) }
                                        },
                                        onToggleBlur = { enabled ->
                                            persistPref { putBoolean(Config.K_BLUR_ENABLED, enabled) }
                                        },
                                        onToggleFloatingBar = { enabled ->
                                            persistPref { putBoolean(Config.K_FLOATING_BAR, enabled) }
                                        },
                                        onToggleLiquidGlass = { enabled ->
                                            persistPref { putBoolean(Config.K_LIQUID_GLASS, enabled) }
                                        },
                                        onChangeUiScale = { scale ->
                                            persistPref { putFloat(Config.K_UI_SCALE, scale) }
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        val surfaceColor = MiuixTheme.colorScheme.surface
                        val backdrop = rememberBlurBackdrop(snapshot.blurEnabled)
                        val glassBackdrop = rememberLayerBackdrop {
                            drawRect(surfaceColor)
                            drawContent()
                        }
                        val blurSupported = Build.VERSION.SDK_INT >= 33
                        val glassBlurEnabled = snapshot.blurEnabled && blurSupported
                        val glassEnabled = snapshot.liquidGlass && glassBlurEnabled
                        val currentPage = selectedTab
                        val currentScroll = scrollBehaviors[currentPage]

                        Scaffold(
                            topBar = {
                                BlurredBar(backdrop) {
                                    // A large title bar reserves a whole collapsed row for its action
                                    // icons; with the refresh button gone that row held nothing, so the
                                    // compact bar gives the height back to the list.
                                    SmallTopAppBar(
                                        title = pageTitles[currentPage],
                                        color = if (backdrop != null) Color.Transparent else surfaceColor,
                                        scrollBehavior = currentScroll,
                                    )
                                }
                            },
                            bottomBar = {
                                if (snapshot.floatingBar) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .navigationBarsPadding()
                                            .padding(horizontal = 24.dp, vertical = 12.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (!blurSupported) {
                                            PlainFloatingBar(
                                                pagerState = pagerState,
                                                labels = tabLabels,
                                                icons = tabIcons,
                                                onSelect = ::navigateToPage,
                                            )
                                        } else {
                                            FloatingBottomBar(
                                                modifier = Modifier
                                                    .widthIn(max = 460.dp)
                                                    .fillMaxWidth(),
                                                selectedIndex = { selectedTab },
                                                onSelected = ::navigateToPage,
                                                backdrop = glassBackdrop,
                                                tabsCount = tabLabels.size,
                                                isBlurEnabled = glassBlurEnabled,
                                                isGlassEnabled = glassEnabled,
                                            ) {
                                                tabIcons.forEachIndexed { index, navIcon ->
                                                    FloatingBottomBarItem(
                                                        onClick = { navigateToPage(index) },
                                                        modifier = Modifier.semantics {
                                                            selected = currentPage == index
                                                        },
                                                    ) {
                                                        val tint = if (!glassBlurEnabled && currentPage == index) {
                                                            MiuixTheme.colorScheme.primary
                                                        } else {
                                                            MiuixTheme.colorScheme.onSurface
                                                        }
                                                        Icon(navIcon, contentDescription = tabLabels[index], tint = tint)
                                                        Text(
                                                            text = tabLabels[index],
                                                            fontSize = 11.sp,
                                                            lineHeight = 14.sp,
                                                            color = tint,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    BlurredBar(backdrop) {
                                        NavigationBar(
                                            color = if (backdrop != null) Color.Transparent else surfaceColor,
                                        ) {
                                            tabIcons.forEachIndexed { index, navIcon ->
                                                NavigationBarItem(
                                                    modifier = Modifier.weight(1f),
                                                    selected = currentPage == index,
                                                    onClick = { navigateToPage(index) },
                                                    icon = navIcon,
                                                    label = tabLabels[index],
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                        ) { innerPadding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pageStretch()
                                    .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                                    .then(
                                        if (snapshot.floatingBar && blurSupported) {
                                            Modifier.layerBackdrop(glassBackdrop)
                                        } else {
                                            Modifier
                                        },
                                    ),
                            ) {
                                HorizontalPager(
                                    state = pagerState,
                                    beyondViewportPageCount = tabLabels.size - 1,
                                    flingBehavior = PagerDefaults.flingBehavior(
                                        state = pagerState,
                                        snapAnimationSpec = pageSwitchAnimationSpec,
                                    ),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(surfaceColor),
                                ) { page ->
                                    // The history filter lives out here so the tab strip can be a
                                    // sticky header of that page's list instead of scrolling away.
                                    var historyFilter by rememberSaveable { mutableIntStateOf(0) }
                                    LazyColumn(
                                        state = listStates[page],
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .imePadding()
                                            .nestedScroll(scrollBehaviors[page].nestedScrollConnection)
                                            .padding(horizontal = 12.dp),
                                        contentPadding = PaddingValues(
                                            // The history page pins its tab strip above the list,
                                            // so that header already carries the bar's height.
                                            top = if (page == 2) {
                                                0.dp
                                            } else {
                                                innerPadding.calculateTopPadding() + 8.dp
                                            },
                                            bottom = innerPadding.calculateBottomPadding() + 24.dp,
                                        ),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        when (page) {
                                            0 -> OverviewTab(
                                                snapshot = snapshot,
                                                isDark = darkTheme,
                                                isMonet = colorMode >= 3,
                                                onGoSyncTab = { navigateToPage(1) },
                                                onGoSettingsTab = { navigateToPage(3) },
                                                onSyncNow = { runSync(force = false) },
                                                onLaunchX = {
                                                    val launch = context.packageManager
                                                        .getLaunchIntentForPackage(Config.TARGET_PKG)
                                                    if (launch != null) {
                                                        context.startActivity(launch)
                                                    } else {
                                                        Toast.makeText(context, "未检测到 X 客户端", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                            )

                                            1 -> SyncTab(
                                                snapshot = snapshot,
                                                serverUrl = serverInput,
                                                syncToken = tokenInput,
                                                syncing = syncing,
                                                onServerUrlChange = { serverInput = it },
                                                onSyncTokenChange = { tokenInput = it },
                                                onTestConnection = { testConnection() },
                                                onSaveConfig = { saveServerAndToken(showToast = true) },
                                                onRefreshProfiles = { refreshProfiles() },
                                                onSaveAndSync = { runSync(force = true) },
                                                onToggleProfileFilter = { profileId, checked ->
                                                    val curSet = if (snapshot.profileFilterCustom) {
                                                        snapshot.selectedProfileIds
                                                    } else {
                                                        snapshot.profiles.map { it.id }.toSet()
                                                    }
                                                    val nextSet = if (checked) curSet + profileId else curSet - profileId
                                                    persistPref {
                                                        putBoolean(Config.K_PROFILE_FILTER_CUSTOM, true)
                                                        putString(
                                                            Config.K_SELECTED_PROFILE_IDS,
                                                            Config.formatProfileIdCsv(nextSet),
                                                        )
                                                        putString(Config.K_ETAG, "")
                                                    }
                                                },
                                            )

                                            2 -> HistoryTab(
                                                entries = snapshot.history,
                                                meta = snapshot.tweetMeta,
                                                filterIdx = historyFilter,
                                                onSelectFilter = { historyFilter = it },
                                                headerTopInset = innerPadding.calculateTopPadding() + 8.dp,
                                                onOpenTweet = { tweetId ->
                                                    val url = "https://x.com/i/status/$tweetId"
                                                    runCatching {
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                                    }.onFailure {
                                                        Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                            )

                                            else -> SettingsTab(
                                                snapshot = snapshot,
                                                onClearHistory = {
                                                    HistoryStore.clear(context)
                                                    TweetMetaStore.clear(context)
                                                    reloadSnapshot()
                                                    Toast.makeText(context, "已清空历史记录", Toast.LENGTH_SHORT).show()
                                                },
                                                onSelectHistoryMax = { limit ->
                                                    persistPref { putInt(Config.K_HISTORY_MAX, limit) }
                                                },
                                                onToggleEnabled = { value ->
                                                    persistPref { putBoolean(Config.K_ENABLED, value) }
                                                },
                                                onToggleGuardUnfavorite = { value ->
                                                    persistPref { putBoolean(Config.K_GUARD_UNFAVORITE, value) }
                                                },
                                                onTogglePushLikes = { value ->
                                                    persistPref { putBoolean(Config.K_PUSH_LIKES, value) }
                                                },
                                                onToggleShowToast = { value ->
                                                    persistPref { putBoolean(Config.K_SHOW_TOAST, value) }
                                                },
                                                onSelectInterval = { minutes ->
                                                    persistPref { putInt(Config.K_SYNC_INTERVAL_MIN, minutes) }
                                                },
                                                onOpenAppearance = { showAppearance = true },
                                                onOpenXAppDetails = {
                                                    val intent = Intent(
                                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                        Uri.parse("package:${Config.TARGET_PKG}"),
                                                    )
                                                    runCatching { context.startActivity(intent) }.onFailure {
                                                        Toast.makeText(context, "无法打开系统应用设置", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlainFloatingBar(
    pagerState: PagerState,
    labels: List<String>,
    icons: List<ImageVector>,
    onSelect: (Int) -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .height(64.dp)
            .clip(CircleShape)
            .background(MiuixTheme.colorScheme.surfaceContainer)
            .border(
                width = 0.5.dp,
                color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                shape = CircleShape,
            )
            .padding(4.dp)
            .selectableGroup(),
    ) {
        val tabWidth = maxWidth / icons.size.coerceAtLeast(1)
        val fraction = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
            .coerceIn(0f, (icons.size - 1).coerceAtLeast(0).toFloat())

        Box(
            modifier = Modifier
                .offset(x = tabWidth * fraction)
                .width(tabWidth)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.1f)),
        )

        Row(modifier = Modifier.fillMaxSize()) {
            icons.forEachIndexed { index, navIcon ->
                val selected = pagerState.currentPage == index
                val tint = if (selected) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.onSurface
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    Icon(navIcon, contentDescription = labels[index], tint = tint)
                    Text(
                        text = labels[index],
                        color = tint,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun loadSnapshot(context: android.content.Context): UiSnapshot {
    val sp = Config.prefs(context)
    val st = Config.statsPrefs(context)
    val idsFile = Config.idsFile(context)
    var idsCount = sp.getInt(Config.K_IDS_COUNT, 0)
    if (idsCount == 0 && idsFile.isFile) {
        idsCount = IdStore.readSortedIds(idsFile).size
    }
    return UiSnapshot(
        serverUrl = sp.getString(Config.K_SERVER_URL, "") ?: "",
        syncToken = sp.getString(Config.K_SYNC_TOKEN, "") ?: "",
        syncIntervalMin = sp.getInt(Config.K_SYNC_INTERVAL_MIN, 30),
        enabled = sp.getBoolean(Config.K_ENABLED, true),
        guardUnfavorite = sp.getBoolean(Config.K_GUARD_UNFAVORITE, true),
        pushLikes = sp.getBoolean(Config.K_PUSH_LIKES, true),
        showToast = sp.getBoolean(Config.K_SHOW_TOAST, true),
        colorMode = sp.getInt(Config.K_COLOR_MODE, 0),
        blurEnabled = sp.getBoolean(Config.K_BLUR_ENABLED, true),
        floatingBar = sp.getBoolean(Config.K_FLOATING_BAR, true),
        liquidGlass = sp.getBoolean(Config.K_LIQUID_GLASS, true),
        uiScale = sp.getFloat(Config.K_UI_SCALE, 1f).coerceIn(0.8f, 1.1f),
        hookActive = st.getBoolean(Config.S_HOOK_ACTIVE, false),
        xVersion = st.getString(Config.S_X_VERSION, "") ?: "",
        hookTarget = st.getString(Config.S_HOOK_TARGET, "") ?: "",
        responsesScanned = st.getLong(Config.S_RESPONSES_SCANNED, 0L),
        tweetsPatched = st.getLong(Config.S_TWEETS_PATCHED, 0L),
        unfavBlocked = st.getLong(Config.S_UNFAV_BLOCKED, 0L),
        likesPushed = st.getLong(Config.S_LIKES_PUSHED, 0L),
        patchedCacheSize = st.getInt(Config.S_PATCHED_CACHE_SIZE, 0),
        lastError = st.getString(Config.S_LAST_ERROR, "") ?: "",
        lastHeartbeatTs = st.getLong(Config.S_LAST_HEARTBEAT_TS, 0L),
        idsCount = idsCount,
        idsVersion = sp.getLong(Config.K_IDS_VERSION, 0L),
        pendingPushCount = Config.getPendingPushIds(sp).size,
        lastSyncTs = sp.getLong(Config.K_LAST_SYNC_TS, 0L),
        lastSyncStatus = sp.getString(Config.K_LAST_SYNC_STATUS, "") ?: "",
        profiles = NasSyncClient.loadCachedProfiles(sp),
        profileFilterCustom = sp.getBoolean(Config.K_PROFILE_FILTER_CUSTOM, false),
        selectedProfileIds = Config.parseProfileIdCsv(
            sp.getString(Config.K_SELECTED_PROFILE_IDS, "") ?: ""
        ),
        lastAccountId = st.getString(Config.S_LAST_ACCOUNT_ID, "") ?: "",
        lastPushStatus = st.getString(Config.K_LAST_PUSH_STATUS, "") ?: "",
        historyMaxRecords = HistoryStore.maxRecords(context),
        history = HistoryStore.loadAll(context),
        tweetMeta = TweetMetaStore.snapshot(context),
    )
}
