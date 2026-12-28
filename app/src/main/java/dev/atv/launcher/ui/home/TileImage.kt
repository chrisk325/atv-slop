package dev.atv.launcher.ui.home

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import dev.atv.launcher.Graph
import dev.atv.launcher.data.AppsRepository
import dev.atv.launcher.data.TileArt
import dev.atv.launcher.data.continuousRect
import dev.atv.launcher.data.drawBitmap
import dev.atv.launcher.data.scaledCrop
import dev.atv.launcher.data.toGpu
import dev.atv.launcher.model.FolderItem
import dev.atv.launcher.ui.theme.LocalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * An app's icon drawn exactly like on the Home Screen, for menus, folders, the app switcher and
 * settings. Fills the size given by [modifier] (use a 5:3 box). [focus] and the tilts are read
 * while drawing: 0..1 adds the focused shadow, sheen and rim; tilts are -1..1.
 */
@Composable
fun TileImage(
    graph: Graph,
    id: String,
    modifier: Modifier,
    focus: () -> Float = { 0f },
    tiltX: () -> Float = { 0f },
    tiltY: () -> Float = { 0f },
) {
    val folder by remember(graph, id) { derivedStateOf { graph.layout.folder(id) } }
    val art = folder?.let { rememberFolderArt(graph, it) } ?: graph.tile(id)
    Spacer(modifier.drawBehind { drawTile(art.value, focus(), tiltX(), tiltY()) })
}

/** The size tiles are rendered at: as large as they get when focused, so they stay crisp. */
internal fun HomeMetrics.tilePixels(density: Float) = IntSize(
    ceil(iconWidth * focusScale * density).toInt(),
    ceil(iconHeight * focusScale * density).toInt(),
)

/**
 * One tile, filling the current draw area. The layers sit at different depths, so leaning the tile
 * slides the glyph and the light across it.
 */
internal fun DrawScope.drawTile(art: TileArt?, focus: Float, tiltX: Float, tiltY: Float, lift: Float = 0f) {
    if (focus > 0.004f) drawTileShadow(focus.coerceAtMost(1f), lift)
    if (art == null) {
        drawRoundRect(PLACEHOLDER, cornerRadius = CornerRadius(size.height * AppsRepository.CORNER_FRACTION))
    } else {
        drawFilling(art.base, 1f)
        art.glyph?.let { glyph ->
            val depth = size.height * 0.07f
            val grow = 1f + 0.035f * focus
            withTransform({
                translate(tiltX * depth, tiltY * depth)
                scale(grow, grow)
            }) { drawFilling(glyph, 1f) }
        }
    }
    if (focus > 0.004f) drawTileLight(focus.coerceAtMost(1f), tiltX, tiltY)
}

/** The sheen and bright rim of a focused tile. */
internal fun DrawScope.drawTileLight(focus: Float, tiltX: Float, tiltY: Float) {
    TileLight.drawSheen(this, focus, tiltX, tiltY)
    drawFilling(TileLight.rim, focus)
}

/** Scaled by transform rather than by a destination rectangle, which would snap to whole pixels. */
private fun DrawScope.drawFilling(image: ImageBitmap, alpha: Float) {
    withTransform({ scale(size.width / image.width, size.height / image.height, Offset.Zero) }) {
        drawImage(image, alpha = alpha)
    }
}

private fun DrawScope.drawTileShadow(focus: Float, lift: Float) {
    val shadow = TileLight.shadow
    val sx = size.width * TileLight.SHADOW_WIDTH / shadow.width
    val sy = size.height * TileLight.SHADOW_HEIGHT / shadow.height
    withTransform({
        translate(
            left = size.width * (1f - TileLight.SHADOW_WIDTH) / 2f,
            top = size.height * (1f - TileLight.SHADOW_HEIGHT) / 2f,
        )
        scale(sx, sy, Offset.Zero)
    }) { drawImage(shadow, alpha = focus * (0.52f + 0.13f * lift)) }
}

private val PLACEHOLDER = Color(0x2EFFFFFF)

/** The light and shadow of a focused tile. Painted once and shared, as every tile is the same 5:3 shape. */
internal object TileLight {
    private const val W = 250f
    private const val H = 150f
    private const val SPREAD = 64f

    /** Size of the shadow image relative to the tile. */
    const val SHADOW_WIDTH = (W + SPREAD * 2) / W
    const val SHADOW_HEIGHT = (H + SPREAD * 2) / H

    val shadow: ImageBitmap by lazy {
        // Half size is plenty for something this soft.
        drawBitmap((W / 2 + SPREAD).toInt(), (H / 2 + SPREAD).toInt()) {
            scale(0.5f, 0.5f)
            val radius = H * AppsRepository.CORNER_FRACTION
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.maskFilter = BlurMaskFilter(34f, BlurMaskFilter.Blur.NORMAL)
            val caster = RectF(SPREAD, SPREAD, SPREAD + W, SPREAD + H).apply {
                inset(7f, 7f)
                offset(0f, 14f)
            }
            drawPath(continuousRect(caster, radius), paint)
            // Nothing underneath the tile itself, or it would darken the glass of a folder.
            paint.maskFilter = null
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            val tile = RectF(SPREAD, SPREAD, SPREAD + W, SPREAD + H).apply { inset(1f, 1f) }
            drawPath(continuousRect(tile, radius), paint)
        }.toGpu().asImageBitmap()
    }

