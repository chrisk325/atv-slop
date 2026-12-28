package dev.atv.launcher.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.roundToInt

/** Moves the pixels to GPU memory now, on the calling (background) thread, not during a frame. */
fun Bitmap.toGpu(): Bitmap {
    val gpu = runCatching { copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: return this
    recycle()
    return gpu
}

fun drawBitmap(width: Int, height: Int, block: Canvas.() -> Unit): Bitmap =
    Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        .also { Canvas(it).block() }

/** Source rectangle that center-crops this bitmap to the aspect ratio of [w] x [h]. */
fun Bitmap.cropRect(w: Int, h: Int): Rect {
    val scale = max(w / width.toFloat(), h / height.toFloat())
    val cw = (w / scale).roundToInt().coerceIn(1, width)
    val ch = (h / scale).roundToInt().coerceIn(1, height)
    val x = (width - cw) / 2
    val y = (height - ch) / 2
    return Rect(x, y, x + cw, y + ch)
}

/** High quality downscale: halves repeatedly so nothing shimmers or aliases. */
fun Bitmap.scaledCrop(w: Int, h: Int): Bitmap {
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    var current = this
    var src = cropRect(w, h)
    while (src.width() >= w * 2 && src.height() >= h * 2) {
        val nw = src.width() / 2
        val nh = src.height() / 2
        val from = current
        val rect = src
        val half = drawBitmap(nw, nh) { drawBitmap(from, rect, Rect(0, 0, nw, nh), paint) }
        if (current !== this) current.recycle()
        current = half
        src = Rect(0, 0, nw, nh)
    }
    val from = current
    val rect = src
    val out = drawBitmap(w, h) { drawBitmap(from, rect, Rect(0, 0, w, h), paint) }
    if (current !== this) current.recycle()
    return out
}

/**
 * Three box-blur passes (visually a Gaussian) plus a saturation boost, for opaque images.
 * Runs once per artwork on a background thread, so drawing "blurred" art costs a texture.
 */
fun Bitmap.blurred(radius: Int, saturation: Float = 1f, gain: Float = 1f): Bitmap {
    val w = width
    val h = height
    var a = IntArray(w * h)
    var b = IntArray(w * h)
    getPixels(a, 0, w, 0, 0, w, h)
    repeat(3) {
        boxBlur(a, b, w, h, radius) // horizontal, transposed into b
        boxBlur(b, a, h, w, radius) // vertical, transposed back
    }
    if (saturation != 1f || gain != 1f) {
        for (i in a.indices) {
            val c = a[i]
            val r = c shr 16 and 255
            val g = c shr 8 and 255
            val bl = c and 255
            val l = 0.213f * r + 0.715f * g + 0.072f * bl
            a[i] = Color.rgb(
                ((l + (r - l) * saturation) * gain).roundToInt().coerceIn(0, 255),
                ((l + (g - l) * saturation) * gain).roundToInt().coerceIn(0, 255),
                ((l + (bl - l) * saturation) * gain).roundToInt().coerceIn(0, 255),
            )
        }
    }
    return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
}

private fun boxBlur(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
    val window = radius * 2 + 1
    for (y in 0 until h) {
        val row = y * w
        var r = 0
        var g = 0
        var b = 0
        for (i in -radius..radius) {
            val c = src[row + i.coerceIn(0, w - 1)]
            r += c shr 16 and 255
            g += c shr 8 and 255
            b += c and 255
        }
        var out = y
        for (x in 0 until w) {
            dst[out] = (255 shl 24) or ((r + radius) / window shl 16) or
                ((g + radius) / window shl 8) or ((b + radius) / window)
            out += h
            val add = src[row + minOf(x + radius + 1, w - 1)]
            val sub = src[row + maxOf(x - radius, 0)]
            r += (add shr 16 and 255) - (sub shr 16 and 255)
            g += (add shr 8 and 255) - (sub shr 8 and 255)
            b += (add and 255) - (sub and 255)
        }
    }
}

/** Average perceived brightness, 0..1. */
fun Bitmap.luminance(): Float {
    val tiny = scaledCrop(16, 9)
    var sum = 0f
    for (y in 0 until tiny.height) for (x in 0 until tiny.width) {
        val c = tiny.getPixel(x, y)
        sum += (0.213f * Color.red(c) + 0.715f * Color.green(c) + 0.072f * Color.blue(c)) / 255f
    }
    val result = sum / (tiny.width * tiny.height)
    tiny.recycle()
    return result
}

/** Apple-style "continuous" rounded rectangle: curvature eases in instead of starting abruptly. */
fun continuousRect(bounds: RectF, radius: Float): Path = Path().apply {
    val r = minOf(radius, minOf(bounds.width(), bounds.height()) / 2f / 1.52866f)
    val l = bounds.left
    val t = bounds.top
    val rt = bounds.right
    val b = bounds.bottom
    val p = floatArrayOf(1.52866f * r, 1.08849f * r, 0.86841f * r, 0.63149f * r, 0.37282f * r, 0.16906f * r, 0.07491f * r)
    moveTo(l + p[0], t)
    lineTo(rt - p[0], t)
    cubicTo(rt - p[1], t, rt - p[2], t, rt - p[3], t + p[6])
    cubicTo(rt - p[4], t + p[5], rt - p[5], t + p[4], rt - p[6], t + p[3])
    cubicTo(rt, t + p[2], rt, t + p[1], rt, t + p[0])
    lineTo(rt, b - p[0])
    cubicTo(rt, b - p[1], rt, b - p[2], rt - p[6], b - p[3])
    cubicTo(rt - p[5], b - p[4], rt - p[4], b - p[5], rt - p[3], b - p[6])
    cubicTo(rt - p[2], b, rt - p[1], b, rt - p[0], b)
    lineTo(l + p[0], b)
    cubicTo(l + p[1], b, l + p[2], b, l + p[3], b - p[6])
    cubicTo(l + p[4], b - p[5], l + p[5], b - p[4], l + p[6], b - p[3])
    cubicTo(l, b - p[2], l, b - p[1], l, b - p[0])
    lineTo(l, t + p[0])
    cubicTo(l, t + p[1], l, t + p[2], l + p[6], t + p[3])
    cubicTo(l + p[5], t + p[4], l + p[4], t + p[5], l + p[3], t + p[6])
    cubicTo(l + p[2], t, l + p[1], t, l + p[0], t)
    close()
}

/** Rounds the corners with an anti-aliased mask, so drawing the tile needs no clipping. */
fun Bitmap.maskContinuous(radius: Float): Bitmap {
    val source = this
    val out = drawBitmap(width, height) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        drawPath(continuousRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), radius), paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        drawBitmap(source, 0f, 0f, paint)
    }
    recycle()
    return out
}
