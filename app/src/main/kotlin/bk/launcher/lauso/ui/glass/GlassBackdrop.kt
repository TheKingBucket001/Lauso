package bk.launcher.lauso.ui.glass

import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import bk.launcher.lauso.ControlGlassStyle

internal interface GlassInputObserver {
    fun onGlassInputChanged()
}

/**
 * A single explicit source. No screenshots, cross-window lookup, or persisted settings.
 * Mutations here are draw invalidations, not snapshot writes from inside a draw pass.
 */
internal class GlassBackdropState(val sharedBlur: Boolean = false) {
    internal var layer: GraphicsLayer? = null
        private set
    internal var coordinates: LayoutCoordinates? = null
        private set
    internal var view: View? = null
        private set
    internal var ready = false
        private set
    internal var revision = 0L
        private set
    private var source: GlassSourceNode? = null
    private val observers = LinkedHashSet<GlassInputObserver>()
    internal val hasConsumers get() = observers.isNotEmpty()
    internal val consumerCount get() = observers.size

    internal fun attach(node: GlassSourceNode) {
        check(source == null || source === node) { "A glass backdrop must have one source" }
        source = node
    }

    internal fun add(observer: GlassInputObserver) {
        val hadConsumers = hasConsumers
        observers.add(observer)
        source?.refreshDiagnosticState()
        if (!hadConsumers) source?.demandChanged()
    }

    internal fun remove(observer: GlassInputObserver) {
        observers.remove(observer)
        source?.refreshDiagnosticState()
        if (!hasConsumers) source?.demandChanged()
    }

    internal fun position(node: GlassSourceNode, value: LayoutCoordinates, owner: View) {
        if (source !== node) return
        coordinates = value
        view = owner
        node.refreshDiagnosticState()
        notifyConsumers()
    }

    internal fun publish(node: GlassSourceNode, value: GraphicsLayer) {
        if (source !== node) return
        layer = value
        ready = true
        revision++
        node.refreshDiagnosticState()
        notifyConsumers()
    }

    internal fun invalidate(node: GlassSourceNode, release: Boolean = false) {
        if (source !== node) return
        if (!ready && (!release || layer == null)) return
        // Content becoming dirty does not revoke the last successfully published frame.
        // Consumers may draw before this source's next record in the same display pass.
        // Only a real release makes the owned layer unavailable.
        if (release) {
            ready = false
            layer = null
        }
        node.refreshDiagnosticState()
        notifyConsumers()
    }

    internal fun detach(node: GlassSourceNode) {
        if (source !== node) return
        ready = false
        layer = null
        coordinates = null
        view = null
        source = null
        notifyConsumers()
    }

    internal fun contentChanged() {
        source?.contentChanged()
    }

    private fun notifyConsumers() {
        // Observers only invalidate or queue their own draw work; they never mutate this collection here.
        for (observer in observers) observer.onGlassInputChanged()
    }
}

internal fun Modifier.glassSource(
    state: GlassBackdropState,
    upstream: GlassBackdropState? = null,
): Modifier {
    require(state !== upstream) { "A glass source cannot sample itself" }
    // Isolate the source itself from sibling/consumer draw invalidations. Auto compositing keeps
    // this as a display-list boundary; it does not request another offscreen texture.
    return graphicsLayer() then GlassSourceElement(state, upstream)
}

private data class GlassSourceElement(val state: GlassBackdropState, val upstream: GlassBackdropState?) :
    ModifierNodeElement<GlassSourceNode>() {
    override fun create() = GlassSourceNode(state, upstream)
    override fun update(node: GlassSourceNode) = node.update(state, upstream)
    override fun InspectorInfo.inspectableProperties() { name = "glassSource" }
}

