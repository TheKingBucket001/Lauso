// Copyright 2025, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Local adaptation of compose-miuix-ui/miuix v0.9.4.
// Commit: 39c40f99844227b853f0049a0933b1f3ae6c00ba; upstream blob: 620c0eb208e4dd33a9223ec700e37e6d0ac37489
// Local changes cover takeover, release ownership and conversion to visible-pixel velocity.

package bk.launcher.lauso.scroll

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScrollModifierNode
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.util.fastAny
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sign

/**
 * @see overScrollOutOfBound
 */
@Stable
fun Modifier.overScrollVertical(
    nestedScrollToParent: Boolean = true,
    isEnabled: () -> Boolean = { true },
    trace: ScrollTraceSink? = null,
    traceName: String = "overscroll",
): Modifier = overScrollOutOfBound(
    isVertical = true,
    nestedScrollToParent = nestedScrollToParent,
    isEnabled = isEnabled,
    trace = trace,
    traceName = traceName,
)

/**
 * @see overScrollOutOfBound
 */
@Stable
fun Modifier.overScrollHorizontal(
    nestedScrollToParent: Boolean = true,
    isEnabled: () -> Boolean = { true },
): Modifier = overScrollOutOfBound(
    isVertical = false,
    nestedScrollToParent = nestedScrollToParent,
    isEnabled = isEnabled,
)

/**
 * Overscroll effect when scrolling to the boundary.
 *
 * The effect engages only during a press or pan gesture session (touch drag; trackpad pan on
 * Android). Mouse wheel and keyboard scrolling pass through untouched, as does desktop/macOS
 * trackpad scrolling (delivered as wheel events).
 *
 * @param isVertical Whether the overscroll effect is vertical or horizontal.
 * @param nestedScrollToParent Whether to dispatch nested scroll events to parent. Pass-through
 * deltas (non-gesture sources such as mouse wheel, and while pull-to-refresh is active) are
 * forwarded to ancestors regardless of this flag.
 * @param isEnabled Whether the overscroll effect is enabled.
 */
@Stable
fun Modifier.overScrollOutOfBound(
    isVertical: Boolean = true,
    nestedScrollToParent: Boolean = true,
    isEnabled: () -> Boolean = { true },
    trace: ScrollTraceSink? = null,
    traceName: String = "overscroll",
): Modifier {
    if (!isEnabled()) return this

    return this
        .clipToBounds()
        .then(
            OverscrollElement(
                isVertical = isVertical,
                nestedScrollToParent = nestedScrollToParent,
                trace = trace,
                traceName = traceName,
            ),
        )
}

private data class OverscrollElement(
    val isVertical: Boolean,
    val nestedScrollToParent: Boolean,
    val trace: ScrollTraceSink?,
    val traceName: String,
) : ModifierNodeElement<OverscrollNode>() {
    override fun create(): OverscrollNode = OverscrollNode(
        isVertical = isVertical,
        nestedScrollToParent = nestedScrollToParent,
        trace = trace,
        traceName = traceName,
    )

    override fun update(node: OverscrollNode) {
        node.update(
            isVertical = isVertical,
            nestedScrollToParent = nestedScrollToParent,
            trace = trace,
            traceName = traceName,
        )
        node.invalidatePlacement()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "overScrollOutOfBound"
        properties["isVertical"] = isVertical
        properties["nestedScrollToParent"] = nestedScrollToParent
    }
}

