package dev.atv.launcher.ui.theme

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import dev.atv.launcher.R

/** Inter is the closest freely licensed relative of Apple's San Francisco. */
@OptIn(ExperimentalTextApi::class)
val Inter = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
        Font(
            R.font.inter,
            weight = weight,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight.weight),
                FontVariation.Setting("opsz", 28f),
            ),
        )
    },
)

fun textStyle(
    size: Float,
    weight: FontWeight = FontWeight.Medium,
    color: Color = Color.White,
    align: TextAlign = TextAlign.Start,
    shadow: Boolean = false,
    lineHeight: Float = size * 1.22f,
) = TextStyle(
    fontFamily = Inter,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    fontWeight = weight,
    color = color,
    textAlign = align,
    letterSpacing = (if (size >= 48f) -0.018f * size else -0.008f * size).sp,
    shadow = if (shadow) Shadow(Color.Black.copy(alpha = 0.45f), blurRadius = 18f) else null,
)

@Composable
fun Label(
    text: String,
    size: Float,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Medium,
    color: Color = LocalPalette.current.text,
    align: TextAlign = TextAlign.Start,
    maxLines: Int = 1,
    shadow: Boolean = false,
) = BasicText(
    text = text,
    modifier = modifier,
    style = textStyle(size, weight, color, align, shadow),
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
)

@Immutable
class Palette(val dark: Boolean) {
    val text = if (dark) Color.White else Color(0xFF111114)
    val secondary = if (dark) Color(0x99FFFFFF) else Color(0x99000000)
    val glassTint = if (dark) Color(0x66242428) else Color(0x70F2F2F7)
    val panelTint = if (dark) Color(0xA6222226) else Color(0xB8F2F2F7)
    val panelSolid = if (dark) Color(0xF22A2A2E) else Color(0xF5EDEDF2)
    val rowFill = if (dark) Color(0x1FFFFFFF) else Color(0x14000000)
    val focusFill = if (dark) Color.White else Color.White
    val focusText = Color(0xFF111114)
    val scrim = if (dark) Color.Black else Color(0xFFDFE3EA)
    val page = if (dark) listOf(Color(0xFF2B2C31), Color(0xFF0E0E11)) else listOf(Color(0xFFF4F5F8), Color(0xFFD3D7DF))
    val destructive = Color(0xFFFF453A)
}

val LocalPalette = staticCompositionLocalOf { Palette(true) }

/**
 * Lays everything out on Apple's 1920-point television canvas: inside, 1.dp is one tvOS point on
 * any panel, so measurements taken from tvOS can be used verbatim.
 */
@Composable
fun TvTheme(dark: Boolean, content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val width = LocalResources.current.displayMetrics.widthPixels
    val density = remember(configuration, width) { Density(width / 1920f, 1f) }
    val palette = remember(dark) { Palette(dark) }
    CompositionLocalProvider(LocalDensity provides density, LocalPalette provides palette, content = content)
}

/** Every animation in the launcher uses one of these, so all of it moves with one hand. */
object Motion {
    /** Icons pop up quickly with a hint of overshoot and settle back without any. */
    val focusIn: AnimationSpec<Float> = spring(dampingRatio = 0.70f, stiffness = 420f)
    val focusOut: AnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 280f)
    val press: AnimationSpec<Float> = spring(dampingRatio = 0.65f, stiffness = 900f)
    val tilt: AnimationSpec<Float> = spring(dampingRatio = 0.42f, stiffness = 170f)

    /** The page glides between Top Shelf and grid. */
    val scroll: AnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 150f, visibilityThreshold = 0.0005f)
    val reorder: AnimationSpec<Float> = spring(dampingRatio = 0.80f, stiffness = 260f)
    val overlayIn: AnimationSpec<Float> = spring(dampingRatio = 0.80f, stiffness = 340f)
    val overlayOut: AnimationSpec<Float> = tween(190, easing = CubicBezierEasing(0.4f, 0f, 1f, 1f))
    val artwork: AnimationSpec<Float> = tween(420, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f))
    val zoom: AnimationSpec<Float> = tween(430, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
    val zoomBack: AnimationSpec<Float> = spring(dampingRatio = 0.92f, stiffness = 210f)
    val quick: AnimationSpec<Float> = tween(140)
}

fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
