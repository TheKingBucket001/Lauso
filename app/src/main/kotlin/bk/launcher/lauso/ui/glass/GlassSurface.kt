package bk.launcher.lauso.ui.glass

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import bk.launcher.lauso.ControlGlassStyle
import bk.launcher.lauso.GlassLensShader
import kotlin.math.ceil

internal val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdropState?> { null }

internal enum class GlassTone { Content, Input, Control, Accent, Chrome, Selected, Notice, Stable, Background }

/** One stationary light field for all pages; nothing here runs an animation or a timer. */
@Composable
internal fun GlassScene(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val background = remember { GlassBackdropState(sharedBlur = true) }
    val colors = LocalGlassPalette.current
    Box(modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().glassSource(background).drawWithCache {
            val cool = Brush.radialGradient(
                listOf(colors.coolLight.copy(alpha = ControlGlassStyle.coolAlpha(colors.dark)), colors.coolLight.copy(alpha = 0f)),
                center = Offset(size.width * ControlGlassStyle.COOL_X, size.height * ControlGlassStyle.COOL_Y),
                radius = size.maxDimension * ControlGlassStyle.COOL_RADIUS,
            )
            val warm = Brush.radialGradient(
                listOf(colors.warmLight.copy(alpha = ControlGlassStyle.warmAlpha(colors.dark)), colors.warmLight.copy(alpha = 0f)),
                center = Offset(size.width * ControlGlassStyle.WARM_X, size.height * ControlGlassStyle.WARM_Y),
                radius = size.maxDimension * ControlGlassStyle.WARM_RADIUS,
            )
            val rose = Brush.radialGradient(
                listOf(colors.roseLight.copy(alpha = ControlGlassStyle.roseAlpha(colors.dark)), colors.roseLight.copy(alpha = 0f)),
                center = Offset(size.width * ControlGlassStyle.ROSE_X, size.height * ControlGlassStyle.ROSE_Y),
                radius = size.maxDimension * ControlGlassStyle.ROSE_RADIUS,
            )
            val light = Brush.linearGradient(
                listOf(colors.rim.copy(alpha = ControlGlassStyle.sceneLightAlpha(colors.dark)), colors.rim.copy(alpha = 0f)),
                start = Offset.Zero, end = Offset(size.width, size.height * 0.8f),
            )
            onDrawBehind {
                drawRect(colors.background)
                drawRect(cool)
                drawRect(warm)
                drawRect(rose)
                drawRect(light)
            }
        })
        CompositionLocalProvider(LocalGlassBackdrop provides background) { content() }
    }
}

@Composable
internal fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    tone: GlassTone = GlassTone.Content,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    Column(modifier.clip(shape).glassSurface(shape = shape, tone = tone), content = content)
}

/** Only Chrome/Selected take a live source; other materials use the stationary scene under sharp content. */
@Composable
internal fun Modifier.glassSurface(
    backdrop: GlassBackdropState? = LocalGlassBackdrop.current,
    shape: Shape = RoundedCornerShape(20.dp),
    tone: GlassTone = GlassTone.Content,
): Modifier {
    val scene = LocalGlassBackdrop.current
    val source = when (tone) {
        GlassTone.Stable -> null
        GlassTone.Chrome, GlassTone.Selected -> backdrop
        else -> scene
    }
    val underlay = if (tone == GlassTone.Chrome || tone == GlassTone.Selected) scene else null
    return this then GlassSurfaceElement(source, underlay, shape, tone, LocalGlassPalette.current)
}

private data class GlassSurfaceElement(
    val backdrop: GlassBackdropState?, val underlay: GlassBackdropState?,
    val shape: Shape, val tone: GlassTone, val palette: GlassPalette,
) : ModifierNodeElement<GlassSurfaceNode>() {
    override fun create() = GlassSurfaceNode(backdrop, underlay, shape, tone, palette)
    override fun update(node: GlassSurfaceNode) = node.update(backdrop, underlay, shape, tone, palette)
    override fun InspectorInfo.inspectableProperties() { name = "glassSurface"; properties["tone"] = tone }
}