internal class GlassSourceNode(
    private var state: GlassBackdropState,
    private var upstream: GlassBackdropState? = null,
) :
    Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode,
    CompositionLocalConsumerModifierNode, ObserverModifierNode, GlassInputObserver {
    init { require(state !== upstream) { "A glass source cannot sample itself" } }
    override val shouldAutoInvalidate = false
    private var context: GraphicsContext? = null
    private var ownerView: View? = null
    private var focusObserver: ViewTreeObserver? = null
    private var focusListener: ViewTreeObserver.OnWindowFocusChangeListener? = null
    private var coordinates: LayoutCoordinates? = null
    private var lifecycle: Lifecycle? = null
    private var visible = false
    private var rawLayer: GraphicsLayer? = null
    private var blurredLayer: GraphicsLayer? = null
    private var blurDensity = Float.NaN
    private var recording = false
    private var failed = false
    private val refreshRequest = GlassRefreshRequest()
    private var observedUpstream: GlassBackdropState? = null
    private val contentInvalidation = GlassFrameInvalidation(
        postFrame = { ownerView?.postOnAnimation(it) },
        removeFrame = { ownerView?.removeCallbacks(it) },
        isActive = { canCapture() && ownerView?.hasWindowFocus() == true },
        invalidate = { invalidateDraw() },
    )
    private val upstreamInvalidation = GlassFrameInvalidation(
        postFrame = { ownerView?.postOnAnimation(it) },
        removeFrame = { ownerView?.removeCallbacks(it) },
        isActive = { canCapture() && ownerView?.hasWindowFocus() == true },
        invalidate = { upstreamChanged() },
    )
    private val lifecycleObserver = LifecycleEventObserver { _, _ ->
        val nextVisible = lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true
        if (visible != nextVisible) {
            visible = nextVisible
            if (visible) {
                bindWindowFocus()
            } else {
                unbindWindowFocus()
                releaseLayers(GlassSourceReason.Stopped)
            }
            observeUpstream()
            if (isAttached) requestSourceDraw()
        }
    }

    override fun onAttach() {
        failed = false
        state.attach(this)
        GlassSourceDiagnostics.attach(this, state.sharedBlur)
        bindEnvironment()
        refreshDiagnosticState()
    }

    override fun onObservedReadsChanged() = bindEnvironment()

    private fun bindEnvironment() {
        lateinit var nextContext: GraphicsContext
        lateinit var nextView: View
        lateinit var nextLifecycle: Lifecycle
        observeReads {
            nextContext = currentValueOf(LocalGraphicsContext)
            nextView = currentValueOf(LocalView)
            nextLifecycle = currentValueOf(LocalLifecycleOwner).lifecycle
        }
        val renderContextChanged = context !== nextContext || ownerView !== nextView
        if (!renderContextChanged && lifecycle === nextLifecycle) return
        lifecycle?.removeObserver(lifecycleObserver)
        unbindWindowFocus()
        // Release through the context that created the layers, before replacing that context.
        releaseLayers(GlassSourceReason.EnvironmentChanged)
        context = nextContext
        ownerView = nextView
        lifecycle = nextLifecycle
        visible = nextLifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (renderContextChanged) failed = false
        publishPosition()
        nextLifecycle.addObserver(lifecycleObserver)
        bindWindowFocus()
        observeUpstream()
        refreshDiagnosticState()
        requestSourceDraw()
    }

    private fun bindWindowFocus() {
        val view = ownerView ?: return
        if (!isAttached || !visible) return
        val observer = view.viewTreeObserver
        if (focusObserver === observer && focusListener != null) return
        unbindWindowFocus()
        if (!observer.isAlive) return
        val listener = object : ViewTreeObserver.OnWindowFocusChangeListener {
            override fun onWindowFocusChanged(hasFocus: Boolean) {
                if (focusListener !== this || ownerView !== view || !isAttached || !visible) return
                if (hasFocus) {
                    // Retry existing inputs only; receiving focus is not a new content version.
                    upstreamInvalidation.resume()
                    contentInvalidation.resume()
                } else {
                    contentInvalidation.cancel()
                    upstreamInvalidation.cancel()
                    refreshRequest.reset()
                }
            }
        }
        focusObserver = observer
        focusListener = listener
        observer.addOnWindowFocusChangeListener(listener)
    }

    private fun unbindWindowFocus() {
        val observer = focusObserver
        val listener = focusListener
        focusObserver = null
        focusListener = null
        contentInvalidation.cancel()
        upstreamInvalidation.cancel()
        refreshRequest.reset()
        if (listener != null) {
            // A detached View's old observer can have been merged into its current observer.
            val liveObserver = observer?.takeIf { it.isAlive }
                ?: ownerView?.viewTreeObserver?.takeIf { it.isAlive }
            liveObserver?.removeOnWindowFocusChangeListener(listener)
        }
    }

    fun update(next: GlassBackdropState, nextUpstream: GlassBackdropState?) {
        require(next !== nextUpstream) { "A glass source cannot sample itself" }
        if (state !== next || upstream !== nextUpstream) {
            contentInvalidation.cancel()
            refreshRequest.reset()
            upstreamInvalidation.cancel()
            observedUpstream?.remove(this)
            observedUpstream = null
        }
        if (state !== next) {
            releaseLayers(GlassSourceReason.SourceChanged)
            state.detach(this)
            state = next
            if (isAttached) {
                state.attach(this)
                publishPosition()
            }
        }
        upstream = nextUpstream
        refreshDiagnosticState()
        if (isAttached) observeUpstream()
        if (isAttached) requestSourceDraw()
    }

    fun demandChanged() {
        if (!isAttached) return
        if (!state.hasConsumers) releaseLayers(GlassSourceReason.NoConsumers)
        observeUpstream()
        requestSourceDraw()
    }

    private fun requestSourceDraw() {
        // Environment, lifecycle and demand changes also need a capture after first focus.
        if (canCapture()) contentChanged() else invalidateDraw()
    }

    private fun canCapture(): Boolean =
        isAttached && visible && !failed && ownerView != null && state.hasConsumers && Build.VERSION.SDK_INT >= 31

    private fun observeUpstream() {
        val next = upstream?.takeIf { canCapture() }
        if (observedUpstream === next) return
        observedUpstream?.remove(this)
        observedUpstream = next
        next?.add(this)
        if (next != null) upstreamInvalidation.request()
    }

    override fun onGlassInputChanged() {
        // The upstream source may publish while this source's enclosing display list is recording.
        // Its descendant Surface redraw does not cross our layer boundary, so request one explicit
        // source update after that pass. Publishing this source never feeds back into its upstream.
        upstreamInvalidation.request()
    }

    private fun upstreamChanged() {
        val inputVersion = upstreamInvalidation.version
        contentChanged()
        // The content queue now owns this work, even if focus is lost before it is drawn.
        upstreamInvalidation.consumed(inputVersion)
    }

    internal fun contentChanged() {
        if (!canCapture()) return
        // A content update can arrive while the enclosing display list is recording. Its
        // synchronous invalidation is then absorbed; keep one retry for an unconsumed input.
        contentInvalidation.request()
        if (refreshRequest.request(ownerView?.hasWindowFocus() == true)) {
            state.invalidate(this)
            // Coalesce synchronous requests while preserving the newest input generation.
            invalidateDraw()
        }
    }

    internal fun refreshDiagnosticState() {
        GlassSourceDiagnostics.status(this, state.sharedBlur, state.consumerCount, state.ready,
            state.coordinates?.isAttached == true, ownerView != null)
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
        publishPosition()
    }

    private fun publishPosition() {
        val current = coordinates?.takeIf { it.isAttached } ?: return
        ownerView?.let { state.position(this, current, it) }
    }

    override fun ContentDrawScope.draw() {
        val inputVersion = contentInvalidation.version
        val upstreamVersion = upstreamInvalidation.version
        refreshRequest.reset()
        val skip = when {
            failed -> GlassSourceReason.Failed
            recording -> GlassSourceReason.Reentrant
            !visible -> GlassSourceReason.Stopped
            !state.hasConsumers -> GlassSourceReason.NoConsumers
            Build.VERSION.SDK_INT < 31 -> GlassSourceReason.UnsupportedApi
            !drawContext.canvas.nativeCanvas.isHardwareAccelerated -> GlassSourceReason.SoftwareCanvas
            !GlassLayerBudget.permits(size.width, size.height) -> GlassSourceReason.SizeBudget
            context == null -> GlassSourceReason.NoContext
            else -> null
        }
        GlassSourceDiagnostics.draw(this@GlassSourceNode, skip ?: GlassSourceReason.Drawing)
        if (skip != null) {
            releaseLayers(skip)
            drawContent()
            return
        }
        if (ownerView?.hasWindowFocus() != true) {
            // Other UI work can still draw this subtree while STARTED but unfocused. Keep
            // the published layer and remember the missed capture without scheduling frames.
            contentInvalidation.request()
            drawContent()
            return
        }
        val graphics = context ?: return drawContent()
        recording = true
        var displayed = false
        try {
            val raw = rawLayer ?: graphics.createGraphicsLayer().also { rawLayer = it }
            raw.record(size = IntSize(size.width.toInt(), size.height.toInt())) {
                this@draw.drawContent()
            }
            drawLayer(raw)
            displayed = true
            val sample = if (state.sharedBlur) {
                val blurred = blurredLayer ?: graphics.createGraphicsLayer().also { blurredLayer = it }
                if (blurDensity != density) {
                    blurred.renderEffect = BlurEffect(ControlGlassStyle.SOURCE_BLUR_DP * density,
                        ControlGlassStyle.SOURCE_BLUR_DP * density, TileMode.Clamp)
                    blurDensity = density
                }
                blurred.record(size = IntSize(size.width.toInt(), size.height.toInt())) { drawLayer(raw) }
                blurred
            } else raw
            state.publish(this@GlassSourceNode, sample)
            GlassSourceDiagnostics.record(this@GlassSourceNode)
        } catch (error: RuntimeException) {
            rejectCapture(error)
            if (!displayed) drawContent()
        } catch (error: LinkageError) {
            rejectCapture(error)
            if (!displayed) drawContent()
        } finally {
            recording = false
            // A later input received inside drawContent still needs its single deferred retry.
            contentInvalidation.consumed(inputVersion)
            upstreamInvalidation.consumed(upstreamVersion)
        }
    }

    private fun rejectCapture(error: Throwable) {
        failed = true
        releaseLayers(GlassSourceReason.Failed, error.javaClass.name)
        observeUpstream()
    }

    private fun releaseLayers(reason: GlassSourceReason, errorClass: String? = null) {
        contentInvalidation.cancel()
        upstreamInvalidation.cancel()
        refreshRequest.reset()
        val releasedLayer = blurredLayer != null || rawLayer != null
        state.invalidate(this, release = true)
        blurredLayer?.let { context?.releaseGraphicsLayer(it) }
        rawLayer?.let { context?.releaseGraphicsLayer(it) }
        blurredLayer = null
        rawLayer = null
        blurDensity = Float.NaN
        GlassSourceDiagnostics.release(this, releasedLayer, reason, errorClass)
    }

    override fun onReset() {
        failed = false
        releaseLayers(GlassSourceReason.Reset)
        observeUpstream()
        requestSourceDraw()
    }

    override fun onDetach() {
        lifecycle?.removeObserver(lifecycleObserver)
        unbindWindowFocus()
        observedUpstream?.remove(this)
        observedUpstream = null
        releaseLayers(GlassSourceReason.Detached)
        state.detach(this)
        GlassSourceDiagnostics.detach(this)
        ownerView = null
        coordinates = null
        context = null
        lifecycle = null
        visible = false
    }
}

