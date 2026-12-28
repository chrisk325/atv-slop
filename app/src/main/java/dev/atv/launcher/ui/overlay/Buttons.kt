package dev.atv.launcher.ui.overlay

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.textStyle

/** The palette's red, deepened so that it stays legible on a white focused row. */
private val RedOnWhite = Color(0xFFDB2B21)

private val FocusShadow = Shadow(radius = 26.dp, color = Color.Black, offset = DpOffset(0.dp, 12.dp), alpha = 0.34f)

/** Follows [on] between 0 and 1, slightly past 1 when arriving. Read it only while drawing. */
@Composable
internal fun highlight(on: Boolean): State<Float> =
    animateFloatAsState(if (on) 1f else 0f, if (on) Motion.focusIn else Motion.quick, label = "highlight")

/** Text colour of something that turns white as [focus] goes from 0 to 1. */
@Composable
internal fun focusColor(focus: State<Float>, destructive: Boolean = false): () -> Color {
    val palette = LocalPalette.current
    val idle = if (destructive) palette.destructive else palette.text
    val focused = if (destructive) RedOnWhite else palette.focusText
    return { lerp(idle, focused, focus.value.coerceIn(0f, 1f)) }
}

/** Air mice and touch screens: pointing at something focuses it, tapping selects it. */
@Composable
internal fun Modifier.pointer(onPoint: () -> Unit, onHold: (() -> Unit)? = null, onTap: () -> Unit): Modifier {
    val point by rememberUpdatedState(onPoint)
    val hold by rememberUpdatedState(onHold)
    val tap by rememberUpdatedState(onTap)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) if (awaitPointerEvent().type == PointerEventType.Enter) point()
        }
    }.pointerInput(onHold != null) {
        detectTapGestures(
            onLongPress = if (onHold == null) null else { _ -> point(); hold?.invoke() },
            onTap = { point(); tap() },
        )
    }
}

/** One of the white line icons in a colour that can change every frame without recomposing. */
@Composable
internal fun TintIcon(@DrawableRes icon: Int, size: Dp, modifier: Modifier = Modifier, color: () -> Color) {
    val painter = painterResource(icon)
    Spacer(
        modifier.size(size).drawBehind {
            val area = this.size
            with(painter) { draw(area, colorFilter = ColorFilter.tint(color())) }
        },
    )
}

/** A capsule that turns solid white, grows a little and lifts off the screen while [focused]. */
@Composable
internal fun GlassButton(
    label: String,
    focused: Boolean,
    pressed: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    height: Dp = 72.dp,
) {
    val palette = LocalPalette.current
    val focus = highlight(focused)
    val press = highlight(focused && pressed)
    val color = focusColor(focus, destructive)
    Box(
        modifier
            .height(height)
            .pointer(onPoint = onFocus, onTap = onClick)
            .graphicsLayer {
                val scale = 1f + 0.05f * focus.value - 0.05f * press.value
                scaleX = scale
                scaleY = scale
            },
        contentAlignment = Alignment.Center,
    ) {
        Spacer(
            Modifier.matchParentSize()
                .graphicsLayer { alpha = focus.value.coerceIn(0f, 1f) }
                .dropShadow(CircleShape, FocusShadow),
        )
        Row(
            Modifier.matchParentSize()
                .drawBehind {
                    val radius = CornerRadius(size.height / 2)
                    val f = focus.value.coerceIn(0f, 1f)
                    if (f < 1f) drawRoundRect(palette.rowFill, cornerRadius = radius)
                    if (f > 0f) drawRoundRect(palette.focusFill, cornerRadius = radius, alpha = f)
                }
                .padding(horizontal = 32.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                text = label,
                style = textStyle(30f, FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = color,
            )
        }
    }
}
