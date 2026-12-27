package bk.launcher.lauso

import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import bk.launcher.lauso.ui.glass.GlassButton
import bk.launcher.lauso.ui.glass.GlassFloatingActionButton
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import bk.launcher.lauso.ui.glass.GlassIconButton
import bk.launcher.lauso.scroll.PullToRefresh
import bk.launcher.lauso.scroll.LocalOverScrollState
import bk.launcher.lauso.scroll.OverScrollState
import bk.launcher.lauso.scroll.ScrollTraceSink
import bk.launcher.lauso.scroll.rememberPullToRefreshState
import bk.launcher.lauso.scroll.LocalSpringTimeSource
import bk.launcher.lauso.ui.glass.GlassSwitch
import top.yukonga.miuix.kmp.basic.Text
import bk.launcher.lauso.ui.glass.GlassTextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.PagerInterceptionMode
import bk.launcher.lauso.scroll.overScrollVertical
import top.yukonga.miuix.kmp.utils.pagerGestureOverride
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.utils.springAnimateToPage
import top.yukonga.miuix.kmp.window.WindowDialog
import bk.launcher.lauso.ScrollDiagnostics.attachPageBounds
import bk.launcher.lauso.ui.glass.GlassBackdropState
import bk.launcher.lauso.ui.glass.GlassCard
import bk.launcher.lauso.ui.glass.GlassScene
import bk.launcher.lauso.ui.glass.GlassTheme
import bk.launcher.lauso.ui.glass.GlassTone
import bk.launcher.lauso.ui.glass.LocalGlassBackdrop
import bk.launcher.lauso.ui.glass.LocalGlassPalette
import bk.launcher.lauso.ui.glass.glassSource
import bk.launcher.lauso.ui.glass.glassSourceUpdates
import bk.launcher.lauso.ui.glass.glassSurface
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// This Activity uses AndroidUiFrameClock/Choreographer, whose frame timestamps use nanoTime.
private val AndroidSpringTimeSource: () -> Long = System::nanoTime

