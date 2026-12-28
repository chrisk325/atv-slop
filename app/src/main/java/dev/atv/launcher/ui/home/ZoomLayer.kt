package dev.atv.launcher.ui.home

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import dev.atv.launcher.data.TileArt
import dev.atv.launcher.ui.theme.lerp

/** The app's icon growing into its launch screen, and shrinking back when Home returns. */
@Composable
internal fun ZoomLayer(state: HomeState) {
    val zoom = state.zoom ?: return
    val art = state.graph.tile(zoom.id).value
    // Opening from the Home Screen starts exactly on top of the focused icon. Otherwise nothing at
    // all may be there: the dock is out of sight, or the folder has closed in the meantime.
    val overIcon = remember(zoom) { state.isFocused(zoom.id) }
    val painter = remember(zoom, art) { ZoomPainter(zoom, art, overIcon) }
    Spacer(Modifier.fillMaxSize().drawBehind { painter.draw(this, zoom.progress.value.coerceIn(0f, 1f)) })
}

private class ZoomPainter(private val zoom: LaunchZoom, private val art: TileArt?, private val overIcon: Boolean) {
    private val matrix = Matrix()
    private val shader = art?.let {
        BitmapShader(it.base.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val launchColor = lerp(Color(art?.color ?: 0xFF3A3A3C.toInt()), Color.Black, 0.5f)

    fun draw(scope: DrawScope, p: Float) = with(scope) {
        if (p <= 0f) return@with
        val from = zoom.from
        val left = lerp(from.left * density, 0f, p)
        val top = lerp(from.top * density, 0f, p)
        val w = lerp(from.right * density, size.width, p) - left
        val h = lerp(from.bottom * density, size.height, p) - top
        val radius = zoom.corner * h / from.height * (1f - p)

        val appear = if (overIcon) 1f else (p / 0.08f).coerceAtMost(1f)
        val melt = smooth(0.40f, 0.94f, p)

        if (p < 1f) drawRect(Color.Black, alpha = 0.45f * p)
        if (art != null && shader != null && melt < 1f) {
            // The base has its corners baked in: grow it a little so they stay outside the shape.
            val grow = 1f + 0.15f * p
            val scale = maxOf(w / art.base.width, h / art.base.height) * grow
            matrix.setScale(scale, scale)
            matrix.postTranslate(left + (w - art.base.width * scale) / 2f, top + (h - art.base.height * scale) / 2f)
            shader.setLocalMatrix(matrix)
            paint.shader = shader
            paint.alpha = (appear * 255f).toInt()
            drawContext.canvas.nativeCanvas.drawRoundRect(left, top, left + w, top + h, radius, radius, paint)
        }
        val fill = if (art == null) appear else melt
        if (fill > 0f) {
            drawRoundRect(
                color = lerp(launchColor, LaunchBlack, smooth(0.70f, 1f, p)),
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(radius),
                alpha = fill,
            )
        }
        val glyph = art?.glyph
        val glyphAlpha = appear * (1f - smooth(0.80f, 1f, p))
        if (glyph != null && glyphAlpha > 0f) {
            val scale = lerp(from.height * density, size.height * 0.42f, p) / glyph.height
            withTransform({
                translate(left + (w - glyph.width * scale) / 2f, top + (h - glyph.height * scale) / 2f)
                scale(scale, scale, Offset.Zero)
            }) { drawImage(glyph, alpha = glyphAlpha) }
        }
        // Hands the focused look over from the icon, and back to it at the end.
        val light = 1f - p / 0.2f
        if (overIcon && art != null && light > 0f) {
            inset(left, top, size.width - left - w, size.height - top - h) { drawTileLight(light, 0f, 0f) }
        }
    }

    private fun smooth(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private companion object {
        val LaunchBlack = Color(0xFF060607)
    }
}
