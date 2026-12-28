package dev.atv.launcher.ui.glass

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import dev.atv.launcher.data.GlassQuality
import dev.atv.launcher.ui.theme.LocalPalette

/** What the device can actually render. */
enum class GlassMode {
    /** Blur plus edge refraction and moving highlights (Android 13+). */
    Liquid,

    /** Blur without refraction (Android 12). */
    Frosted,

    /** No live effects at all: pre-blurred artwork and translucent fills. */
    Performance;

    companion object {
        fun resolve(context: Context, wanted: GlassQuality, automaticCap: Int): GlassMode {
            val best = when {
                Build.VERSION.SDK_INT >= 33 -> Liquid
                Build.VERSION.SDK_INT >= 31 -> Frosted
                else -> Performance
            }
            val target = when (wanted) {
                GlassQuality.Liquid -> Liquid
                GlassQuality.Frosted -> Frosted
                GlassQuality.Performance -> Performance
                GlassQuality.Automatic -> {
                    val lowRam = context.getSystemService(ActivityManager::class.java).isLowRamDevice
                    if (lowRam) Performance else entries[automaticCap.coerceIn(0, 2)]
                }
            }
            return if (target.ordinal < best.ordinal) best else target
        }
    }
}

val LocalGlassMode = staticCompositionLocalOf { GlassMode.Performance }

private val RimBrush = Brush.linearGradient(
    0f to Color.White.copy(alpha = 0.42f),
    0.35f to Color.White.copy(alpha = 0.10f),
    0.65f to Color.White.copy(alpha = 0.06f),
    1f to Color.White.copy(alpha = 0.26f),
    start = Offset.Zero,
    end = Offset.Infinite,
)

private val EdgeHighlight: () -> Highlight? = { Highlight(width = 1.25f.dp, blurRadius = 0.6f.dp, alpha = 0.9f) }
private val NoShadow: (() -> Shadow?)? = null
private val PanelShadow: () -> Shadow? = { Shadow(radius = 48.dp, color = Color.Black.copy(alpha = 0.28f)) }

/**
 * Glass over the Top Shelf artwork (dock, clock). [backdrop] draws the already blurred artwork, so
 * even full Liquid Glass only pays for the refraction pass, and nothing at all while it is still.
 */
@Composable
fun Modifier.artGlass(backdrop: Backdrop, radius: Dp, drawArt: DrawScope.() -> Unit): Modifier {
    val tint = LocalPalette.current.glassTint
    val shape = RoundedCornerShape(radius)
    return if (LocalGlassMode.current == GlassMode.Liquid) {
        drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = { lens(refractionHeight = minOf(radius.toPx(), 34.dp.toPx()), refractionAmount = 52.dp.toPx()) },
            highlight = EdgeHighlight,
            shadow = NoShadow,
            onDrawSurface = { drawRect(tint) },
        )
    } else {
        clip(shape)
            .drawBehind {
                drawArt()
                drawRect(tint)
            }
            .border(1.5f.dp, RimBrush, shape)
    }
}

/** Glass panels that float over the live Home Screen: menus, Control Center, alerts. */
@Composable
fun Modifier.panelGlass(backdrop: Backdrop?, radius: Dp, blurRadius: Dp = 34.dp, shadow: Boolean = true): Modifier {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(radius)
    val mode = LocalGlassMode.current
    if (backdrop == null || mode == GlassMode.Performance) {
        return clip(shape).background(palette.panelSolid).border(1.5f.dp, RimBrush, shape)
    }
    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(blurRadius.toPx())
            if (mode == GlassMode.Liquid) {
                lens(refractionHeight = 22.dp.toPx(), refractionAmount = 40.dp.toPx(), depthEffect = true)
            }
        },
        highlight = EdgeHighlight,
        shadow = if (shadow) PanelShadow else NoShadow,
        onDrawSurface = { drawRect(palette.panelTint) },
    )
}

@Composable
@ReadOnlyComposable
fun rimBrush(): Brush = RimBrush
