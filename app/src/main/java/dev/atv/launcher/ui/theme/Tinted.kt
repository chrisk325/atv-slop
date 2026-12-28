package dev.atv.launcher.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Text whose colour is read while drawing, so focus can fade it without recomposition. */
@Composable
fun TintLabel(
    text: String,
    size: Float,
    color: ColorProducer,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Medium,
    align: TextAlign = TextAlign.Start,
    maxLines: Int = 1,
) = BasicText(
    text = text,
    modifier = modifier,
    style = textStyle(size, weight, align = align),
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
    color = color,
)

/** An icon whose tint is read while drawing. */
@Composable
fun TintIcon(@DrawableRes icon: Int, tint: ColorProducer, modifier: Modifier) {
    val painter = painterResource(icon)
    Spacer(
        modifier.drawBehind {
            with(painter) { draw(size, colorFilter = ColorFilter.tint(tint())) }
        },
    )
}

/** 0 to 1 as something gains focus. Read it only while drawing. */
@Composable
fun focusAsState(focused: Boolean): State<Float> =
    animateFloatAsState(if (focused) 1f else 0f, if (focused) Motion.focusIn else Motion.focusOut)

/**
 * The soft shadow under a focused row or button: a few translucent rounded rectangles instead of a
 * blur, because it has to be drawn on every frame of the focus animation.
 */
fun DrawScope.focusShadow(radius: Float, alpha: Float) {
    if (alpha <= 0.01f) return
    val step = 4.dp.toPx()
    val drop = 8.dp.toPx()
    for (i in 1..SHADOW_LAYERS) {
        val spread = step * i - drop
        val corner = (radius + spread).coerceAtLeast(0f)
        drawRoundRect(
            color = Color.Black,
            topLeft = Offset(-spread, drop - spread),
            size = Size(size.width + spread * 2, size.height + spread * 2),
            cornerRadius = CornerRadius(corner),
            // Fading out towards the outside hides the edge of the last layer on light pages.
            alpha = (0.07f * (1f - i / (SHADOW_LAYERS + 1f)) * alpha).coerceIn(0f, 1f),
        )
    }
}

private const val SHADOW_LAYERS = 8
