package bk.launcher.lauso

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bk.launcher.lauso.ui.glass.GlassTone
import bk.launcher.lauso.ui.glass.LocalGlassPalette
import bk.launcher.lauso.ui.glass.glassSurface
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.Text
import org.json.JSONObject

private val MenuStyles = listOf(MenuStyle.NATIVE, MenuStyle.TRANSLUCENT, MenuStyle.GLASS)
private val MenuStyleLabels = listOf("关闭菜单风格", "半透明菜单", "玻璃菜单")

/** One transient preview and one existing complete-configuration submit path. */
@Composable
internal fun MenuStyleSelector(
    menuStyle: MenuStyle,
    isSaving: Boolean,
    onSaveMenuStyle: (MenuStyle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val drag = remember { BottomBarDragState(MenuStyles.size) }
    val window = LocalWindowInfo.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val submit by rememberUpdatedState(onSaveMenuStyle)
    val confirmed by rememberUpdatedState(menuStyle)
    val saving by rememberUpdatedState(isSaving)
    var attached by remember { mutableStateOf(true) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var gestureStyle by remember { mutableStateOf(menuStyle) }
    var previewPosition by remember { mutableStateOf<Float?>(null) }
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    var pending by remember { mutableStateOf(MenuStylePendingSelection()) }
    var submitCount by remember { mutableLongStateOf(0L) }
    var diagnosticSequence by remember { mutableLongStateOf(0L) }
    val reconciled = pending.reconcile(menuStyle, isSaving)
    val selectedStyle = reconciled.requested ?: menuStyle
    val selectedIndex = MenuStyles.indexOf(selectedStyle)
    val canSelect = !isSaving && reconciled.requested == null
    val horizontalSlop = with(density) { 16.dp.toPx() }
    val verticalSlop = with(density) { 24.dp.toPx() }

    fun publish(event: String, reason: String? = null) {
        if (!DebugRuntime.enabled) return
        diagnosticSequence++
        val phase = if (drag.pointerDown) drag.phase.name.lowercase()
            else if (pending.requested != null) "saving" else "idle"
        DebugRuntime.state("menu_style_selector", JSONObject()
            .put("schema", 1).put("seq", diagnosticSequence).put("uptimeMs", SystemClock.uptimeMillis())
            .put("event", event).put("reason", reason ?: JSONObject.NULL)
            .put("confirmed", confirmed.wireValue).put("requested", pending.requested?.wireValue ?: JSONObject.NULL)
            .put("previewStyle", previewIndex?.let { MenuStyles[it].wireValue } ?: JSONObject.NULL)
            .put("pointerDown", drag.pointerDown).put("phase", phase)
            .put("armCount", drag.armCount).put("submitCount", submitCount).toString())
    }

    SideEffect { if (pending != reconciled) pending = reconciled }
    // A rejected callback need not cause a busy transition. Drop only an unacknowledged request
    // after a frame; an accepted save holds its target until success or the busy interval ends.
    LaunchedEffect(pending.requested) {
        if (pending.requested != null) {
            withFrameNanos { }
            pending = pending.afterDispatch(confirmed, saving)
        }
    }

    fun cancel(reason: String) {
        if (!drag.pointerDown && previewPosition == null) return
        drag.cancel(reason)
        previewPosition = null
        previewIndex = null
        publish("cancel", reason)
    }

    fun select(index: Int) {
        if (!attached || !window.isWindowFocused || saving || pending.requested != null
            || index == MenuStyles.indexOf(confirmed)) return
        pending = MenuStylePendingSelection(requested = MenuStyles[index])
        previewPosition = null
        previewIndex = null
        submitCount++
        publish("submit")
        submit(MenuStyles[index])
    }

    val callbacks by rememberUpdatedState(BottomBarPointerCallbacks(
        begin = { id, point ->
            (attached && window.isWindowFocused && !saving && pending.requested == null
                && drag.begin(id, point.x, point.y)).also {
                if (it) { gestureStyle = confirmed; publish("down") }
            }
        },
        arm = { id, point ->
            drag.arm(id, point.x, point.y).also {
                if (it) {
                    previewPosition = drag.position
                    previewIndex = drag.previewIndex
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    publish("arm")
                }
            }
        },
        move = { id, point ->
            val previous = drag.previewIndex
            val previousPhase = drag.phase
            if (drag.move(id, point.x, point.y)) {
                previewPosition = drag.position
                previewIndex = drag.previewIndex
                if (previous != drag.previewIndex || previousPhase != drag.phase) publish("candidate")
            }
        },
        release = { id, point ->
            val selection = drag.release(id, point.x, point.y, MenuStyles.indexOf(confirmed))
            previewPosition = null
            previewIndex = null
            if (selection != null) select(selection.index)
            publish("release")
        },
        cancel = ::cancel,
        finish = { drag.finish(); previewPosition = null; previewIndex = null; publish("finish") },
        valid = { attached && window.isWindowFocused && !saving && pending.requested == null && confirmed == gestureStyle
            && drag.phase != BottomBarDragState.Phase.CANCELLED },
    ))

    LaunchedEffect(menuStyle, isSaving, window.isWindowFocused, pending) {
        if (drag.pointerDown && (isSaving || !window.isWindowFocused || menuStyle != gestureStyle)) {
            cancel("selection_unavailable")
        }
        publish("confirmation_state")
    }
    LaunchedEffect(size, rtl, horizontalSlop, verticalSlop) {
        val held = drag.pointerDown
        if (drag.updateBounds(size.width.toFloat(), size.height.toFloat(), rtl,
                horizontalSlop, verticalSlop) && held) cancel("geometry")
    }
    DisposableEffect(Unit) {
        onDispose { attached = false; cancel("disposed") }
    }

    val position by animateFloatAsState(
        previewPosition ?: selectedIndex.toFloat(),
        folmeSpring(damping = 1f, response = 0.18f), label = "menu-style-position",
    )
    val palette = LocalGlassPalette.current
    val slotWidth = maxOf(56.dp, with(density) { 18.sp.toDp() + 20.dp })
    val visualHeight = maxOf(36.dp, with(density) { 18.sp.toDp() + 12.dp })
    val controlHeight = maxOf(48.dp, visualHeight + 12.dp)
    BoxWithConstraints(
        modifier = modifier.width(slotWidth * MenuStyles.size).height(controlHeight)
            .onSizeChanged {
                size = it
                val held = drag.pointerDown
                if (drag.updateBounds(it.width.toFloat(), it.height.toFloat(), rtl,
                        horizontalSlop, verticalSlop) && held) cancel("geometry")
            }
            .pointerInput(Unit) { detectBottomBarDrag { callbacks } },
    ) {
        val segmentWidth = maxWidth / MenuStyles.size
        Box(Modifier.align(Alignment.Center).fillMaxWidth().height(visualHeight)
            .clip(CircleShape).glassSurface(shape = CircleShape, tone = GlassTone.Chrome))
        Box(Modifier.align(AbsoluteAlignment.CenterLeft).width(segmentWidth).height(visualHeight)
            .graphicsLayer {
                translationX = (if (rtl) MenuStyles.lastIndex - position else position) * segmentWidth.toPx()
            }
            .padding(4.dp)
            .clip(CircleShape)
            .drawWithContent { position; drawContent() }
            .glassSurface(shape = CircleShape, tone = GlassTone.Selected))
        Row(Modifier.fillMaxSize().selectableGroup()) {
            MenuStyles.forEachIndexed { index, style ->
                val highlighted = if (previewPosition != null) previewIndex == index else selectedIndex == index
                val color = if (highlighted) palette.primary else palette.muted
                val interaction = remember { MutableInteractionSource() }
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .selectable(selected = selectedStyle == style, enabled = canSelect,
                            role = Role.RadioButton, interactionSource = interaction, indication = null,
                            onClick = { if (!drag.blocksClick) select(index) })
                        .semantics {
                            contentDescription = MenuStyleLabels[index]
                            if (reconciled.requested == style) stateDescription = "正在保存"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (style == MenuStyle.NATIVE) {
                        Text("关", color = color, fontSize = 14.sp, lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium)
                    } else MenuStyleIcon(style, color)
                }
            }
        }
    }
}

@Composable
private fun MenuStyleIcon(style: MenuStyle, color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val unit = size.minDimension / 24f
        val stroke = Stroke(1.5f * unit)
        if (style == MenuStyle.TRANSLUCENT) {
            drawRoundRect(color.copy(alpha = 0.15f), Offset(3f * unit, 3f * unit),
                Size(14f * unit, 14f * unit), CornerRadius(4f * unit))
            drawRoundRect(color, Offset(3f * unit, 3f * unit), Size(14f * unit, 14f * unit),
                CornerRadius(4f * unit), style = stroke)
            drawRoundRect(color.copy(alpha = 0.18f), Offset(7f * unit, 7f * unit),
                Size(14f * unit, 14f * unit), CornerRadius(4f * unit))
            drawRoundRect(color, Offset(7f * unit, 7f * unit), Size(14f * unit, 14f * unit),
                CornerRadius(4f * unit), style = stroke)
        } else {
            val pane = Path().apply {
                moveTo(12f * unit, 2.5f * unit)
                lineTo(21f * unit, 7f * unit); lineTo(21f * unit, 17f * unit)
                lineTo(12f * unit, 21.5f * unit); lineTo(3f * unit, 17f * unit)
                lineTo(3f * unit, 7f * unit); close()
            }
            drawPath(pane, color.copy(alpha = 0.13f))
            drawPath(pane, color, style = stroke)
            drawLine(color, Offset(3f * unit, 7f * unit), Offset(12f * unit, 12f * unit), 1.5f * unit)
            drawLine(color, Offset(21f * unit, 7f * unit), Offset(12f * unit, 12f * unit), 1.5f * unit)
            drawLine(color, Offset(12f * unit, 12f * unit), Offset(12f * unit, 21.5f * unit), 1.5f * unit)
        }
    }
}

/** Pure save acknowledgement: a busy interval never sends the visual target back to old storage. */
internal data class MenuStylePendingSelection(
    val requested: MenuStyle? = null,
    val observedSaving: Boolean = false,
) {
    fun reconcile(confirmed: MenuStyle, saving: Boolean): MenuStylePendingSelection = when {
        requested == null -> this
        requested == confirmed -> MenuStylePendingSelection()
        saving -> if (observedSaving) this else copy(observedSaving = true)
        observedSaving -> MenuStylePendingSelection()
        else -> this
    }

    fun afterDispatch(confirmed: MenuStyle, saving: Boolean): MenuStylePendingSelection {
        val next = reconcile(confirmed, saving)
        return if (next.requested != null && !saving && !next.observedSaving) MenuStylePendingSelection() else next
    }
}