@OptIn(ExperimentalFoundationApi::class)
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DebugRuntime.initialize(applicationContext)
        DebugRuntime.event("activity_create", "instance=${System.identityHashCode(this)};restored=${savedInstanceState != null}")
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        val model = ViewModelProvider(this)[LauncherAppViewModel::class.java]
        setContent {
            val controller = remember {
                ThemeController(ColorSchemeMode.MonetSystem, keyColor = Color(0xFF465D91))
            }
            MiuixTheme(controller = controller) {
                GlassTheme {
                    val colors = LocalGlassPalette.current
                    SideEffect {
                        window.statusBarColor = colors.background.toArgb()
                        window.navigationBarColor = colors.background.toArgb()
                        WindowCompat.getInsetsController(window, window.decorView).apply {
                            isAppearanceLightStatusBars = !colors.dark
                            isAppearanceLightNavigationBars = !colors.dark
                        }
                    }
                    CompositionLocalProvider(LocalSpringTimeSource provides AndroidSpringTimeSource) {
                        LauncherSloganApp(this@MainActivity, model)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        DebugRuntime.event("activity_new_intent")
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        ScrollDiagnostics.onTouch(event)
        if (DebugRuntime.enabled && (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP)) {
            DebugRuntime.event("touch", "action=${event.actionMasked};time=${event.eventTime};x=${event.x};y=${event.y}")
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        ScrollDiagnostics.onFocusChanged(hasFocus)
        DebugRuntime.event("activity_focus", hasFocus.toString())
    }

    override fun onDestroy() {
        ScrollDiagnostics.stop("destroyed")
        DebugRuntime.event("activity_destroy", "instance=${System.identityHashCode(this)}")
        super.onDestroy()
    }
}

private const val LAUSO_REPOSITORY_URL = "https://github.com/TheKingBucket001/Lauso"
private const val LAUSO_RELEASE_URL = "https://github.com/TheKingBucket001/Lauso/releases/latest"
private const val LAUSO_LICENSE_URL = "https://github.com/TheKingBucket001/Lauso/blob/main/LICENSE"
private val PageEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val DetailPageAnimation = tween<IntOffset>(durationMillis = 260, easing = PageEasing)
private val ListRefreshTexts = listOf("下拉刷新", "松手刷新", "正在刷新", "刷新完成")

internal object AppPalette {
    val Background: Color @Composable get() = LocalGlassPalette.current.background
    val Surface: Color @Composable get() = LocalGlassPalette.current.surface
    val Primary: Color @Composable get() = LocalGlassPalette.current.primary
    val Ink: Color @Composable get() = LocalGlassPalette.current.ink
    val Muted: Color @Composable get() = LocalGlassPalette.current.muted
    val Divider: Color @Composable get() = LocalGlassPalette.current.divider
}

internal object AppIcons {
    val Home: ImageVector = ImageVector.Builder(
        name = "Home",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).path(fill = SolidColor(Color.White)) {
        moveTo(12f, 3.2f)
        lineTo(4f, 9.6f)
        lineTo(4f, 20f)
        lineTo(9.1f, 20f)
        lineTo(9.1f, 13.9f)
        lineTo(14.9f, 13.9f)
        lineTo(14.9f, 20f)
        lineTo(20f, 20f)
        lineTo(20f, 9.6f)
        close()
    }.build()

    val Settings: ImageVector = ImageVector.Builder(
        name = "Settings",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
        moveTo(9.9f, 3f)
        lineTo(14.1f, 3f)
        lineTo(14.6f, 5.8f)
        lineTo(17f, 7.2f)
        lineTo(19.7f, 6.1f)
        lineTo(21.8f, 9.7f)
        lineTo(19.6f, 11.4f)
        lineTo(19.6f, 14.1f)
        lineTo(21.8f, 15.8f)
        lineTo(19.7f, 19.4f)
        lineTo(17f, 18.3f)
        lineTo(14.6f, 19.7f)
        lineTo(14.1f, 22.5f)
        lineTo(9.9f, 22.5f)
        lineTo(9.4f, 19.7f)
        lineTo(7f, 18.3f)
        lineTo(4.3f, 19.4f)
        lineTo(2.2f, 15.8f)
        lineTo(4.4f, 14.1f)
        lineTo(4.4f, 11.4f)
        lineTo(2.2f, 9.7f)
        lineTo(4.3f, 6.1f)
        lineTo(7f, 7.2f)
        lineTo(9.4f, 5.8f)
        close()
        moveTo(12f, 16.1f)
        curveTo(14.3f, 16.1f, 16.1f, 14.3f, 16.1f, 12f)
        curveTo(16.1f, 9.7f, 14.3f, 7.9f, 12f, 7.9f)
        curveTo(9.7f, 7.9f, 7.9f, 9.7f, 7.9f, 12f)
        curveTo(7.9f, 14.3f, 9.7f, 16.1f, 12f, 16.1f)
        close()
    }.build()
}

@Composable
private fun LauncherSloganApp(activity: MainActivity, model: LauncherAppViewModel) {
    val gateState = model.gateState
    val page = model.page
    val pagerState = rememberPagerState(pageCount = { 2 })
    val navigationScope = rememberCoroutineScope()
    var navigationJob by remember { mutableStateOf<Job?>(null) }
    val homeListState = rememberLazyListState()
    val settingsListState = rememberLazyListState()
    val rules = model.rules
    val editing = model.editorInitialRule
    val saving = model.busy
    var viewingSettings by rememberSaveable { mutableStateOf(false) }
    val environmentReady = !gateState.checking && gateState.hookReady && gateState.rootReady
    val readOnly = !environmentReady || model.settingsReadFailed

    fun recheckEnvironment() {
        viewingSettings = false
        model.recheck()
    }

    LaunchedEffect(model) {
        model.events.collect { event ->
            when (event) {
                is UiEvent.Message -> Toast.makeText(activity, event.text,
                    if (event.long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
                UiEvent.ReturnHome -> activity.startActivity(Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        }
    }

    fun navigateMain(index: Int): Job? {
        if (index == pagerState.targetPage) return null
        navigationJob?.cancel()
        navigationJob = navigationScope.launch {
            pagerState.springAnimateToPage(index)
        }
        return navigationJob
    }

    BackHandler(enabled = page != Page.MAIN || pagerState.currentPage != 0 || pagerState.targetPage != 0) {
        if (page == Page.EDIT && saving) return@BackHandler
        if (page == Page.MAIN) {
            navigateMain(0)
        } else {
            model.backToMain()
        }
    }

    GlassScene {
        if (!model.settingsAvailable || (!environmentReady && !viewingSettings)) {
            EnvironmentGate(gateState, ::recheckEnvironment, model.settingsAvailable) {
                model.backToMain()
                viewingSettings = true
            }
        } else {
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    val returning = targetState == Page.MAIN
                    (slideInHorizontally(
                        animationSpec = DetailPageAnimation,
                        initialOffsetX = { if (returning) -it / 4 else it },
                    ) togetherWith slideOutHorizontally(
                        animationSpec = DetailPageAnimation,
                        targetOffsetX = { if (returning) it else -it / 4 },
                    )).apply {
                        targetContentZIndex = if (returning) -1f else 1f
                    }
                },
                modifier = Modifier.fillMaxSize(),
                label = "detail-transition",
            ) { targetPage ->
                // Each moving page owns an opaque scene sample. Glass cards remain translucent,
                // while outgoing text and controls cannot bleed through the incoming page.
                Box(Modifier.fillMaxSize().clipToBounds()
                    .glassSurface(shape = RectangleShape, tone = GlassTone.Background)) {
                    when (targetPage) {
                        Page.MAIN -> {
                            val navigationBackdrop = remember { GlassBackdropState() }
                            Box(modifier = Modifier.fillMaxSize()) {
                                Box(Modifier.fillMaxSize().glassSource(navigationBackdrop, upstream = LocalGlassBackdrop.current)) {
                                    // Include the static scene under transparent page regions in the navigation input.
                                    Box(Modifier.matchParentSize().glassSurface(shape = RectangleShape, tone = GlassTone.Background))
                                    HorizontalPager(
                                        state = pagerState,
                                        modifier = Modifier.fillMaxSize().traceNestedScroll(ScrollTraceLayer.PAGER_OUTER).pagerGestureOverride(
                                            pagerState = pagerState,
                                            mode = PagerInterceptionMode.TapToHalt,
                                        ).glassSourceUpdates(navigationBackdrop) { pagerState.layoutInfo },
                                        beyondViewportPageCount = 1,
                                        overscrollEffect = null,
                                        flingBehavior = PagerDefaults.flingBehavior(pagerState,
                                            snapAnimationSpec = PagerNavigationSpringSpec),
                                    ) { index ->
                                        val overScrollState = remember(index) { OverScrollState() }
                                        CompositionLocalProvider(LocalOverScrollState provides overScrollState) {
                                            if (index == 0) {
                                                HomeScreen(
                                                    rules = rules,
                                                    pagerState = pagerState,
                                                    navigationBackdrop = navigationBackdrop,
                                                    listState = homeListState,
                                                    reloading = model.reloadSourcePage == 0,
                                                    onReload = { model.reloadSnapshot(0) },
                                                    refreshing = model.busy,
                                                    readOnly = readOnly,
                                                    settingsReadFailed = model.settingsReadFailed,
                                                    onRecheck = ::recheckEnvironment,
                                                    onRefresh = model::refreshLauncher,
                                                    onAbout = model::openAbout,
                                                    onAdd = { model.openEditor(null) },
                                                    onEdit = model::openEditor,
                                                )
                                            } else {
                                                SettingsScreen(
                                                    pagerState = pagerState,
                                                    navigationBackdrop = navigationBackdrop,
                                                    listState = settingsListState,
                                                    reloading = model.reloadSourcePage == 1,
                                                    onReload = { model.reloadSnapshot(1) },
                                                    isSaving = model.busy || readOnly,
                                                    readOnly = readOnly,
                                                    settingsReadFailed = model.settingsReadFailed,
                                                    onRecheck = ::recheckEnvironment,
                                                    onAbout = model::openAbout,
                                                    menuStyle = model.menuStyle,
                                                    compactMenuEnabled = model.compactMenuEnabled,
                                                    visualComfortEnabled = model.visualComfortEnabled,
                                                    disableBackdropBlurEnabled = model.disableBackdropBlurEnabled,
                                                    menuContentEnabled = model.menuContentEnabled,
                                                    onMenuStyleChange = model::saveMenuStyle,
                                                    onCompactChange = { model.savePopupSetting(ConfigurationContract.KEY_COMPACT, it) },
                                                    onVisualComfortChange = { model.savePopupSetting(ConfigurationContract.KEY_VISUAL_COMFORT, it) },
                                                    onDisableBackdropChange = { model.savePopupSetting(ConfigurationContract.KEY_DISABLE_BACKDROP, it) },
                                                    onMenuContentChange = model::saveMenuContent,
                                                )
                                            }
                                        }
                                    }
                                }
                                FloatingMainNavigationBar(
                                    pagerState = pagerState,
                                    onSelect = ::navigateMain,
                                    backdrop = navigationBackdrop,
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                        .navigationBarsPadding().padding(bottom = 20.dp),
                                )
                            }
                        }
                        Page.EDIT -> EditScreen(
                            initial = editing,
                            editorSessionId = model.editorSessionId,
                            configurationChanged = model.editorNeedsReload,
                            saving = saving,
                            readOnly = readOnly || model.editorNeedsReload,
                            settingsReadFailed = model.settingsReadFailed,
                            onReload = model::reloadEditor,
                            onBack = model::backToMain,
                            onSave = model::saveRule,
                            onDelete = { editing?.let(model::deleteRule) },
                        )
                        Page.ABOUT -> AboutScreen(activity = activity, onBack = model::backToMain,
                            onToggleDebug = model::toggleDebugMode, debugModeChanging = model.debugModeChanging)
                    }
                }
            }
        }
    }
}

@Composable
private fun MainPageHeader(
    title: String,
    subtitle: String,
    actions: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = AppPalette.Ink)
            Text(subtitle, fontSize = 12.sp, lineHeight = 16.sp, color = AppPalette.Muted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

@Composable
private fun HomeScreen(
    rules: List<SloganRule>,
    pagerState: PagerState,
    navigationBackdrop: GlassBackdropState,
    listState: LazyListState,
    reloading: Boolean,
    onReload: () -> Unit,
    refreshing: Boolean,
    readOnly: Boolean,
    settingsReadFailed: Boolean,
    onRecheck: () -> Unit,
    onRefresh: () -> Unit,
    onAbout: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (SloganRule) -> Unit,
) {
    val refreshState = rememberPullToRefreshState()
    val glassUpdates = Modifier.glassSourceUpdates(navigationBackdrop,
        isVisible = { pagerState.layoutInfo.visiblePagesInfo.any { it.index == 0 } }) {
        listState.layoutInfo
        refreshState.dragOffset
        refreshState.refreshState
        refreshState.refreshCompleteAnimProgress
    }
    val springTrace = remember { ScrollTraceSink(ScrollDiagnostics::onSpringEvent) }
    ScrollDiagnostics.ObservePage("home", listState, refreshState, pagerState)
    Box(
        modifier = Modifier.fillMaxSize()
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            MainPageHeader("LauSo", "桌面长按菜单标语") {
                GlassIconButton(onClick = onRefresh, enabled = !refreshing && !readOnly) {
                    Image(painterResource(R.drawable.ic_refresh), "刷新桌面", Modifier.size(21.dp),
                        colorFilter = ColorFilter.tint(AppPalette.Ink))
                }
                GlassIconButton(onClick = onAbout) {
                    Image(painterResource(R.drawable.ic_info), "关于", Modifier.size(21.dp),
                        colorFilter = ColorFilter.tint(AppPalette.Ink))
                }
            }
            if (readOnly) ReadOnlyNotice(settingsReadFailed, !refreshing, onRecheck)
            PullToRefresh(
                isRefreshing = reloading,
                onRefresh = onReload,
                pullToRefreshState = refreshState,
                modifier = Modifier.fillMaxWidth().weight(1f).traceNestedScroll(ScrollTraceLayer.HOME_PTR_PARENT),
                refreshTexts = ListRefreshTexts,
                trace = springTrace,
                traceName = "home.ptr",
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().scrollEndHaptic()
                        .traceNestedScroll(ScrollTraceLayer.HOME_LIST_OUTER)
                        .overScrollVertical(trace = springTrace, traceName = "home.overscroll")
                        .traceNestedScroll(ScrollTraceLayer.HOME_LIST_INNER)
                        .attachPageBounds("home").then(glassUpdates),
                    overscrollEffect = null,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (rules.isEmpty()) {
                        item(key = "rules-empty", contentType = "empty") {
                            Column(
                                // fillParentMaxSize already excludes the list's 120dp bottom padding.
                                Modifier.fillParentMaxSize().padding(bottom = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                            ) {
                                Text("还没有标语", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = AppPalette.Ink)
                                Text(if (readOnly) "运行环境就绪后可添加应用规则" else "点击右下角添加应用规则",
                                    fontSize = 13.sp, color = AppPalette.Muted)
                            }
                        }
                    } else {
                        item(key = "rules-heading", contentType = "heading") {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("应用规则", Modifier.weight(1f), fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium, color = AppPalette.Muted)
                                Text("${rules.size} 项", fontSize = 12.sp, color = AppPalette.Muted)
                            }
                        }
                        items(rules, key = { it.packageName }, contentType = { "rule" }) { rule ->
                            Column(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                    .glassSurface(shape = RoundedCornerShape(16.dp))
                                    .clickable(enabled = !refreshing && !readOnly,
                                        interactionSource = null, indication = RulePressIndication) { onEdit(rule) },
                            ) {
                                Row(Modifier.fillMaxWidth().padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(rule.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                            color = AppPalette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (rule.subtitle.isNotBlank()) {
                                            Text(rule.subtitle, fontSize = 13.sp, color = AppPalette.Muted,
                                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text(rule.packageName, fontSize = 11.sp, color = AppPalette.Muted,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text("›", Modifier.padding(start = 12.dp).clearAndSetSemantics {},
                                        fontSize = 24.sp, color = AppPalette.Muted)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!readOnly) {
            GlassFloatingActionButton(
                onClick = onAdd,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 96.dp),
            ) {
                Image(painterResource(R.drawable.ic_add), "添加应用", Modifier.size(26.dp),
                    colorFilter = ColorFilter.tint(AppPalette.Ink))
            }
        }
    }
}


@Composable
private fun SettingsScreen(
    pagerState: PagerState,
    navigationBackdrop: GlassBackdropState,
    listState: LazyListState,
    reloading: Boolean,
    onReload: () -> Unit,
    isSaving: Boolean,
    readOnly: Boolean,
    settingsReadFailed: Boolean,
    onRecheck: () -> Unit,
    onAbout: () -> Unit,
    menuStyle: MenuStyle,
    compactMenuEnabled: Boolean,
    visualComfortEnabled: Boolean,
    disableBackdropBlurEnabled: Boolean,
    menuContentEnabled: Map<String, Boolean>,
    onMenuStyleChange: (MenuStyle) -> Unit,
    onCompactChange: (Boolean) -> Unit,
    onVisualComfortChange: (Boolean) -> Unit,
    onDisableBackdropChange: (Boolean) -> Unit,
    onMenuContentChange: (String, Boolean) -> Unit,
) {
    val refreshState = rememberPullToRefreshState()
    val glassUpdates = Modifier.glassSourceUpdates(navigationBackdrop,
        isVisible = { pagerState.layoutInfo.visiblePagesInfo.any { it.index == 1 } }) {
        listState.layoutInfo
        refreshState.dragOffset
        refreshState.refreshState
        refreshState.refreshCompleteAnimProgress
    }
    val springTrace = remember { ScrollTraceSink(ScrollDiagnostics::onSpringEvent) }
    ScrollDiagnostics.ObservePage("settings", listState, refreshState, pagerState)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        MainPageHeader("设置", "外观与菜单内容") {
            GlassIconButton(onClick = onAbout) {
                Image(painterResource(R.drawable.ic_info), "关于", Modifier.size(21.dp),
                    colorFilter = ColorFilter.tint(AppPalette.Ink))
            }
        }
        if (readOnly) ReadOnlyNotice(settingsReadFailed, !reloading, onRecheck)
        PullToRefresh(
            isRefreshing = reloading,
            onRefresh = onReload,
            pullToRefreshState = refreshState,
            modifier = Modifier.fillMaxWidth().weight(1f).traceNestedScroll(ScrollTraceLayer.SETTINGS_PTR_PARENT),
            refreshTexts = ListRefreshTexts,
            trace = springTrace,
            traceName = "settings.ptr",
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().scrollEndHaptic()
                    .traceNestedScroll(ScrollTraceLayer.SETTINGS_LIST_OUTER)
                    .overScrollVertical(trace = springTrace, traceName = "settings.overscroll")
                    .traceNestedScroll(ScrollTraceLayer.SETTINGS_LIST_INNER)
                    .attachPageBounds("settings").then(glassUpdates),
                overscrollEffect = null,
                contentPadding = PaddingValues(bottom = 120.dp),
            ) {
                item(key = "style-heading", contentType = "heading") {
                    SectionTitle("菜单风格", topPadding = 4.dp)
                }
                item(key = "style", contentType = "settings-group") {
                    GlassCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), cornerRadius = 20.dp) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("风格切换", color = AppPalette.Ink, fontSize = 17.sp,
                                modifier = Modifier.weight(1f))
                            MenuStyleSelector(menuStyle, isSaving, onMenuStyleChange)
                        }
                    }
                }
                item(key = "appearance-heading", contentType = "heading") {
                    SectionTitle("菜单外观")
                }
                item(key = "appearance", contentType = "settings-group") {
                    SettingsRows(3) { index ->
                        when (index) {
                            0 -> SettingSwitch(compactMenuEnabled, !isSaving, onCompactChange,
                                "紧凑菜单", "收窄面板、文字和菜单行")
                            1 -> SettingSwitch(visualComfortEnabled, compactMenuEnabled && !isSaving,
                                onVisualComfortChange, "视觉舒适", "紧凑模式下减少空白约 35%")
                            2 -> SettingSwitch(disableBackdropBlurEnabled, !isSaving, onDisableBackdropChange,
                                "关闭全屏背景模糊", "保持桌面背景清晰")
                        }
                    }
                }
                item(key = "content-heading", contentType = "heading") { SectionTitle("菜单内容") }
                item(key = "content", contentType = "settings-group") {
                    MenuContentRows(MenuContentOptions.take(2), menuContentEnabled, !isSaving, onMenuContentChange)
                }
                item(key = "system-heading", contentType = "heading") { SectionTitle("系统菜单项") }
                item(key = "system", contentType = "settings-group") {
                    MenuContentRows(MenuContentOptions.drop(2), menuContentEnabled, !isSaving, onMenuContentChange)
                }
            }
        }
    }
}

internal data class MenuContentOption(
    val key: String,
    val title: String,
    val summary: String,
)

internal val MenuContentOptions = listOf(
    MenuContentOption(
        MenuContentSettings.DISABLE_LONG_PRESS_MENU,
        "移除“更多”入口",
        "将可用系统项直接放入长按菜单",
    ),
    MenuContentOption(
        MenuContentSettings.HIDE_DEEP_SHORTCUTS,
        "隐藏应用快捷方式",
        "不显示应用提供的深度快捷方式",
    ),
    MenuContentOption(
        MenuContentSettings.HIDE_PRIVACY_LOCK,
        "隐藏隐私锁",
        "隐藏“隐私锁”菜单项",
    ),
    MenuContentOption(
        MenuContentSettings.HIDE_CLOSE_PRIVACY_LOCK,
        "隐藏关闭隐私锁",
        "隐藏“关闭隐私锁”菜单项",
    ),
    MenuContentOption(
        MenuContentSettings.HIDE_APP_INFO,
        "隐藏应用详情",
        "隐藏“应用详情”菜单项",
    ),
    MenuContentOption(
        MenuContentSettings.HIDE_APP_SHARE,
        "隐藏分享",
        "隐藏“分享”菜单项",
    ),
    MenuContentOption(
        MenuContentSettings.HIDE_APP_EDIT,
        "隐藏编辑",
        "隐藏“编辑”菜单项",
    ),
    MenuContentOption(
        MenuContentSettings.HIDE_APP_UNINSTALL,
        "隐藏卸载",
        "隐藏长按菜单中的“卸载”入口",
    ),
    MenuContentOption(
        MenuContentSettings.HIDE_SERVICE_CARD,
        "隐藏服务卡片",
        "隐藏“添加服务卡片”菜单项",
    ),
)

/** Draws one settings group without changing the list's input or scroll behavior. */
@Composable
private fun SettingsRows(
    count: Int,
    content: @Composable (Int) -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), cornerRadius = 20.dp) {
        repeat(count) { index ->
            content(index)
            if (index < count - 1) SettingsDivider()
        }
    }
}

@Composable
private fun MenuContentRows(
    options: List<MenuContentOption>,
    values: Map<String, Boolean>,
    enabled: Boolean,
    onChange: (String, Boolean) -> Unit,
) {
    SettingsRows(options.size) { index ->
        val option = options[index]
        SettingSwitch(values[option.key] == true, enabled, { onChange(option.key, it) },
            option.title, option.summary)
    }
}

/** MIUIX setting row whose label area intentionally has no click handler. */
@Composable
private fun SettingSwitch(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    summary: String,
) {
    BasicComponent(
        title = title,
        titleColor = BasicComponentDefaults.titleColor(color = AppPalette.Ink),
        summary = summary,
        summaryColor = BasicComponentDefaults.summaryColor(color = AppPalette.Muted),
        enabled = enabled,
        endActions = {
            GlassSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
            )
        },
    )
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = AppPalette.Divider,
    )
}

@Composable
private fun EditScreen(
    initial: SloganRule?,
    editorSessionId: Long,
    configurationChanged: Boolean,
    saving: Boolean,
    readOnly: Boolean,
    settingsReadFailed: Boolean,
    onReload: () -> Unit,
    onBack: () -> Unit,
    onSave: (String, String, String, String) -> Unit,
    onDelete: () -> Unit,
) {
    var packageName by rememberSaveable(editorSessionId) { mutableStateOf(initial?.packageName.orEmpty()) }
    var title by rememberSaveable(editorSessionId) { mutableStateOf(initial?.title.orEmpty()) }
    var subtitle by rememberSaveable(editorSessionId) { mutableStateOf(initial?.subtitle.orEmpty()) }
    var toastMessage by rememberSaveable(editorSessionId) { mutableStateOf(initial?.toastMessage.orEmpty()) }
    var showDeleteDialog by remember(editorSessionId) { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    val editorHeader: @Composable () -> Unit = {
        Row(modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassIconButton(onClick = onBack, enabled = !saving) {
                Image(painterResource(R.drawable.ic_back), "返回", Modifier.size(22.dp),
                    colorFilter = ColorFilter.tint(AppPalette.Ink))
            }
            Text(if (initial == null) "添加菜单项" else "编辑菜单项", modifier = Modifier.padding(start = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
    val editorFields: @Composable () -> Unit = {
        if (configurationChanged) {
            Text("配置已更改，当前草稿已保留。载入最新配置会替换当前草稿。",
                style = MiuixTheme.textStyles.body2, color = AppPalette.Muted)
            GlassTextButton(text = "载入最新配置", onClick = onReload, enabled = !saving)
        } else if (readOnly) ReadOnlyNotice(settingsReadFailed, !saving, onReload)
        TextField(
            value = packageName,
            onValueChange = { packageName = TextInputLimit.truncate(it, 180) },
            modifier = Modifier.fillMaxWidth().glassSurface(tone = GlassTone.Input),
            colors = glassTextFieldColors(),
            label = "应用包名",
            useLabelAsPlaceholder = true,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            enabled = !saving && !readOnly,
        )
        TextField(
            value = title,
            onValueChange = { title = TextInputLimit.truncate(it, RuleStore.maxTitleLength()) },
            modifier = Modifier.fillMaxWidth().glassSurface(tone = GlassTone.Input),
            colors = glassTextFieldColors(),
            label = "主标语",
            useLabelAsPlaceholder = true,
            singleLine = true,
            enabled = !saving && !readOnly,
        )
        TextField(
            value = subtitle,
            onValueChange = { subtitle = TextInputLimit.truncate(it, RuleStore.maxSubtitleLength()) },
            modifier = Modifier.fillMaxWidth().glassSurface(tone = GlassTone.Input),
            colors = glassTextFieldColors(),
            label = "副标语（可选）",
            useLabelAsPlaceholder = true,
            singleLine = true,
            enabled = !saving && !readOnly,
        )
        TextField(
            value = toastMessage,
            onValueChange = { toastMessage = TextInputLimit.truncate(it, RuleStore.maxToastLength()) },
            modifier = Modifier.fillMaxWidth().glassSurface(tone = GlassTone.Input),
            colors = glassTextFieldColors(),
            label = "点击气泡（可选）",
            useLabelAsPlaceholder = true,
            singleLine = true,
            enabled = !saving && !readOnly,
        )
        GlassButton(onClick = { onSave(packageName, title, subtitle, toastMessage) },
            enabled = !saving && !readOnly, accent = false, modifier = Modifier.fillMaxWidth()) {
            Text(if (saving) "保存中" else "保存")
        }
        if (initial != null) {
            GlassTextButton(text = "删除这条规则", onClick = { showDeleteDialog = true }, enabled = !saving && !readOnly,
                destructive = true,
                modifier = Modifier.fillMaxWidth())
        }
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize()
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        // Width stays stable while the IME changes height, preserving the focused field's composition.
        if (maxWidth >= 600.dp) {
            Row(Modifier.fillMaxSize().imePadding()) {
                Box(Modifier.width(220.dp)) { editorHeader() }
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight()
                        .verticalScroll(scrollState, overscrollEffect = null)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) { editorFields() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                editorHeader()
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f).imePadding()
                        .verticalScroll(scrollState, overscrollEffect = null)
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) { editorFields() }
            }
        }
    }
    if (showDeleteDialog) {
        // A separate Android window: use stable glass colouring, never sample the Activity's nodes.
        WindowDialog(show = true, backgroundColor = AppPalette.Surface,
            onDismissRequest = { showDeleteDialog = false }) {
            Column(Modifier.glassSurface(tone = GlassTone.Stable),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("删除这条规则", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppPalette.Ink)
                Text("删除后，桌面长按该应用将恢复原有菜单。",
                    style = MiuixTheme.textStyles.body2, color = AppPalette.Muted)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassTextButton(text = "取消", onClick = { showDeleteDialog = false },
                        stable = true, modifier = Modifier.weight(1f))
                    GlassTextButton(text = "删除", enabled = !saving && !readOnly,
                        onClick = { showDeleteDialog = false; onDelete() }, stable = true, destructive = true,
                        modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun glassTextFieldColors() = TextFieldDefaults.textFieldColors(
    backgroundColor = Color.Transparent,
    labelColor = AppPalette.Muted,
    borderColor = AppPalette.Primary,
)


@Composable
private fun EnvironmentGate(
    state: GateState,
    onRefresh: () -> Unit,
    canViewSettings: Boolean,
    onViewSettings: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize()
            .statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 30.dp, bottom = 28.dp),
    ) {
        item {
            Text("LauSo", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = AppPalette.Ink)
            Text(
                if (state.checking) "正在检查运行环境" else "运行环境未就绪",
                modifier = Modifier.padding(top = 7.dp),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = if (state.checking) AppPalette.Primary else LocalGlassPalette.current.danger,
            )
            Text(
                if (state.checking) "正在确认 LSPosed 框架作用域与 Root 授权。"
                else "可以先查看已有设置。保存和刷新桌面需要完成以下检查。",
                modifier = Modifier.padding(top = 7.dp),
                style = MiuixTheme.textStyles.body2,
                color = AppPalette.Muted,
                lineHeight = 20.sp,
            )
        }
        item { SectionTitle("运行环境") }
        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                GateRow(
                    title = "LSPosed 框架",
                    passed = state.hookReady,
                    summary = state.hookMessage,
                )
                InfoDivider()
                GateRow(
                    title = "Root 授权",
                    passed = state.rootReady,
                    summary = state.rootMessage,
                )
            }
        }
        item {
            GlassTextButton(
                text = if (state.checking) "正在检查" else "重新检查",
                onClick = onRefresh,
                enabled = !state.checking,
                accent = true,
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
            )
        }
        item {
            GlassTextButton(
                text = "仅查看设置",
                onClick = onViewSettings,
                enabled = canViewSettings && !state.checking,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun ReadOnlyNotice(settingsReadFailed: Boolean, enabled: Boolean, onRecheck: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
            .glassSurface(tone = GlassTone.Notice).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("只读查看", fontWeight = FontWeight.Medium, color = AppPalette.Primary)
            Text(
                if (settingsReadFailed) "设置读取失败，已保留上次数据。重新读取成功后才能保存。"
                else "运行环境未就绪，保存和刷新桌面暂不可用。",
                fontSize = 12.sp,
                color = AppPalette.Muted,
            )
        }
        GlassTextButton(text = "重新检查", onClick = onRecheck, enabled = enabled,
            modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun GateRow(title: String, passed: Boolean, summary: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 18.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier.padding(top = 6.dp).size(9.dp).clip(CircleShape)
                .background(if (passed) LocalGlassPalette.current.success else LocalGlassPalette.current.danger),
        )
        Column(modifier = Modifier.padding(start = 13.dp).weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, color = AppPalette.Ink)
            Text(
                summary,
                modifier = Modifier.padding(top = 4.dp),
                style = MiuixTheme.textStyles.body2,
                color = AppPalette.Muted,
                lineHeight = 20.sp,
            )
        }
        Text(
            if (passed) "已就绪" else "未通过",
            modifier = Modifier.padding(start = 10.dp, top = 1.dp),
            style = MiuixTheme.textStyles.body2,
            color = if (passed) LocalGlassPalette.current.success else LocalGlassPalette.current.danger,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun AboutScreen(activity: MainActivity, onBack: () -> Unit,
    onToggleDebug: () -> Unit, debugModeChanging: Boolean) {
    val actionTextStyle = MiuixTheme.textStyles.body2.copy(
        fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold,
    )
    val textMeasurer = rememberTextMeasurer()
    val rightColumnWidth = with(LocalDensity.current) {
        maxOf(textMeasurer.measure("GitHub", actionTextStyle).size.width,
            textMeasurer.measure("GPL-3.0", actionTextStyle).size.width).toDp()
    } + 24.dp
    val iconScale = remember { Animatable(1f) }
    val iconScope = rememberCoroutineScope()
    var iconJob by remember { mutableStateOf<Job?>(null) }
    var iconTaps by remember { mutableIntStateOf(0) }
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(onClick = onBack) {
                Image(
                    painterResource(R.drawable.ic_back),
                    "返回",
                    Modifier.size(24.dp),
                    colorFilter = ColorFilter.tint(AppPalette.Ink),
                )
            }
            Text(
                "关于 LauSo",
                style = MiuixTheme.textStyles.subtitle,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                color = AppPalette.Ink,
            )
            Spacer(Modifier.width(48.dp))
        }
        Column(modifier = Modifier.weight(1f).fillMaxWidth()
            .verticalScroll(rememberScrollState(), overscrollEffect = null)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(22.dp))
                        .glassSurface(shape = RoundedCornerShape(22.dp), tone = GlassTone.Control)
                        .padding(4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(painterResource(R.drawable.ic_brand), "LauSo 图标", Modifier.size(64.dp)
                        .graphicsLayer { scaleX = iconScale.value; scaleY = iconScale.value }
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF0A67C7))
                        .clickable(enabled = !debugModeChanging, indication = null,
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {
                            iconJob?.cancel()
                            iconJob = iconScope.launch {
                                iconScale.animateTo(0.86f, tween(80))
                                iconScale.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 700f))
                            }
                            iconTaps++
                            if (iconTaps == 5) {
                                iconTaps = 0
                                onToggleDebug()
                            }
                        })
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("LauSo", fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp,
                        color = AppPalette.Ink)
                    Text(
                        "为桌面长按菜单添加自定义标语。",
                        color = AppPalette.Muted,
                        fontWeight = FontWeight.Normal,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
            GlassCard(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                InfoRow("当前版本", BuildConfig.VERSION_NAME, rightColumnWidth)
                AboutInfoDivider()
                InfoRow("模块 ID", "LauSo", rightColumnWidth)
                AboutInfoDivider()
                InfoRow("维护者", "Bucket", rightColumnWidth)
            }
            AboutSectionTitle("项目")
            GlassCard(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                AboutActionRow("查看源代码", "GitHub · TheKingBucket001/Lauso", "GitHub", rightColumnWidth) {
                    openExternalUrl(activity, LAUSO_REPOSITORY_URL)
                }
                AboutInfoDivider()
                AboutActionRow("开源许可证", "GNU General Public License v3.0", "GPL-3.0", rightColumnWidth) {
                    openExternalUrl(activity, LAUSO_LICENSE_URL)
                }
            }
            AboutSectionTitle("更新")
            GlassCard(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                AboutActionRow("检查更新", "查看是否有新版本", "检查", rightColumnWidth) {
                    openExternalUrl(activity, LAUSO_RELEASE_URL)
                }
            }
        }
    }
}

@Composable
private fun AboutSectionTitle(text: String) {
    Text(text, style = MiuixTheme.textStyles.subtitle, fontWeight = FontWeight.Bold,
        color = AppPalette.Ink,
        modifier = Modifier.padding(start = 24.dp, top = 8.dp, bottom = 2.dp))
}

@Composable
private fun AboutInfoDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(AppPalette.Divider))
}

private fun openExternalUrl(activity: MainActivity, url: String) {
    try {
        activity.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: RuntimeException) {
        Toast.makeText(activity, "无法打开链接", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun SectionTitle(text: String, topPadding: Dp = 16.dp) {
    Text(text, modifier = Modifier.padding(start = 20.dp, top = topPadding, bottom = 8.dp),
        fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AppPalette.Muted)
}

@Composable
private fun InfoRow(label: String, value: String, rightColumnWidth: Dp) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.body1, color = AppPalette.Primary)
        Text(
            value,
            modifier = Modifier.padding(start = 12.dp).width(rightColumnWidth),
            style = MiuixTheme.textStyles.body1,
            color = AppPalette.Ink,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun InfoDivider() {
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(AppPalette.Divider))
}

@Composable
private fun AboutActionRow(
    title: String,
    summary: String,
    action: String,
    rightColumnWidth: Dp,
    onClick: () -> Unit,
) {
    val badgeStyle = MiuixTheme.textStyles.body2.copy(
        fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold,
    )
    Row(
        modifier = Modifier.clickable(onClick = onClick).fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Bold, color = AppPalette.Ink)
            Text(
                summary,
                style = MiuixTheme.textStyles.body2,
                color = AppPalette.Primary,
            )
        }
        Text(
            action,
            modifier = Modifier.padding(start = 12.dp).width(rightColumnWidth)
                .glassSurface(shape = RoundedCornerShape(12.dp), tone = GlassTone.Control)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            color = AppPalette.Primary,
            style = badgeStyle,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}