/** One deferred invalidation per input burst; already-consumed inputs never schedule another draw. */
internal class GlassFrameInvalidation(
    private val postFrame: (Runnable) -> Unit,
    private val removeFrame: (Runnable) -> Unit,
    private val isActive: () -> Boolean,
    private val invalidate: () -> Unit,
) {
    internal var version = 0L
        private set
    private var consumedVersion = 0L
    private var pending: Runnable? = null

    internal fun request() {
        version++
        resume()
    }

    /** Requeue an unconsumed input after focus returns, without manufacturing a new input. */
    internal fun resume() {
        if (!isActive() || consumedVersion == version || pending != null) return
        val callback = object : Runnable {
            override fun run() {
                if (pending !== this) return
                pending = null
                if (isActive() && consumedVersion != version) invalidate()
            }
        }
        pending = callback
        postFrame(callback)
    }

    internal fun consumed(inputVersion: Long) {
        consumedVersion = inputVersion
        if (consumedVersion == version) cancel()
    }

    internal fun cancel() {
        val callback = pending
        pending = null
        if (callback != null) removeFrame(callback)
    }
}

/** Nominal RGBA budget: 32 MiB per surface, 64 MiB for raw + shared blur.
 * Driver, intermediate-effect and HDR allocations can exceed this estimate. */
