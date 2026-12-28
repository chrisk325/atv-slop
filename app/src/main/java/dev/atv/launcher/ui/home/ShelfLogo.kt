package dev.atv.launcher.ui.home

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import dev.atv.launcher.data.drawBitmap
import dev.atv.launcher.data.scaledCrop
import kotlin.math.roundToInt

internal const val LOGO_WIDTH = 560f
private const val LOGO_HEIGHT = 170f

/** Transparent room for the shadow around a finished title logo, in points. */
private const val LOGO_ROOM = 24f

/**
 * Title logos come in every size, with uneven margins, and some are black because they were made
 * for posters. This cuts the margins off, turns black ones white and fits them into the box.
 */
internal fun Bitmap.fittedLogo(maxWidth: Float, maxHeight: Float): Bitmap? {
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    var left = width
    var top = height
    var right = -1
    var bottom = -1
    var weight = 0L
    var light = 0L
    var colour = 0L
    for (y in 0 until height) for (x in 0 until width) {
        val c = pixels[y * width + x]
        val a = c ushr 24
        if (a < 16) continue
        if (x < left) left = x
        if (x > right) right = x
        if (y < top) top = y
        if (y > bottom) bottom = y
        val r = c shr 16 and 255
        val g = c shr 8 and 255
        val b = c and 255
        weight += a
        light += a * ((r * 54 + g * 183 + b * 19) shr 8)
        colour += a * (maxOf(r, g, b) - minOf(r, g, b))
    }
    if (right < left || bottom < top) return null
    val black = light < weight * 50 && colour < weight * 40

    val w = right - left + 1
    val h = bottom - top + 1
    val scale = minOf(maxWidth / w, maxHeight / h)
    val trimmed = if (w == width && h == height) this else Bitmap.createBitmap(this, left, top, w, h)
    val fitted = trimmed.scaledCrop((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
    if (trimmed !== this) trimmed.recycle()
    if (!black) return fitted
    return drawBitmap(fitted.width, fitted.height) {
        drawBitmap(fitted, 0f, 0f, Paint().apply { colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN) })
    }.also { fitted.recycle() }
}

/** The large logo at the top left, with a soft shadow that keeps it legible on bright artwork. */
internal fun Bitmap.heroLogo(px: Float): Bitmap? {
    val logo = fittedLogo(LOGO_WIDTH * px, LOGO_HEIGHT * px) ?: return null
    val room = (LOGO_ROOM * px).roundToInt()
    val offset = IntArray(2)
    val blur = Paint().apply { maskFilter = BlurMaskFilter(room * 0.8f, BlurMaskFilter.Blur.NORMAL) }
    val shadow = logo.extractAlpha(blur, offset)
    return drawBitmap(logo.width + room * 2, logo.height + room * 2) {
        val dim = Paint().apply { color = Color.argb(110, 0, 0, 0) }
        drawBitmap(shadow, (room + offset[0]).toFloat(), room + offset[1] + 2f * px, dim)
        drawBitmap(logo, room.toFloat(), room.toFloat(), null)
    }.also {
        shadow.recycle()
        logo.recycle()
    }
}

internal fun heroLogoPicture(image: ImageBitmap, px: Float): Picture {
    val room = (LOGO_ROOM * px).roundToInt()
    return Picture(image, image.width - room * 2, image.height - room * 2, room)
}
