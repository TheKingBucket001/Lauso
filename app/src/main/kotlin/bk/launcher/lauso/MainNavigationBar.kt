package bk.launcher.lauso

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.Text
import bk.launcher.lauso.ui.glass.GlassBackdropState
import bk.launcher.lauso.ui.glass.GlassTone
import bk.launcher.lauso.ui.glass.LocalGlassPalette
import bk.launcher.lauso.ui.glass.glassSurface
import kotlin.math.abs
import kotlin.math.round

private enum class BottomBarVisual { PAGER, PREVIEW, COMMITTING, RETURNING }

/** A drag previews locally. Only a valid release invokes the existing page animation. */
@Composable
internal fun FloatingMainNavigationBar(
    pagerState: PagerState,
    onSelect: (Int) -> Job?,
    modifier: Modifier = Modifier,
    backdrop: GlassBackdropState? = null,
) {
    val tabs = remember { listOf("首页" to AppIcons.Home, "设置" to AppIcons.Settings) }
    val drag = remember { BottomBarDragState(tabs.size) }
    val handoff = remember { BottomBarHandoff() }
    val scope = rememberCoroutineScope()
    val animation = remember { Animatable(0f) }
    val window = LocalWindowInfo.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val horizontalDragSlop = with(density) { 16.dp.toPx() }
    val verticalDragSlop = with(density) { 24.dp.toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelect)
    var visual by remember { mutableStateOf(BottomBarVisual.PAGER) }
    var previewIndex by remember { mutableIntStateOf(-1) }
    var dragPosition by remember { mutableFloatStateOf(0f) }
    var animationStart by remember { mutableFloatStateOf(0f) }
    var animationReady by remember { mutableStateOf(false) }
    var visualJob by remember { mutableStateOf<Job?>(null) }
    var attached by remember { mutableStateOf(true) }
    var commitCount by remember { mutableLongStateOf(0L) }
    var lastCommitGesture by remember { mutableLongStateOf(0L) }
    var lastCommitReason by remember { mutableStateOf("none") }
    var diagnosticSequence by remember { mutableLongStateOf(0L) }

    fun pagePosition(): Float = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
        .coerceIn(0f, tabs.lastIndex.toFloat())

    fun visiblePosition(): Float {
        val value = if (animationReady) animation.value else animationStart
        return when (visual) {
            BottomBarVisual.PAGER -> pagePosition()
            BottomBarVisual.PREVIEW -> dragPosition + value
            BottomBarVisual.COMMITTING -> value
            BottomBarVisual.RETURNING -> pagePosition() + value
        }.coerceIn(0f, tabs.lastIndex.toFloat())
    }

    fun publish(reason: String) {
        if (!DebugRuntime.enabled) return
        diagnosticSequence++
        val phase = if (drag.pointerDown) drag.phase.name.lowercase() else visual.name.lowercase()
            .let { if (it == "pager") "idle" else it }
        val value = JSONObject().put("schema", 1).put("seq", diagnosticSequence)
            .put("uptimeMs", SystemClock.uptimeMillis()).put("gestureId", drag.gestureId)
            .put("event", reason)
            .put("phase", phase).put("pointerDown", drag.pointerDown).put("armed", drag.armed)
            .put("inside", drag.previewIndex != null || drag.phase == BottomBarDragState.Phase.PENDING)
            .put("previewPage", drag.previewIndex ?: JSONObject.NULL)
            .put("pagerCurrentPage", pagerState.currentPage).put("pagerTargetPage", pagerState.targetPage)
            .put("pagerSettledPage", pagerState.settledPage)
            .put("pagerOffsetFraction", round(pagerState.currentPageOffsetFraction * 10000f) / 10000f)
            .put("commitCount", commitCount).put("armCount", drag.armCount).put("lastCommitGestureId", lastCommitGesture)
            .put("lastCommitReason", lastCommitReason).put("longPressTimeoutMs", BottomBarGesturePolicy.LONG_PRESS_TIMEOUT_MILLIS)
            .toString()
        DebugRuntime.state("bottom_bar", value)
    }

    fun prepare(mode: BottomBarVisual, start: Float): Long {
        val token = handoff.begin()
        visualJob?.cancel()
        visual = mode
        animationStart = start
        animationReady = false
        return token
    }

    fun returnToPager() {
        if (!attached || visual == BottomBarVisual.PAGER) return
        val start = visiblePosition() - pagePosition()
        val token = prepare(BottomBarVisual.RETURNING, start)
        previewIndex = -1
        visualJob = scope.launch {
            animation.snapTo(start)
            if (!handoff.owns(token)) return@launch
            animationReady = true
            animation.animateTo(0f, folmeSpring(damping = 1f, response = 0.22f))
            if (handoff.owns(token)) {
                visual = BottomBarVisual.PAGER
                publish("returned")
            }
        }
    }

    fun preview() {
        val start = visiblePosition() - drag.position
        dragPosition = drag.position
        previewIndex = drag.previewIndex ?: -1
        val token = prepare(BottomBarVisual.PREVIEW, start)
        visualJob = scope.launch {
            animation.snapTo(start)
            if (!handoff.owns(token)) return@launch
            animationReady = true
            animation.animateTo(0f, folmeSpring(damping = 1f, response = 0.16f))
        }
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun submit(index: Int, reason: String, gestureId: Long): Job? {
        if (index == pagerState.targetPage) return null
        commitCount++
        lastCommitGesture = gestureId
        lastCommitReason = reason
        val job = select(index)
        publish("submit")
        return job
    }

    fun commit(selection: BottomBarDragState.Selection) {
        val start = visiblePosition()
        val token = prepare(BottomBarVisual.COMMITTING, start)
        previewIndex = selection.index
        val navigation = submit(selection.index, "long_drag", selection.gestureId)
        visualJob = scope.launch {
            animation.snapTo(start)
            if (!handoff.owns(token)) return@launch
            animationReady = true
            coroutineScope {
                val settle = launch {
                    animation.animateTo(selection.index.toFloat(), folmeSpring(damping = 1f, response = 0.22f))
                }
                navigation?.join()
                if (!handoff.owns(token)) return@coroutineScope
                if (!pagerState.isScrollInProgress && abs(pagePosition() - selection.index) < 0.001f) {
                    settle.join()
                    if (handoff.owns(token)) {
                        visual = BottomBarVisual.PAGER
                        previewIndex = -1
                        publish("committed")
                    }
                } else {
                    settle.cancelAndJoin()
                    if (handoff.owns(token)) returnToPager()
                }
            }
        }
    }

    fun cancel(reason: String) {
        if (!drag.pointerDown || drag.phase == BottomBarDragState.Phase.CANCELLED) return
        drag.cancel(reason)
        previewIndex = -1
        returnToPager()
        publish(reason)
    }

    val callbacks by rememberUpdatedState(BottomBarPointerCallbacks(
        begin = { id, point ->
            (attached && window.isWindowFocused && drag.begin(id, point.x, point.y)).also {
                if (it) publish("down")
            }
        },
        arm = { id, point ->
            drag.arm(id, point.x, point.y).also {
                if (it) { preview(); publish("long_press") }
            }
        },
        move = { id, point ->
            val before = drag.previewIndex
            val phase = drag.phase
            if (drag.move(id, point.x, point.y)) {
                dragPosition = drag.position
                previewIndex = drag.previewIndex ?: -1
                if (before != drag.previewIndex || phase != drag.phase) publish("candidate")
            }
        },
        release = { id, point ->
            val selection = drag.release(id, point.x, point.y, pagerState.targetPage)
            if (selection != null) commit(selection) else returnToPager()
            publish("release")
        },
        cancel = ::cancel,
        finish = { drag.finish(); publish("up") },
        valid = { attached && window.isWindowFocused && drag.phase != BottomBarDragState.Phase.CANCELLED },
    ))

    LaunchedEffect(window.isWindowFocused) {
        if (!window.isWindowFocused) cancel("focus_lost")
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { listOf(pagerState.currentPage, pagerState.targetPage, pagerState.settledPage) }
            .collect { publish("pager") }
    }
    DisposableEffect(Unit) {
        onDispose {
            attached = false
            handoff.begin()
            visualJob?.cancel()
            drag.cancel("disposed")
            publish("disposed")
        }
    }

    val emphasis by animateFloatAsState(
        if (visual == BottomBarVisual.PREVIEW && previewIndex >= 0) 1f else 0f,
        folmeSpring(damping = 1f, response = 0.2f), label = "tab-lift",
    )
    val palette = LocalGlassPalette.current
    val shine = remember(palette) {
        Brush.verticalGradient(listOf(palette.rim.copy(alpha = if (palette.dark) 0.12f else 0.24f), Color.Transparent))
    }
    BoxWithConstraints(
        modifier = modifier.padding(horizontal = 28.dp).widthIn(max = 198.dp).fillMaxWidth()
            .shadow(5.dp, CircleShape,
                ambientColor = Color.Black.copy(alpha = 0.04f),
                spotColor = Color.Black.copy(alpha = 0.08f))
            .clip(CircleShape).glassSurface(backdrop = backdrop, shape = CircleShape, tone = GlassTone.Chrome)
            .height(56.dp).padding(4.dp)
            .onSizeChanged {
                val held = drag.pointerDown
                if (drag.updateBounds(it.width.toFloat(), it.height.toFloat(), rtl,
                        horizontalDragSlop, verticalDragSlop) && held) {
                    previewIndex = -1
                    returnToPager()
                    publish("geometry")
                }
            }
            .pointerInput(Unit) { detectBottomBarDrag { callbacks } },
    ) {
        val tabWidth = maxWidth / tabs.size
        Box(
            Modifier.align(AbsoluteAlignment.TopLeft).graphicsLayer {
                val logical = visiblePosition()
                translationX = (if (rtl) tabs.lastIndex - logical else logical) * tabWidth.toPx()
                scaleX = 1f + 0.03f * emphasis
                scaleY = 1f - 0.02f * emphasis
                translationY = -0.5.dp.toPx() * emphasis
            }.width(tabWidth).fillMaxHeight().clip(CircleShape)
                .drawWithContent {
                    // Layer translation alone does not dirty this display list. Re-sample the
                    // same external backdrop while the existing gesture/animation moves it.
                    visiblePosition()
                    emphasis
                    drawContent()
                }
                .glassSurface(backdrop = backdrop, shape = CircleShape, tone = GlassTone.Selected),
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = emphasis }.background(shine))
        }
        Row(Modifier.fillMaxSize().selectableGroup()) {
            tabs.forEachIndexed { index, (label, icon) ->
                val selected = pagerState.targetPage == index
                val previewed = visual == BottomBarVisual.PREVIEW || visual == BottomBarVisual.COMMITTING
                val highlighted = if (previewed) previewIndex == index else selected
                MainNavigationTab(
                    modifier = Modifier.weight(1f),
                    label = label,
                    icon = icon,
                    selected = selected,
                    highlighted = highlighted,
                    previewed = previewed,
                    onClick = {
                        if (!drag.blocksClick && window.isWindowFocused) {
                            returnToPager()
                            submit(index, "tap", drag.gestureId)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun MainNavigationTab(
    modifier: Modifier,
    label: String,
    icon: ImageVector,
    selected: Boolean,
    highlighted: Boolean,
    previewed: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !previewed) 0.94f else 1f,
        folmeSpring(damping = 1f, response = 0.22f), label = "tab-press")
    val color by animateColorAsState(if (highlighted) AppPalette.Primary else AppPalette.Muted,
        animationSpec = tween(140), label = "tab-color")
    Column(
        modifier = modifier.fillMaxHeight().clip(CircleShape)
            .selectable(selected = selected, role = Role.Tab,
                interactionSource = interaction, indication = null,
                onClick = onClick)
            .graphicsLayer { scaleX = scale; scaleY = scale },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
    ) {
        Image(icon, contentDescription = null, modifier = Modifier.size(22.dp),
            colorFilter = ColorFilter.tint(color))
        Text(label, color = color, fontSize = 11.sp, lineHeight = 14.sp,
            fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