internal object GlassLayerBudget {
    private const val MaxDimension = 8192f
    private const val MaxPixels = 8L * 1024L * 1024L

    internal fun permits(width: Float, height: Float): Boolean =
        width.isFinite() && height.isFinite() && width >= 1f && height >= 1f &&
            width <= MaxDimension && height <= MaxDimension &&
            width.toDouble() * height.toDouble() <= MaxPixels
}

/** One pending source-layer update at a time; inactive/unsupported sources do no work. */
internal class GlassRefreshRequest {
    private var pending = false

    internal fun request(active: Boolean): Boolean {
        if (!active || pending) return false
        pending = true
        return true
    }

    internal fun reset() { pending = false }
}

/** Reads only the actual source subtree's state, with offscreen pages excluded. */
internal class GlassSourceReads(
    private val isVisible: () -> Boolean,
    private val readState: () -> Unit,
) {
    internal var visible = false
        private set

    internal fun observe(): Boolean {
        val wasVisible = visible
        visible = isVisible()
        if (visible) readState()
        return wasVisible || visible
    }
}

/** Detects actual source-relative geometry, including non-snapshot layer translations. */
internal class GlassSourceTransform {
    private val previous = FloatArray(16)
    private var previousSize = IntSize.Zero
    private var positioned = false

