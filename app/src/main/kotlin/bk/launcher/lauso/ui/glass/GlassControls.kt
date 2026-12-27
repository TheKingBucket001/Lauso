package bk.launcher.lauso.ui.glass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.FloatingActionButtonDefaults
import top.yukonga.miuix.kmp.basic.IconButtonDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.squircle.addSquircleRect
import top.yukonga.miuix.kmp.squircle.isSquircleEnabled

/** Reuses Miuix's own outline, including its rounded fallback on older Android versions. */
private data class ControlShape(val radius: Dp, val squircle: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(Path().apply {
            addSquircleRect(size.width, size.height, with(density) { radius.toPx() },
                squircleEnabled = squircle)
        })
}

@Composable
private fun rememberControlShape(radius: Dp): Shape {
    val squircle = isSquircleEnabled()
    return remember(radius, squircle) { ControlShape(radius, squircle) }
}

@Composable
internal fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    GlassPressableSurface(
        onClick = onClick,
        modifier = modifier.size(IconButtonDefaults.MinWidth),
        enabled = enabled,
        shape = CircleShape,
        minWidth = IconButtonDefaults.MinWidth,
        minHeight = IconButtonDefaults.MinHeight,
        content = content,
    )
}

/** The fixed Surface owns input; only its child layer moves with the press spring. */
@Composable
private fun GlassPressableSurface(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    minWidth: Dp,
    minHeight: Dp,
    shadowElevation: Dp = 0.dp,
    tone: GlassTone = GlassTone.Control,
    contentColor: Color? = null,
    propagateContentMinConstraints: Boolean = false,
    disabledAlpha: Float = 0.5f,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressed = enabled && isPressed
    val pressProgress by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = spring(
            dampingRatio = if (pressed) 0.9f else 0.7f,
            stiffness = if (pressed) 1100f else 650f,
        ),
        label = "glass-control-press",
    )
    val colors = LocalGlassPalette.current
    val shadowModifier = if (shadowElevation > 0.dp) {
        val elevation = shadowElevation
        Modifier.graphicsLayer {
            // Match Compose shadow's layer properties without reading animation in composition.
            this.shadowElevation = (elevation * (1f - 0.7f * pressProgress.coerceIn(0f, 1f))).toPx()
            this.shape = shape
            clip = false
            ambientShadowColor = Color.Black.copy(alpha = 0.06f)
            spotShadowColor = Color.Black.copy(alpha = 0.12f)
        }
    } else Modifier
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier.alpha(if (enabled) 1f else disabledAlpha)
            .semantics { role = Role.Button }
            // Keep the shadow outside the sampled material; Surface itself stays unelevated.
            .then(shadowModifier),
        shape = shape,
        color = Color.Transparent,
        contentColor = contentColor ?: colors.ink,
        shadowElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier.defaultMinSize(minWidth = minWidth, minHeight = minHeight)
                .graphicsLayer {
                    val progress = pressProgress.coerceIn(-0.15f, 1f)
                    scaleX = 1f - 0.06f * progress
                    scaleY = 1f - 0.06f * progress
                    translationY = 0.6.dp.toPx() * progress
                }
                .glassSurface(shape = shape, tone = tone),
            contentAlignment = Alignment.Center,
            propagateMinConstraints = propagateContentMinConstraints,
        ) {
            content()
        }
    }
}

@Composable
internal fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Boolean = true,
    stable: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LocalGlassPalette.current
    val shape = rememberControlShape(ButtonDefaults.CornerRadius)
    GlassPressableSurface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = shape,
        minWidth = ButtonDefaults.MinWidth,
        minHeight = ButtonDefaults.MinHeight,
        tone = if (stable) GlassTone.Stable else if (accent) GlassTone.Accent else GlassTone.Control,
        contentColor = if (enabled) colors.ink else colors.muted.copy(alpha = 0.65f),
        propagateContentMinConstraints = true,
        disabledAlpha = 1f,
    ) {
        Row(
            modifier = Modifier.padding(ButtonDefaults.InsideMargin),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
internal fun GlassTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Boolean = false,
    stable: Boolean = false,
    destructive: Boolean = false,
) {
    val colors = LocalGlassPalette.current
    val shape = rememberControlShape(ButtonDefaults.CornerRadius)
    TextButton(
        text = text,
        onClick = onClick,
        modifier = modifier.glassSurface(shape = shape,
            tone = if (stable) GlassTone.Stable else if (accent) GlassTone.Accent else GlassTone.Control),
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            color = Color.Transparent,
            disabledColor = Color.Transparent,
            textColor = if (destructive) colors.danger else colors.ink,
            disabledTextColor = colors.muted.copy(alpha = 0.65f),
        ),
    )
}

@Composable
internal fun GlassFloatingActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    GlassPressableSurface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = CircleShape,
        minWidth = FloatingActionButtonDefaults.MinWidth,
        minHeight = FloatingActionButtonDefaults.MinHeight,
        shadowElevation = FloatingActionButtonDefaults.ShadowElevation,
        content = content,
    )
}

@Composable
internal fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalGlassPalette.current
    GlassSwitchControl(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier.glassSurface(shape = CircleShape,
            tone = if (checked && enabled) GlassTone.Accent else GlassTone.Control),
        enabled = enabled,
        colors = GlassSwitchColors(
            checkedThumbColor = if (colors.dark) colors.ink else colors.primary,
            uncheckedThumbColor = colors.muted.copy(alpha = 0.7f),
            disabledCheckedThumbColor = colors.muted.copy(alpha = 0.55f),
            disabledUncheckedThumbColor = colors.muted.copy(alpha = 0.38f),
            checkedTrackColor = colors.primary.copy(alpha = 0.1f),
            uncheckedTrackColor = Color.Transparent,
            disabledCheckedTrackColor = colors.muted.copy(alpha = 0.08f),
            disabledUncheckedTrackColor = Color.Transparent,
        ),
    )
}
