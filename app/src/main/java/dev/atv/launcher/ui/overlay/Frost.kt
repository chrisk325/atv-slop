package dev.atv.launcher.ui.overlay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import dev.atv.launcher.ui.glass.GlassMode
import dev.atv.launcher.ui.glass.LocalGlassMode
import dev.atv.launcher.ui.home.HomeState
import dev.atv.launcher.ui.theme.LocalPalette

/**
 * Frosted glass over the entire Home Screen, fading in with [amount]. Nothing behind it moves while
 * it is open, so the blur is rendered once and then composited as a texture. Without live effects,
 * the already blurred [wallpaper] covers everything instead.
 */
@Composable
internal fun Frost(backdrop: Backdrop?, wallpaper: ImageBitmap?, dim: Float, amount: () -> Float) {
    val scrim = LocalPalette.current.scrim
    val frost = if (backdrop != null && LocalGlassMode.current != GlassMode.Performance) {
        Modifier
            .graphicsLayer { alpha = amount().coerceIn(0f, 1f) }
            .drawPlainBackdrop(
                backdrop = backdrop,
                shape = { RectangleShape },
                effects = { blur(56.dp.toPx()) },
                onDrawSurface = { drawRect(scrim, alpha = dim) },
            )
    } else {
        Modifier.drawBehind {
            val a = amount().coerceIn(0f, 1f)
            if (wallpaper != null) {
                drawImage(wallpaper, dstSize = IntSize(size.width.toInt(), size.height.toInt()), alpha = a)
            }
            drawRect(scrim, alpha = a * if (wallpaper != null) dim else maxOf(dim, 0.8f))
        }
    }
    Box(Modifier.fillMaxSize().then(frost))
}

/** The blurred artwork Home is showing right now. */
@Composable
internal fun rememberWallpaper(home: HomeState): ImageBitmap? = remember(home) {
    val art = home.graph.art
    val shown = home.shelfItem?.artUri?.let(art::cachedArt) ?: home.shelfId?.let { art.cachedArt("brand:$it") }
    (shown ?: home.graph.defaultArt)?.wallpaper
}