    internal fun changed(transform: Matrix, size: IntSize): Boolean {
        if (!transform.values.all { it.isFinite() }) return false
        if (positioned && size == previousSize && transform.values.contentEquals(previous)) return false
        transform.values.copyInto(previous)
        previousSize = size
        positioned = true
        return true
    }

    internal fun reset() { positioned = false }
}

/** Explicit live inputs. A sibling such as the navigation control is never observed. */
internal fun Modifier.glassSourceUpdates(
    state: GlassBackdropState,
    isVisible: () -> Boolean = { true },
    readState: () -> Unit,
): Modifier = this then GlassSourceUpdatesElement(state, isVisible, readState)

private data class GlassSourceUpdatesElement(
    val state: GlassBackdropState,
    val isVisible: () -> Boolean,
    val readState: () -> Unit,
) : ModifierNodeElement<GlassSourceUpdatesNode>() {
    override fun create() = GlassSourceUpdatesNode(state, isVisible, readState)
    override fun update(node: GlassSourceUpdatesNode) = node.update(state, isVisible, readState)
    override fun InspectorInfo.inspectableProperties() { name = "glassSourceUpdates" }
}

private class GlassSourceUpdatesNode(
    private var state: GlassBackdropState,
    isVisible: () -> Boolean,
    readState: () -> Unit,
) : Modifier.Node(), ObserverModifierNode, GlobalPositionAwareModifierNode {
    override val shouldAutoInvalidate = false
    private var reads = GlassSourceReads(isVisible, readState)
    private val transform = Matrix()
    private val geometry = GlassSourceTransform()

    override fun onAttach() = observeInput()

    override fun onObservedReadsChanged() = observeInput()

    private fun observeInput() {
        var changed = false
        observeReads { changed = reads.observe() }
        if (changed) state.contentChanged()
    }

    fun update(next: GlassBackdropState, isVisible: () -> Boolean, readState: () -> Unit) {
        if (isAttached && reads.visible) state.contentChanged()
        state = next
        reads = GlassSourceReads(isVisible, readState)
        geometry.reset()
        if (isAttached) observeInput()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val source = state.coordinates ?: return
        if (!reads.visible || !coordinates.isAttached || !source.isAttached) return
        transform.reset()
        coordinates.transformFrom(source, transform)
        if (geometry.changed(transform, coordinates.size)) {
            // Overscroll is a plain Float applied in placeWithLayer, not snapshot state. Observe
            // its real relative transform, including every rounded-pixel spring displacement.
            state.contentChanged()
        }
    }

    override fun onReset() { geometry.reset() }

    override fun onDetach() {
        if (reads.visible) state.contentChanged()
        geometry.reset()
    }
}
