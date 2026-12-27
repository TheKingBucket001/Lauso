// Copyright 2025, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package bk.launcher.lauso.ui.glass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.absoluteValue

/**
 * Miuix 0.9.4 appearance with distinct successful-release and cancellation paths.
 *
 * Derived from commit 39c40f99844227b853f0049a0933b1f3ae6c00ba; see UPSTREAM.md.
 *
 * @param checked The checked state of the [GlassSwitchControl].
 * @param onCheckedChange The callback when a click or successful drag changes the state.
 * @param modifier The modifier applied to the control.
 * @param colors The enabled and disabled thumb and track colors.
 * @param enabled Whether the control is enabled.
 */
@Composable
internal fun GlassSwitchControl(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    colors: GlassSwitchColors,
    enabled: Boolean = true,
) {
    val currentOnCheckedChange by rememberUpdatedState(onCheckedChange)
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val density = LocalDensity.current.density
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()

    val hapticFeedback = LocalHapticFeedback.current
    val currentHapticFeedback by rememberUpdatedState(hapticFeedback)
    var hasVibrated by remember { mutableStateOf(false) }
    var hasVibratedOnce by remember { mutableStateOf(false) }
    var rawDragOffset by remember { mutableFloatStateOf(0f) }
    var currentDragInteraction by remember { mutableStateOf<DragInteraction.Start?>(null) }

    val capsuleShape = CircleShape
    val thumbOffsetSpringSpec = remember { spring<Dp>(dampingRatio = 0.7f, stiffness = 987f) }
    val thumbScaleSpringSpec = remember { spring<Float>(dampingRatio = 0.6f, stiffness = 987f) }

    var dragOffset by remember { mutableFloatStateOf(0f) }
    val thumbOffsetState = animateDpAsState(
        targetValue = (if (checked) 25.dp else 4.dp) + dragOffset.dp,
        animationSpec = thumbOffsetSpringSpec,
    )

    val thumbScaleState = animateFloatAsState(
        targetValue = if (!enabled) {
            1f
        } else if (isPressed || isDragged || isHovered) {
            1.127f
        } else {
            1f
        },
        animationSpec = thumbScaleSpringSpec,
    )

    val thumbColorState = animateColorAsState(
        if (checked) colors.checkedThumbColor(enabled) else colors.uncheckedThumbColor(enabled),
    )

    val backgroundColorState = animateColorAsState(
        if (checked) colors.checkedTrackColor(enabled) else colors.uncheckedTrackColor(enabled),
        animationSpec = spring(dampingRatio = 0.99f, stiffness = 438.6f),
    )

    val hasCallback = onCheckedChange != null
    val toggleableModifier = if (hasCallback) {
        remember(checked, enabled, interactionSource) {
            Modifier.toggleable(
                value = checked,
                onValueChange = { v ->
                    currentOnCheckedChange?.invoke(v)
                    currentHapticFeedback.performHapticFeedback(
                        if (v) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
                    )
                },
                enabled = enabled,
                role = Role.Switch,
                interactionSource = interactionSource,
            )
        }
    } else {
        Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
            if (!enabled) disabled()
        }
    }

    Box(
        modifier = modifier
            .wrapContentSize(Alignment.Center)
            .size(49.dp, 28.dp)
            .clip(capsuleShape)
            .drawBehind {
                drawRect(backgroundColorState.value)
            }
            .hoverable(
                interactionSource = interactionSource,
                enabled = enabled,
            )
            .then(toggleableModifier),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .align(Alignment.CenterStart)
                .offset {
                    IntOffset(thumbOffsetState.value.roundToPx(), 0)
                }
                .graphicsLayer {
                    scaleX = thumbScaleState.value
                    scaleY = thumbScaleState.value
                }
                .drawBehind {
                    drawCircle(color = thumbColorState.value)
                }
                .then(
                    if (enabled && hasCallback && windowFocused) {
                        Modifier.pointerInput(checked, enabled, hasCallback, windowFocused, density, rtl) {
                            fun finishDrag(commit: Boolean) {
                                val interaction = currentDragInteraction ?: return
                                currentDragInteraction = null
                                val offset = dragOffset
                                val vibratedOnce = hasVibratedOnce
                                dragOffset = 0f
                                rawDragOffset = 0f
                                hasVibrated = false
                                hasVibratedOnce = false
                                interactionSource.tryEmit(if (commit) DragInteraction.Stop(interaction)
                                    else DragInteraction.Cancel(interaction))
                                if (!commit) return
                                if (!vibratedOnce && offset.absoluteValue >= 1f) {
                                    currentHapticFeedback.performHapticFeedback(
                                        if ((checked && offset <= -11f) || (!checked && offset <= 10f))
                                            HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn,
                                    )
                                }
                                if (offset.absoluteValue > 21f / 2f) currentOnCheckedChange?.invoke(!checked)
                            }
                            try {
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        currentDragInteraction = DragInteraction.Start().also { interactionSource.tryEmit(it) }
                                        hasVibrated = true
                                        hasVibratedOnce = false
                                        rawDragOffset = 0f
                                    },
                                    onHorizontalDrag = { _, dragAmount ->
                                        // Preserve the current Miuix drag damping and visual travel.
                                        rawDragOffset += GlassSwitchDragMath.dampedDeltaDp(dragAmount, density, rtl)
                                        dragOffset = if (checked) rawDragOffset.coerceIn(-21f, 0f)
                                            else rawDragOffset.coerceIn(0f, 21f)
                                        if (dragOffset in -11f..-10f || dragOffset in 10f..11f) {
                                            hasVibratedOnce = false
                                        } else if (dragOffset in -20f..-1f || dragOffset in 1f..20f) {
                                            hasVibrated = false
                                        } else if (!hasVibrated) {
                                            if ((checked && dragOffset == -21f) || (!checked && dragOffset == 0f)) {
                                                currentHapticFeedback.performHapticFeedback(HapticFeedbackType.ToggleOff)
                                                hasVibrated = true
                                                hasVibratedOnce = true
                                            } else if ((checked && dragOffset == 0f) || (!checked && dragOffset == 21f)) {
                                                currentHapticFeedback.performHapticFeedback(HapticFeedbackType.ToggleOn)
                                                hasVibrated = true
                                                hasVibratedOnce = true
                                            }
                                        }
                                    },
                                    onDragEnd = { finishDrag(true) },
                                    onDragCancel = { finishDrag(false) },
                                )
                            } finally {
                                // Focus, checked/enabled, density/direction changes and detachment cancel this coroutine.
                                finishDrag(false)
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        )
    }
}

/** Local copy of the upstream value type, whose selection methods are module-internal. */
@Immutable
internal data class GlassSwitchColors(
    private val checkedThumbColor: Color,
    private val uncheckedThumbColor: Color,
    private val disabledCheckedThumbColor: Color,
    private val disabledUncheckedThumbColor: Color,
    private val checkedTrackColor: Color,
    private val uncheckedTrackColor: Color,
    private val disabledCheckedTrackColor: Color,
    private val disabledUncheckedTrackColor: Color,
) {
    @Stable
    fun checkedThumbColor(enabled: Boolean): Color = if (enabled) checkedThumbColor else disabledCheckedThumbColor

    @Stable
    fun uncheckedThumbColor(enabled: Boolean): Color = if (enabled) uncheckedThumbColor else disabledUncheckedThumbColor

    @Stable
    fun checkedTrackColor(enabled: Boolean): Color = if (enabled) checkedTrackColor else disabledCheckedTrackColor

    @Stable
    fun uncheckedTrackColor(enabled: Boolean): Color = if (enabled) uncheckedTrackColor else disabledUncheckedTrackColor
}
