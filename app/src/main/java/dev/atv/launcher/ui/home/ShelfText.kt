package dev.atv.launcher.ui.home

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntSize
import dev.atv.launcher.R
import dev.atv.launcher.data.drawBitmap
import dev.atv.launcher.data.toGpu
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.roundToInt

/** A finished texture. [width] and [height] are its visible size; [inset] is room for a shadow. */
internal class Picture(val image: ImageBitmap, val width: Int, val height: Int, private val inset: Int = 0) {
    private val drawn = IntSize(width + inset * 2, height + inset * 2)

    fun DrawScope.draw(x: Float, y: Float, alpha: Float, colorFilter: ColorFilter? = null) {
        if (alpha <= 0.004f) return
        translate(x - inset, y - inset) {
            drawImage(image, dstSize = drawn, alpha = alpha.coerceAtMost(1f), colorFilter = colorFilter)
        }
    }
}

/**
 * Sets type into textures on a worker thread. The Top Shelf replaces all of its text whenever focus
 * moves along the dock; done this way that costs the UI thread nothing at all.
 */
internal class ShelfType(context: Context, private val px: Float) {
    private val inter = context.resources.getFont(R.font.inter)
    private val weights = ConcurrentHashMap<Int, Typeface>()

    fun paint(size: Float, weight: Int, color: Int = Color.WHITE) =
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).also {
            it.typeface = weights.getOrPut(weight) {
                TextPaint().apply {
                    typeface = inter
                    fontVariationSettings = "'wght' $weight, 'opsz' 28"
                }.typeface
            }
            it.textSize = size * px
            it.letterSpacing = if (size >= 48f) -0.018f else -0.008f
            it.color = color
        }

    fun layout(text: CharSequence, paint: TextPaint, width: Float, lines: Int = 1): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, (width * px).roundToInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()

    fun picture(
        text: CharSequence,
        size: Float,
        weight: Int,
        width: Float,
        lines: Int = 1,
        shadow: Boolean = true,
    ): Picture {
        val paint = paint(size, weight)
        if (shadow) paint.setShadowLayer(12f * px, 0f, 1.5f * px, SHADOW)
        val layout = layout(text, paint, width, lines)
        val inset = if (shadow) ceil(26f * px).toInt() else 2
        val w = ceil(layout.widestLine()).toInt()
        val bitmap = drawBitmap(w + inset * 2, layout.height + inset * 2) {
            translate(inset.toFloat(), inset.toFloat())
            layout.draw(this)
        }
        return Picture(bitmap.toGpu().asImageBitmap(), w, layout.height, inset)
    }

    private companion object {
        const val SHADOW = 0x80000000.toInt()
    }
}

internal fun Layout.widestLine(): Float = (0 until lineCount).maxOfOrNull { getLineWidth(it) } ?: 0f