private class OverscrollNode(
    var isVertical: Boolean,
    var nestedScrollToParent: Boolean,
    trace: ScrollTraceSink?,
    traceName: String,
) : DelegatingNode(),
    CompositionLocalConsumerModifierNode,
    LayoutModifierNode,
    NestedScrollConnection {
    private val windowInfo: WindowInfo
        get() = currentValueOf(LocalWindowInfo)

    private val overScrollState: OverScrollState
        get() = currentValueOf(LocalOverScrollState)

    private val pullToRefreshState: PullToRefreshState?
        get() = currentValueOf(LocalPullToRefreshState)

    private val dispatcher = NestedScrollDispatcher()
    private val motion = SpringMotion({ offset }, { offset = it }, {
        if (abs(offset) <= offsetThreshold) resetState()
    }, frameTimeNanos = {
        if (isAttached) currentValueOf(LocalSpringTimeSource)?.invoke() else null
    }).also { it.trace = trace; it.component = traceName }
    private val release = ReleaseOwnership()
    private var fallbackJob: Job? = null
    private val offsetThreshold = 1f

    // Track press/pan sessions, including custom mouse drags. Wheel-only input must not
    // accumulate overscroll because it may never dispatch a fling to settle the offset.
    private var gestureActive = false

    init {
        delegate(
            SuspendingPointerInputModifierNode {
                // One continuous scope receives every event until this node is cancelled.
                // Compose lint does not recognize the ModifierNode factory as a safe owner.
                @Suppress("ReturnFromAwaitPointerEventScope")
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val active = when (event.type) {
                            PointerEventType.PanStart, PointerEventType.PanMove -> true
                            PointerEventType.PanEnd -> false
                            PointerEventType.Scroll -> gestureActive
                            else -> event.changes.fastAny { it.pressed }
                        }
                        if (!gestureActive && active) {
                            // Freeze at the visible position before touch slop or a nested delta.
                            release.down()
                            fallbackJob?.cancel()
                            syncRawAccumulationFromOffset()
                            motion.cancel("pointer_down")
                        } else if (gestureActive && !active) {
                            release.up()
                            val owner = release.generation
                            // Give the child's pre-fling a chance to claim this release first.
                            fallbackJob = coroutineScope.launch {
                                yield()
                                if (release.current(owner) && !release.hasPre(owner)
                                    && !motion.isRunning && abs(offset) > offsetThreshold) {
                                    startSpringAnimation(reason = "release_without_fling")
                                }
                            }
                        }
                        gestureActive = active
                    }
                }
            },
        )
        delegate(nestedScrollModifierNode(this, dispatcher))
    }

    private var lastPlacedOffset = 0f
    var offset = 0f
        private set(value) {
            if (field != value) {
                field = value
                if (isAttached) overScrollState.isOverScrollActive = abs(value) > offsetThreshold
                // Placement rounds to pixels, so invalidate only when the rounded offset changes.
                val rounded = round(value)
                if (rounded != lastPlacedOffset) {
                    lastPlacedOffset = rounded
                    if (isAttached) invalidatePlacement()
                }
            }
        }

    private var rawTouchAccumulation = 0f
    private var scrollRange: Float = 0f

    override fun onAttach() {
        super.onAttach()
        updateScrollRange()
    }

    override fun onDetach() {
        gestureActive = false
        release.down()
        fallbackJob?.cancel()
        motion.cancel("detached")
        resetState()
        super.onDetach()
    }

    fun update(
        isVertical: Boolean,
        nestedScrollToParent: Boolean,
        trace: ScrollTraceSink?,
        traceName: String,
    ) {
        var rangeChanged = false
        if (this.isVertical != isVertical) {
            rangeChanged = true
        }

        this.isVertical = isVertical
        this.nestedScrollToParent = nestedScrollToParent
        motion.trace = trace
        motion.component = traceName

        if (rangeChanged && isAttached) {
            updateScrollRange()
        }
    }

    private fun updateScrollRange() {
        // WindowInfo is a stable object whose size can change without replacing its identity.
        val size = windowInfo.containerSize
        scrollRange = (if (isVertical) size.height else size.width).coerceAtLeast(0).toFloat()
    }

    private fun resetState() {
        offset = 0f
        rawTouchAccumulation = 0f
        if (isAttached) {
            overScrollState.isOverScrollActive = false
        }
    }

    private fun startSpringAnimation(initialVelocity: Float = 0f, reason: String = "release") {
        if (abs(offset) <= offsetThreshold && initialVelocity == 0f) {
            resetState()
            return
        }

        motion.start(coroutineScope, initialVelocity, reason)
    }

    private fun shouldBypassForPullToRefresh(): Boolean = pullToRefreshState != null && pullToRefreshState?.refreshState != RefreshState.Idle && isVertical

    private fun applyDrag(delta: Float) {
        if (delta == 0f || scrollRange <= 0f) return
        // A spring may travel beyond the finger-damping domain. Preserve that
        // visible position until release or reverse input instead of clamping it.
        val maxDragOffset = SpringMath.obtainDampingDistance(1f, scrollRange)
        if (abs(offset) >= maxDragOffset && sign(delta) == sign(offset)) return
        rawTouchAccumulation += delta
        rawTouchAccumulation = rawTouchAccumulation.coerceIn(-scrollRange, scrollRange)
        val normalized = min(abs(rawTouchAccumulation) / scrollRange, 1.0f)
        val dampedDist = SpringMath.obtainDampingDistance(normalized, scrollRange)
        offset = sign(rawTouchAccumulation) * dampedDist
    }

    /** Invert the damping curve when a drag takes over a spring. */
    private fun syncRawAccumulationFromOffset() {
        rawTouchAccumulation = sign(offset) * SpringMath.obtainTouchDistance(offset, scrollRange)
    }

    /** Release stale overscroll once the child can scroll again, preserving the next fling. */
    private fun unwindStaleOffset(consumedDelta: Float) {
        if (abs(offset) <= offsetThreshold || consumedDelta == 0f) return
        if (rawTouchAccumulation == 0f) syncRawAccumulationFromOffset()
        if (sign(consumedDelta) != sign(rawTouchAccumulation)) return
        val returned = DragConsumption.release(offset, -consumedDelta)
        offset = returned.position
        syncRawAccumulationFromOffset()
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        updateScrollRange()
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                if (isVertical) {
                    translationY = round(offset)
                } else {
                    translationX = round(offset)
                }
                clip = true
            }
        }
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!isAttached) return Offset.Zero
        val isActive = abs(offset) > offsetThreshold
        if (overScrollState.isOverScrollActive != isActive) {
            overScrollState.isOverScrollActive = isActive
        }

        if (shouldBypassForPullToRefresh() || source != NestedScrollSource.UserInput || !gestureActive) {
            return dispatcher.dispatchPreScroll(available, source)
        }

        val parentConsumed = if (nestedScrollToParent) {
            dispatcher.dispatchPreScroll(available, source)
        } else {
            Offset.Zero
        }

        val realAvailable = available - parentConsumed
        val delta = if (isVertical) realAvailable.y else realAvailable.x
        if (delta == 0f) return parentConsumed

        // Resync raw accumulation when a drag takes over a running spring.
        if (motion.isRunning) syncRawAccumulationFromOffset()
        motion.cancel("drag_pre")

        if (abs(offset) <= offsetThreshold || sign(delta) == sign(offset)) {
            return parentConsumed
        }

        val returned = DragConsumption.release(offset, delta)
        offset = returned.position
        syncRawAccumulationFromOffset()
        return parentConsumed + if (isVertical) {
            Offset(0f, returned.consumed)
        } else {
            Offset(returned.consumed, 0f)
        }
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (!isAttached) return Offset.Zero
        val isActive = abs(offset) > offsetThreshold
        if (overScrollState.isOverScrollActive != isActive) {
            overScrollState.isOverScrollActive = isActive
        }

        if (shouldBypassForPullToRefresh() || source != NestedScrollSource.UserInput || !gestureActive) {
            // A running spring settles to zero on its own; only reclaim when it was interrupted.
            if (!motion.isRunning) {
                unwindStaleOffset(if (isVertical) consumed.y else consumed.x)
            }
            return dispatcher.dispatchPostScroll(consumed, available, source)
        }

        val parentConsumed = if (nestedScrollToParent) {
            dispatcher.dispatchPostScroll(consumed, available, source)
        } else {
            Offset.Zero
        }

        val realAvailable = available - parentConsumed
        val delta = if (isVertical) realAvailable.y else realAvailable.x
        val consumedDelta = if (isVertical) consumed.y else consumed.x
        if (delta == 0f && consumedDelta == 0f) return parentConsumed
        if (motion.isRunning) syncRawAccumulationFromOffset()
        motion.cancel("drag_post")
        unwindStaleOffset(consumedDelta)

        applyDrag(delta)
        return if (isVertical) Offset(parentConsumed.x, available.y) else Offset(available.x, parentConsumed.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!isAttached) return Velocity.Zero
        val owner = release.beginPre() ?: return Velocity.Zero
        fallbackJob?.cancel()
        val isActive = abs(offset) > offsetThreshold
        if (overScrollState.isOverScrollActive != isActive) {
            overScrollState.isOverScrollActive = isActive
        }

        if (shouldBypassForPullToRefresh() && !overScrollState.isOverScrollActive) {
            return dispatcher.dispatchPreFling(available)
        }

        val parentConsumed = if (nestedScrollToParent) {
            dispatcher.dispatchPreFling(available)
        } else {
            Velocity.Zero
        }
        if (!release.current(owner)) return parentConsumed
        motion.cancel("pre_fling")

        val realAvailable = available - parentConsumed
        val velocity = if (isVertical) realAvailable.y else realAvailable.x

        if (abs(offset) > offsetThreshold) {
            // Nested consumption stays in the incoming coordinate system. The spring
            // owns visible pixels, so outward drag momentum crosses the damping curve once.
            val allocated = FlingTransfer.pre(offset, velocity)
            val springVelocity = SpringMath.dampedDragVelocity(offset, allocated, scrollRange)
            startSpringAnimation(springVelocity, "pre_fling")
            release.preStarted(owner)
            return parentConsumed + if (isVertical) Velocity(0f, allocated) else Velocity(allocated, 0f)
        }

        return parentConsumed
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (!isAttached) return Velocity.Zero
        val owner = release.beginPost() ?: return Velocity.Zero
        val isActive = abs(offset) > offsetThreshold
        if (overScrollState.isOverScrollActive != isActive) {
            overScrollState.isOverScrollActive = isActive
        }

        if (shouldBypassForPullToRefresh() && !overScrollState.isOverScrollActive) {
            val parent = dispatcher.dispatchPostFling(consumed, available)
            release.finish(owner)
            return parent
        }

        val parentConsumed = if (nestedScrollToParent) {
            dispatcher.dispatchPostFling(consumed, available)
        } else {
            Velocity.Zero
        }
        if (!release.current(owner)) return parentConsumed

        val realAvailable = available - parentConsumed
        // Dampen the velocity transferred to the overscroll spring.
        val velocity = FlingTransfer.post(if (isVertical) realAvailable.y else realAvailable.x)
        when (release.postAction(owner, velocity, motion.isRunning)) {
            ReleaseOwnership.PostAction.TRANSFER -> {
            // A nonzero residual is new momentum from the child. Preserve the existing
            // pre-fling motion and add only this allocated remainder once.
            val carried = if (release.hasPreSpring(owner)) motion.velocity else 0f
            startSpringAnimation(carried + velocity, "post_fling_remaining")
            }
            ReleaseOwnership.PostAction.SETTLE -> {
            // The common pre(v)->post(0) case must not cancel/restart the owned spring.
            startSpringAnimation(reason = "post_fling_settle")
            }
            ReleaseOwnership.PostAction.PRESERVE, ReleaseOwnership.PostAction.IGNORE -> Unit
        }
        release.finish(owner)

        return parentConsumed + if (isVertical) Velocity(0f, velocity) else Velocity(velocity, 0f)
    }
}

/**
 * Tracks whether overscroll is active.
 */
class OverScrollState {
    var isOverScrollActive by mutableStateOf(false)
        internal set
}

/**
 * Shared overscroll state for scroll and pull-to-refresh coordination.
 */
val LocalOverScrollState = compositionLocalOf { OverScrollState() }