    val rim: ImageBitmap by lazy {
        val scale = 1.25f
        val w = W * scale
        val h = H * scale
        drawBitmap(w.roundToInt(), h.roundToInt()) {
            val stroke = 1.9f * scale
            val inset = stroke / 2f
            drawPath(
                continuousRect(RectF(inset, inset, w - inset, h - inset), h * AppsRepository.CORNER_FRACTION - inset),
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = stroke
                    shader = LinearGradient(
                        0f, 0f, w * 0.45f, h,
                        intArrayOf(0x8CFFFFFF.toInt(), 0x40FFFFFF, 0x14FFFFFF, 0x3DFFFFFF),
                        floatArrayOf(0f, 0.32f, 0.68f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                },
            )
        }.toGpu().asImageBitmap()
    }

    private val sheenMatrix = Matrix()
    private val sheenShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(0x45FFFFFF, 0x21FFFFFF, 0x00FFFFFF),
        floatArrayOf(0f, 0.45f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sheenShader }

    /** Soft light from above that glides against the lean. A moving gradient needs no clipping. */
    fun drawSheen(scope: DrawScope, focus: Float, tiltX: Float, tiltY: Float) {
        val w = scope.size.width
        val h = scope.size.height
        sheenMatrix.setScale(w * 0.68f, h * 0.95f)
        sheenMatrix.postTranslate(w * (0.46f - tiltX * 0.55f), h * (-0.12f - tiltY * 0.45f))
        sheenShader.setLocalMatrix(sheenMatrix)
        sheenPaint.shader = sheenShader
        sheenPaint.alpha = (focus * 255f).toInt()
        val radius = h * AppsRepository.CORNER_FRACTION
        scope.drawContext.canvas.nativeCanvas.drawRoundRect(0f, 0f, w, h, radius, radius, sheenPaint)
    }

    /** Paints everything ahead of the first focused frame. */
    fun prepare() {
        shadow
        rim
    }
}

/** Finished folders, so that one shown a second time (in a menu, say) appears immediately. */
private val folderArts = LruCache<String, TileArt>(24)
private const val FOLDER_PREVIEW = 9

/** A folder drawn as a tile of its own: a glass plate with its first apps floating on it. */
@Composable
internal fun rememberFolderArt(graph: Graph, folder: FolderItem): State<TileArt?> {
    val dark = LocalPalette.current.dark
    val size = HomeMetrics(graph.settings.iconSize).tilePixels(LocalDensity.current.density)
    val apps = folder.apps.take(FOLDER_PREVIEW)
    return produceState(folderArts[folder.id], folder.id, apps, size, dark) {
        snapshotFlow { apps.map { graph.tile(it).value } }.collectLatest { arts ->
            // Tiles load one after another; wait for a pause instead of repainting for each.
            if (value != null) delay(120)
            value = withContext(Dispatchers.Default) { paintFolder(arts, size, dark) }
                .also { folderArts.put(folder.id, it) }
        }
    }
}

private fun paintFolder(apps: List<TileArt?>, size: IntSize, dark: Boolean): TileArt {
    val w = size.width
    val h = size.height
    val unit = w / 250f
    val plate = drawBitmap(w, h) {
        val radius = h * AppsRepository.CORNER_FRACTION
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = if (dark) 0x47FFFFFF else 0x73FFFFFF
        drawPath(continuousRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), radius), paint)
        val stroke = max(1f, 1.4f * unit)
        val inset = stroke / 2f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.shader = LinearGradient(
            0f, 0f, w * 0.45f, h.toFloat(),
            intArrayOf(0x8CFFFFFF.toInt(), 0x33FFFFFF, 0x1AFFFFFF, 0x66FFFFFF),
            floatArrayOf(0f, 0.35f, 0.65f, 1f),
            Shader.TileMode.CLAMP,
        )
        drawPath(continuousRect(RectF(inset, inset, w - inset, h - inset), radius - inset), paint)
    }
    val miniWidth = (58f * unit).roundToInt()
    val miniHeight = (35f * unit).roundToInt()
    val icons = drawBitmap(w, h) {
        apps.forEachIndexed { i, art ->
            val mini = art?.flattened(miniWidth, miniHeight) ?: return@forEachIndexed
            drawBitmap(mini, (26f + i % 3 * 70.5f) * unit, (14f + i / 3 * 44.5f) * unit, null)
            mini.recycle()
        }
    }
    return TileArt(plate.toGpu().asImageBitmap(), icons.toGpu().asImageBitmap(), 0xFF4C545B.toInt())
}

/** Both layers in one small image. Shrinking on the GPU instead would make tiny icons shimmer. */
private fun TileArt.flattened(w: Int, h: Int): Bitmap? {
    fun ImageBitmap.readable() = asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
    val flat = base.readable() ?: return null
    glyph?.readable()?.let {
        Canvas(flat).drawBitmap(it, 0f, 0f, null)
        it.recycle()
    }
    return flat.scaledCrop(w, h).also { flat.recycle() }
}