private class GlassSurfaceNode(
    private var backdrop: GlassBackdropState?,
    private var underlay: GlassBackdropState?,
    private var shape: Shape,
    private var tone: GlassTone,
    private var palette: GlassPalette,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode,
    CompositionLocalConsumerModifierNode, ObserverModifierNode, GlassInputObserver {
    override val shouldAutoInvalidate = false
    private var context: GraphicsContext? = null
    private var view: View? = null
    private var lifecycle: Lifecycle? = null
    private var visible = false
    private var coordinates: LayoutCoordinates? = null
    private var sample: GraphicsLayer? = null
    private var sampleRevision = -1L
    private val sourceTransform = Matrix()
    private val underlayTransform = Matrix()
    private val recordedTransform = FloatArray(16)
    private var sampleDirty = true
    private var sizeKey = Size.Unspecified
    private var densityKey = Float.NaN
    private var directionKey: LayoutDirection? = null
    private var path = Path()
    private var edgePath = Path()
    private var innerPath = Path()
    private var stroke = Stroke(1f)
    private var rim: Brush = Brush.verticalGradient(listOf(Color.White, Color.Transparent))
    private var light: Brush = rim
    private var innerShade: Brush = rim
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null
    private var padding = 0
    private var renderFailed = false
    private val inputInvalidation = GlassFrameInvalidation(
        postFrame = { view?.postOnAnimation(it) },
        removeFrame = { view?.removeCallbacks(it) },
        isActive = { isAttached && visible && view != null &&
            (backdrop != null || underlay != null) && Build.VERSION.SDK_INT >= 31 },
        invalidate = { invalidateDraw() },
    )
    private val lifecycleObserver = LifecycleEventObserver { _, _ ->
        val nextVisible = lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true
        if (visible != nextVisible) {
            visible = nextVisible
            if (!visible) {
                inputInvalidation.cancel()
                releaseSample()
            } else if (isAttached) {
                onGlassInputChanged()
            }
        }
    }

    override fun onAttach() {
        renderFailed = false
        bindEnvironment()
        subscribeInputs()
    }

    private fun subscribeInputs() {
        backdrop?.add(this)
        if (underlay !== backdrop) underlay?.add(this)
    }

    private fun unsubscribeInputs() {
        backdrop?.remove(this)
        if (underlay !== backdrop) underlay?.remove(this)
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
        val renderContextChanged = context !== nextContext || view !== nextView
        if (!renderContextChanged && lifecycle === nextLifecycle) return
        lifecycle?.removeObserver(lifecycleObserver)
        inputInvalidation.cancel()
        // Never release an old layer through a replacement GraphicsContext.
        releaseSample()
        context = nextContext
        view = nextView
        lifecycle = nextLifecycle
        visible = nextLifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (renderContextChanged) renderFailed = false
        nextLifecycle.addObserver(lifecycleObserver)
        invalidateDraw()
    }

    fun update(nextBackdrop: GlassBackdropState?, nextUnderlay: GlassBackdropState?,
               nextShape: Shape, nextTone: GlassTone, nextPalette: GlassPalette) {
        if (nextBackdrop !== backdrop || nextUnderlay !== underlay) {
            inputInvalidation.cancel()
            if (isAttached) unsubscribeInputs()
            releaseSample()
            backdrop = nextBackdrop
            underlay = nextUnderlay
            if (isAttached) subscribeInputs()
        }
        if (shape != nextShape || tone != nextTone || palette != nextPalette) sizeKey = Size.Unspecified
        shape = nextShape
        tone = nextTone
        palette = nextPalette
        sampleDirty = true
        if (isAttached) invalidateDraw()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
        invalidateDraw()
    }

    override fun onGlassInputChanged() {
        if (backdrop?.layer == null) releaseSample()
        if (isAttached && visible) invalidateDraw()
        // A synchronous invalidate can be absorbed by an enclosing dirty layer's current record.
        // Retry only if this exact input has not been consumed when the next frame starts.
        inputInvalidation.request()
    }

    private fun ContentDrawScope.updateGeometry() {
        if (sizeKey == size && densityKey == density && directionKey == layoutDirection) return
        sizeKey = size
        densityKey = density
        directionKey = layoutDirection
        val outline = shape.createOutline(size, layoutDirection, this)
        path = Path().apply {
            when (outline) {
                is Outline.Rectangle -> addRect(outline.rect)
                is Outline.Rounded -> addRoundRect(outline.roundRect)
                is Outline.Generic -> addPath(outline.path)
            }
        }
        fun insetPath(inset: Float): Path {
            val inner = shape.createOutline(Size((size.width - inset * 2f).coerceAtLeast(0f),
                (size.height - inset * 2f).coerceAtLeast(0f)),
                layoutDirection, this@updateGeometry)
            return Path().apply {
                when (inner) {
                    is Outline.Rectangle -> addRect(inner.rect.translate(Offset(inset, inset)))
                    is Outline.Rounded -> addPath(Path().apply { addRoundRect(inner.roundRect) }, Offset(inset, inset))
                    is Outline.Generic -> addPath(inner.path, Offset(inset, inset))
                }
            }
        }
        val live = tone == GlassTone.Chrome || tone == GlassTone.Selected
        val edge = (if (live) 1.6.dp else ControlGlassStyle.EDGE_WIDTH_DP.dp).toPx().coerceAtMost(size.minDimension / 4f)
        edgePath = Path().apply {
            addPath(path)
            addPath(insetPath(edge))
            fillType = PathFillType.EvenOdd
        }
        innerPath = Path().apply {
            addPath(insetPath(edge))
            val innerWidth = (if (live) 2.4.dp else ControlGlassStyle.INNER_WIDTH_DP.dp).toPx()
            addPath(insetPath((edge + innerWidth).coerceAtMost(size.minDimension / 3f)))
            fillType = PathFillType.EvenOdd
        }
        stroke = Stroke(ControlGlassStyle.RIM_WIDTH_DP.dp.toPx())
        rim = Brush.linearGradient(
            ControlGlassStyle.rimStop(0) to palette.rim.copy(alpha = ControlGlassStyle.rimAlpha(palette.dark, 0)),
            ControlGlassStyle.rimStop(1) to palette.rim.copy(alpha = ControlGlassStyle.rimAlpha(palette.dark, 1)),
            ControlGlassStyle.rimStop(2) to palette.ambient.copy(alpha = ControlGlassStyle.rimAlpha(palette.dark, 2)),
            ControlGlassStyle.rimStop(3) to palette.rim.copy(alpha = ControlGlassStyle.rimAlpha(palette.dark, 3)),
            ControlGlassStyle.rimStop(4) to palette.rim.copy(alpha = ControlGlassStyle.rimAlpha(palette.dark, 4)),
            end = Offset(size.width, size.height),
        )
        light = Brush.verticalGradient(
            listOf(palette.rim.copy(alpha = ControlGlassStyle.innerLightAlpha(palette.dark)), palette.rim.copy(alpha = 0f)),
            endY = ControlGlassStyle.LIGHT_HEIGHT_DP.dp.toPx().coerceAtMost(size.height),
        )
        innerShade = Brush.verticalGradient(
            0f to palette.ambient.copy(alpha = 0f),
            0.64f to palette.ambient.copy(alpha = 0f),
            1f to palette.ambient.copy(alpha = if (live) {
                if (palette.dark) 0.26f else 0.10f
            } else {
                ControlGlassStyle.innerShadeAlpha(palette.dark)
            }),
            endY = size.height,
        )
        padding = if (live) ceil(24.dp.toPx()).toInt() else 0
        effect = if (live && Build.VERSION.SDK_INT >= 31) {
            val radius = (if (tone == GlassTone.Selected) 1.8.dp else 4.2.dp).toPx()
            val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            val platformEffect = if (Build.VERSION.SDK_INT >= 33 && outline !is Outline.Generic) {
                val radii = if (outline is Outline.Rounded) floatArrayOf(
                    outline.roundRect.topLeftCornerRadius.x, outline.roundRect.topRightCornerRadius.x,
                    outline.roundRect.bottomRightCornerRadius.x, outline.roundRect.bottomLeftCornerRadius.x,
                ) else FloatArray(4)
                ChromeOptics.create(blur, size, padding.toFloat(), density, radii, tone == GlassTone.Selected)
            } else blur
            platformEffect.asComposeRenderEffect()
        } else null
        sample?.renderEffect = effect
        sampleDirty = true
    }

    private fun tintAlpha(): Float = when (tone) {
        GlassTone.Content -> if (palette.dark) 0.30f else 0.22f
        GlassTone.Input -> if (palette.dark) 0.28f else 0.20f
        GlassTone.Control -> ControlGlassStyle.tintAlpha(palette.dark)
        GlassTone.Accent -> if (palette.dark) 0.24f else 0.18f
        GlassTone.Chrome -> if (palette.dark) 0.20f else 0.12f
        GlassTone.Selected -> if (palette.dark) 0.22f else 0.16f
        GlassTone.Notice -> if (palette.dark) 0.34f else 0.26f
        GlassTone.Stable -> 1f
        GlassTone.Background -> 0f
    }

    private fun tintColor(): Color = when (tone) {
        GlassTone.Accent -> palette.primary
        GlassTone.Selected -> palette.selected
        else -> palette.surface
    }

    private fun fallbackColor(): Color = when (tone) {
        GlassTone.Background -> palette.background
        GlassTone.Accent, GlassTone.Selected -> palette.selected
        else -> palette.surface
    }

    override fun ContentDrawScope.draw() {
        if (size.minDimension <= 0f) return drawContent()
        val inputVersion = inputInvalidation.version
        try {
            drawMaterial()
        } catch (_: RuntimeException) {
            rejectEffect()
            drawRect(fallbackColor())
        } catch (_: LinkageError) {
            rejectEffect()
            drawRect(fallbackColor())
        }
        inputInvalidation.consumed(inputVersion)
        drawContent()
    }

    private fun ContentDrawScope.drawMaterial() {
        updateGeometry()
        val input = backdrop
        val source = input?.layer
        val local = coordinates
        val sourceCoordinates = input?.coordinates
        val live = tone == GlassTone.Chrome || tone == GlassTone.Selected
        val sceneInput = underlay
        val scene = sceneInput?.layer
        val sceneCoordinates = sceneInput?.coordinates
        val withinBudget = GlassLayerBudget.permits(size.width + padding * 2f, size.height + padding * 2f)
        if (!withinBudget) releaseSample()
        val valid = withinBudget && !renderFailed && Build.VERSION.SDK_INT >= 31 && input?.ready == true && source != null && !source.isReleased &&
            input.view === view && local?.isAttached == true && sourceCoordinates?.isAttached == true &&
            drawContext.canvas.nativeCanvas.isHardwareAccelerated
        sourceTransform.reset()
        if (valid) local.transformFrom(sourceCoordinates, sourceTransform)
        val drawable = valid && sourceTransform.values.all { it.isFinite() }
        val sceneValid = live && withinBudget && !renderFailed && Build.VERSION.SDK_INT >= 31 &&
            sceneInput?.ready == true && scene != null && !scene.isReleased &&
            sceneInput.view === view && local?.isAttached == true && sceneCoordinates?.isAttached == true &&
            drawContext.canvas.nativeCanvas.isHardwareAccelerated
        underlayTransform.reset()
        if (sceneValid) local.transformFrom(sceneCoordinates, underlayTransform)
        val sceneDrawable = sceneValid && underlayTransform.values.all { it.isFinite() }
        clipPath(path) {
            // Every page remains opaque even while its source is invalid or partly outside bounds.
            if (tone == GlassTone.Background) drawRect(palette.background)
            if (sceneDrawable) {
                // Reuse the shared static scene directly; only the live sample owns a local blur layer.
                withTransform({ transform(underlayTransform) }) { drawLayer(scene) }
            }
            if (drawable) {
                if (live) {
                    val sampled = sample ?: context!!.createGraphicsLayer().also {
                        sample = it
                        it.renderEffect = effect
                    }
                    if (sampleDirty || sampleRevision != input.revision ||
                        !sourceTransform.values.contentEquals(recordedTransform)) {
                        sampled.record(size = IntSize(size.width.toInt() + padding * 2, size.height.toInt() + padding * 2)) {
                            translate(padding.toFloat(), padding.toFloat()) {
                                withTransform({ transform(sourceTransform) }) { drawLayer(source) }
                            }
                        }
                        sampleRevision = input.revision
                        sourceTransform.values.copyInto(recordedTransform)
                        sampleDirty = false
                    }
                    // A reused layer must restore full opacity if its static underlay is unavailable.
                    sampled.alpha = if (sceneDrawable) {
                        if (tone == GlassTone.Selected) 0.34f else ControlGlassStyle.DESKTOP_MIX_ALPHA
                    } else 1f
                    translate(-padding.toFloat(), -padding.toFloat()) { drawLayer(sampled) }
                } else {
                    // All cards sample the same already-softened static scene, without per-card blur targets.
                    withTransform({ transform(sourceTransform) }) { drawLayer(source) }
                    if (tone != GlassTone.Background) {
                        clipPath(edgePath) {
                            translate(ControlGlassStyle.EDGE_SHIFT_X_DP * density, ControlGlassStyle.EDGE_SHIFT_Y_DP * density) {
                                withTransform({ transform(sourceTransform) }) { drawLayer(source) }
                            }
                        }
                    }
                }
            }
            if (drawable || sceneDrawable) {
                drawRect(tintColor().copy(alpha = tintAlpha()))
            } else {
                // Unplaced, stopped, unsupported, cross-window, and freshly-invalidated sources are readable.
                drawRect(fallbackColor())
            }
            if (tone != GlassTone.Background) {
                drawPath(innerPath, light)
                drawPath(innerPath, innerShade)
            }
        }
        if (tone != GlassTone.Background) drawPath(path, rim, style = stroke)
    }

    private fun rejectEffect() {
        renderFailed = true
        releaseSample()
    }

    private fun releaseSample() {
        sample?.let { context?.releaseGraphicsLayer(it) }
        sample = null
        sampleRevision = -1L
        recordedTransform.fill(0f)
        sampleDirty = true
    }

    override fun onReset() {
        inputInvalidation.cancel()
        coordinates = null
        renderFailed = false
        releaseSample()
        invalidateDraw()
    }

    override fun onDetach() {
        lifecycle?.removeObserver(lifecycleObserver)
        inputInvalidation.cancel()
        unsubscribeInputs()
        releaseSample()
        coordinates = null
        view = null
        context = null
        lifecycle = null
        visible = false
    }
}

@RequiresApi(33)
private object ChromeOptics {
    // Only the two small live navigation surfaces use this lens. Static cards use cached paths.

    fun create(blur: RenderEffect, size: Size, inset: Float, density: Float,
               cornerRadii: FloatArray, selected: Boolean): RenderEffect = try {
        val shader = RuntimeShader(GlassLensShader.SOURCE).apply {
            setFloatUniform("extent", size.width, size.height)
            setFloatUniform("inset", inset)
            setFloatUniform("cornerRadii", cornerRadii)
            setFloatUniform("bevel", minOf((if (selected) 10f else 12f) * density, size.minDimension * 0.46f))
            setFloatUniform("refractAmount", (if (selected) 8f else 10f) * density)
            setFloatUniform("dispersion", if (selected) 0.12f else 0.16f)
        }
        RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"), blur)
    } catch (_: RuntimeException) {
        // A shader/compiler rejection must not remove the readable blur/tint path.
        blur
    } catch (_: LinkageError) {
        // A shader/compiler rejection must not remove the readable blur/tint path.
        blur
    }
}
