package dev.atv.launcher.ui.home

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.atv.launcher.data.blurred
import dev.atv.launcher.data.continuousRect
import dev.atv.launcher.data.drawBitmap
import dev.atv.launcher.data.maskContinuous
import dev.atv.launcher.data.scaledCrop
import dev.atv.launcher.data.toGpu
import dev.atv.launcher.model.ShelfItem
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal const val CARD_WIDTH = 350f
internal const val CARD_HEIGHT = 197f
private const val CARD_CORNER = 22f
private const val CARD_PITCH = CARD_WIDTH + 40f
private const val SECTION_GAP = 30f
private const val CARD_FOCUS_SCALE = 1.12f

/** Distances above the dock platter. */
private const val CARDS_ABOVE = 272f
private const val HEADER_ABOVE = 322f

private const val SHADOW_ROOM = 70f

/** Springs of a card that has, or just had, focus. Read while drawing, like [TileMotion]. */
internal class CardMotion(private val scope: CoroutineScope) {
    val focus = Animatable(0f)
    val tiltX = Animatable(0f)
    val tiltY = Animatable(0f)
    private var job: Job? = null

    fun focus(from: Dir?) {
        job?.cancel()
        job = scope.launch {
            launch { focus.animateTo(1f, Motion.focusIn) }
            if (from != null) {
                launch { tiltX.animateTo(0f, Motion.tilt, initialVelocity = from.dx * 10f) }
                launch { tiltY.animateTo(0f, Motion.tilt, initialVelocity = from.dy * 10f) }
            }
        }
    }

    fun unfocus() {
        job?.cancel()
        job = scope.launch {
            launch { tiltX.animateTo(0f, Motion.focusOut) }
            launch { tiltY.animateTo(0f, Motion.focusOut) }
            focus.animateTo(0f, Motion.focusOut)
        }
    }
}

/** One card at [x] points from the left edge of the unscrolled row. */
internal class ShelfCard(val item: ShelfItem, val x: Float) {
    var image: ImageBitmap? by mutableStateOf(null)
    val arrival = Animatable(0f)
    var motion: CardMotion? by mutableStateOf(null)
}

internal class ShelfSection(val title: Picture?, val from: Float, val to: Float)

/** The row of cards for one app. [from] is where it slides in from: -1 left, 1 right, 0 in place. */
internal class CardRow(
    val appId: String,
    val items: List<ShelfItem>,
    val cards: List<ShelfCard>,
    val sections: List<ShelfSection>,
    val from: Int,
    scroll: Float,
) : Crossfade.Item() {
    val scroll = Animatable(scroll)
    var focused = -1
        private set

    fun scrollFor(index: Int): Float {
        val card = cards.getOrNull(index) ?: return 0f
        val end = (cards.last().x + CARD_WIDTH + HomeMetrics.MARGIN - HomeMetrics.WIDTH).coerceAtLeast(0f)
        // The focused card rests second from the left, so what came before it stays in view.
        return (card.x - HomeMetrics.MARGIN - CARD_PITCH).coerceIn(0f, end)
    }

    fun focus(index: Int, from: Dir?, scope: CoroutineScope) {
        if (index == focused) return
        cards.getOrNull(focused)?.motion?.unfocus()
        focused = index
        val card = cards.getOrNull(index) ?: return
        (card.motion ?: CardMotion(scope).also { card.motion = it }).focus(from)
    }

    fun cardAt(x: Float): ShelfCard? = cards.firstOrNull { x + scroll.value in it.x..it.x + CARD_WIDTH }
}

/** Lays out the row and sets its section titles. Call on a worker thread. */
internal fun ShelfType.cardRow(appId: String, items: List<ShelfItem>, from: Int, scroll: Float): CardRow {
    val cards = ArrayList<ShelfCard>(items.size)
    val sections = ArrayList<ShelfSection>()
    var x = HomeMetrics.MARGIN
    var start = 0
    for (i in items.indices) {
        cards += ShelfCard(items[i], x)
        x += CARD_PITCH
        val section = items[i].section
        if (i < items.lastIndex && items[i + 1].section == section) continue
        val left = cards[start].x
        val right = cards[i].x + CARD_WIDTH
        val title = section.takeIf { it.isNotBlank() }?.let { picture(it, 27f, 600, (right - left).coerceAtMost(900f)) }
        sections += ShelfSection(title, left, right)
        start = i + 1
        x += SECTION_GAP
    }
    return CardRow(appId, items, cards, sections, from, scroll)
}

/** Textures shared by all cards. */
internal class CardTextures(val shadow: ImageBitmap, val sheen: ImageBitmap, val empty: ImageBitmap)

internal fun cardTextures(px: Float): CardTextures {
    // A blurred shape holds no detail, so a quarter of the resolution is plenty.
    val s = px / 4f
    val w = CARD_WIDTH * s
    val h = CARD_HEIGHT * s
    val room = SHADOW_ROOM * s
    val shadow = drawBitmap((w + room * 2).roundToInt(), (h + room * 2).roundToInt()) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.maskFilter = BlurMaskFilter(room * 0.5f, BlurMaskFilter.Blur.NORMAL)
        drawRoundRect(room, room, room + w, room + h, CARD_CORNER * s, CARD_CORNER * s, paint)
    }
    val bw = (CARD_WIDTH * px).roundToInt()
    val bh = (CARD_HEIGHT * px).roundToInt()
    val sheen = drawBitmap(bw, bh) {
        val paint = Paint(Paint.DITHER_FLAG)
        paint.shader = RadialGradient(
            bw * 0.5f, -bh * 0.35f, bw * 0.62f,
            intArrayOf(Color.argb(92, 255, 255, 255), Color.argb(34, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
        )
        drawPaint(paint)
    }.maskContinuous(CARD_CORNER * px)
    val empty = drawBitmap(bw, bh) {
        drawColor(Color.argb(34, 255, 255, 255))
        drawRim(bw, bh, px)
    }.maskContinuous(CARD_CORNER * px)
    return CardTextures(
        shadow.toGpu().asImageBitmap(), sheen.toGpu().asImageBitmap(), empty.toGpu().asImageBitmap(),
    )
}

/** Light catching the edge of the glass, brighter along the top. */
private fun Canvas.drawRim(w: Int, h: Int, px: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 3f * px
    paint.shader = LinearGradient(
        0f, 0f, 0f, h.toFloat(), Color.argb(82, 255, 255, 255), Color.argb(20, 255, 255, 255), Shader.TileMode.CLAMP,
    )
    drawPath(continuousRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), CARD_CORNER * px), paint)
}

/** Paints finished cards: artwork, title, progress and corners in one texture. */
internal class CardPainter(private val type: ShelfType, private val res: Resources, private val screenPx: Float) {
    /** Cards are painted at their focused size, so they are sharpest when looked at. */
    private val px = screenPx * CARD_FOCUS_SCALE
    private val cardWidth = (CARD_WIDTH * px).roundToInt()
    private val cardHeight = (CARD_HEIGHT * px).roundToInt()

    fun key(item: ShelfItem) = "card|${item.artUri}|${item.logoUri}|${item.dedupeKey}|${item.positionMs}|$cardWidth"

    suspend fun paint(item: ShelfItem, load: suspend (String, Int) -> Bitmap?): Bitmap? {
        val art = load(item.artUri ?: return null, cardWidth) ?: return null
        val logo = item.logoUri?.let { load(it, (LOGO_W * px).roundToInt()) }?.let { raw ->
            raw.fittedLogo(LOGO_W * px, LOGO_H * px).also { raw.recycle() }
        }
        return drawBitmap(cardWidth, cardHeight) {
            if (item.wideArt) {
                val cover = art.scaledCrop(cardWidth, cardHeight)
                drawBitmap(cover, 0f, 0f, null)
                cover.recycle()
                drawCaption(item, logo)
            } else drawCaption(item, logo, drawPoster(art))
            drawRim(cardWidth, cardHeight, px)
        }.also {
            art.recycle()
            logo?.recycle()
        }.maskContinuous(CARD_CORNER * px)
    }

    /** What stands in when an item has no picture, or it cannot be loaded. */
    fun paintPlain(item: ShelfItem): Bitmap = drawBitmap(cardWidth, cardHeight) {
        val paint = Paint(Paint.DITHER_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, 0f, cardHeight.toFloat(), 0xFF4A4C55.toInt(), 0xFF1E1F24.toInt(), Shader.TileMode.CLAMP,
        )
        drawPaint(paint)
        drawCaption(item, null)
        drawRim(cardWidth, cardHeight, px)
    }.maskContinuous(CARD_CORNER * px)

    /** Draws a poster at the right, melting into a soft copy of itself. Returns where it begins. */
    private fun Canvas.drawPoster(poster: Bitmap): Float {
        val filter = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val small = poster.scaledCrop(64, 36)
        val soft = small.blurred(radius = 4, saturation = 1.2f, gain = 0.6f)
        drawBitmap(soft, null, Rect(0, 0, cardWidth, cardHeight), filter)
        small.recycle()
        soft.recycle()

        val h = cardHeight.toFloat()
        val area = RectF(cardWidth - h * poster.width / poster.height, 0f, cardWidth.toFloat(), h)
        val layer = saveLayer(area, null)
        drawBitmap(poster, null, area, filter)
        val fade = Paint()
        fade.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        fade.shader = LinearGradient(
            area.left, 0f, area.left + area.width() * 0.55f, 0f,
            intArrayOf(0, 0x28000000, 0x80000000.toInt(), 0xD7000000.toInt(), Color.BLACK),
            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f), Shader.TileMode.CLAMP,
        )
        drawRect(area, fade)
        restoreToCount(layer)
        return area.left
    }

    /** [titleEnd] keeps the title off a poster, which usually has its own. */
    private fun Canvas.drawCaption(item: ShelfItem, logo: Bitmap?, titleEnd: Float = cardWidth - PADDING * px) {
        val w = cardWidth.toFloat()
        val h = cardHeight.toFloat()
        val shade = Paint(Paint.DITHER_FLAG)
        shade.shader = LinearGradient(
            0f, h * 0.36f, 0f, h,
            intArrayOf(Color.TRANSPARENT, Color.argb(96, 0, 0, 0), Color.argb(196, 0, 0, 0)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
        drawRect(0f, h * 0.36f, w, h, shade)

        val left = PADDING * px
        val facts = listOfNotNull(
            item.episodeLabel,
            item.minutesLeft.takeIf { it > 0 }?.let(res::timeShort),
        ).joinToString(" · ")
        val hasRow = item.progress > 0f || facts.isNotEmpty()
        if (hasRow) {
            val middle = h - 27f * px
            var x = left
            if (item.progress > 0f) {
                val white = Paint(Paint.ANTI_ALIAS_FLAG)
                white.color = Color.WHITE
                drawPlayGlyph(x, middle, 15f * px, white)
                x += 25f * px
                val bar = RectF(x, middle - 3f * px, x + (if (facts.isEmpty()) w - x - left else 76f * px), middle + 3f * px)
                white.alpha = 90
                drawRoundRect(bar, 3f * px, 3f * px, white)
                white.alpha = 255
                drawRoundRect(
                    bar.left, bar.top, bar.left + maxOf(bar.width() * item.progress, 6f * px), bar.bottom, 3f * px, 3f * px, white,
                )
                x = bar.right + 13f * px
            }
            if (facts.isNotEmpty()) {
                val line = type.layout(facts, type.paint(21f * CARD_FOCUS_SCALE, 600), (w - x - left / 2) / screenPx)
                draw(line, x, middle - line.height / 2f)
            }
        }

        val bottom = h - (if (hasRow) 49f else 20f) * px
        if (logo != null) {
            drawBitmap(logo, left, bottom - logo.height, null)
        } else {
            val paint = type.paint(24f * CARD_FOCUS_SCALE, 600)
            paint.setShadowLayer(6f * px, 0f, px, 0x80000000.toInt())
            val title = type.layout(item.title, paint, (titleEnd - left) / screenPx, lines = if (hasRow) 1 else 2)
            draw(title, left, bottom - title.height + 3f * px)
        }
    }

    private fun Canvas.draw(text: Layout, x: Float, y: Float) {
        save()
        translate(x, y)
        text.draw(this)
        restore()
    }

    private fun Canvas.drawPlayGlyph(x: Float, middle: Float, size: Float, paint: Paint) {
        // Rounded by stroking the triangle with a round join.
        val r = size * 0.12f
        val path = Path().apply {
            moveTo(x + r, middle - size / 2 + r)
            lineTo(x + size * 0.9f - r, middle)
            lineTo(x + r, middle + size / 2 - r)
            close()
        }
        val rounded = Paint(paint).apply {
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = r * 2
            strokeJoin = Paint.Join.ROUND
        }
        drawPath(path, rounded)
    }

    private companion object {
        const val PADDING = 18f
        const val LOGO_W = 190f
        const val LOGO_H = 58f
    }
}

/** Perspective for a tilted card. One instance is reused for every frame. */
internal class CardTilt {
    private val camera = Camera().apply { setLocation(0f, 0f, -12f) }
    private val matrix = Matrix()

    fun matrix(tiltX: Float, tiltY: Float, cx: Float, cy: Float): Matrix {
        camera.save()
        camera.rotateX(-tiltY * DEGREES)
        camera.rotateY(tiltX * DEGREES)
        camera.getMatrix(matrix)
        camera.restore()
        matrix.preTranslate(-cx, -cy)
        matrix.postTranslate(cx, cy)
        return matrix
    }

    private companion object {
        const val DEGREES = 9f
    }
}

/** Top of the dock platter with the shelf showing, in points. */
internal val HomeMetrics.shelfFloor: Float get() = y(0f, 0f, 0f) - platterPadding

internal val HomeMetrics.cardsTop: Float get() = shelfFloor - CARDS_ABOVE

/** How far the dock, and with it everything above it, has moved with the page. */
internal fun HomeMetrics.shelfTravel(page: Float) = y(0f, page, 0f) - y(0f, 0f, 0f)

internal fun DrawScope.drawCardRows(scene: ShelfScene) {
    val state = scene.state
    val page = state.page.value
    val full = state.full.value
    val shown = fade(1f - page * 2f) * fade(1f - full * 2f)
    val textures = scene.cardTextures ?: return
    if (shown <= 0f) return
    val metrics = state.metrics
    val travel = metrics.shelfTravel(page) + 60f * full
    val rows = scene.rows.items
    for (i in rows.indices) {
        val row = rows[i]
        val alpha = row.alpha.value
        if (alpha <= 0f) continue
        val slide = row.from * 40f * (if (row.leaving) 0f else 1f - alpha)
        translate(slide * scene.px, (metrics.shelfFloor + travel) * scene.px) {
            drawRow(scene, row, textures, alpha * shown)
        }
    }
}

private fun DrawScope.drawRow(scene: ShelfScene, row: CardRow, textures: CardTextures, alpha: Float) {
    val px = scene.px
    val scroll = row.scroll.value
    for (i in row.sections.indices) {
        val section = row.sections[i]
        val title = section.title ?: continue
        // Titles stay at the margin while any of their cards is there, then get pushed out.
        val end = section.to - title.width / px
        val x = (section.from - scroll).coerceAtLeast(minOf(HomeMetrics.MARGIN, end - scroll))
        if (x < HomeMetrics.WIDTH && section.to > scroll) with(title) { draw(x * px, -HEADER_ABOVE * px, alpha) }
    }
    val cards = row.cards
    for (i in cards.indices) {
        val card = cards[i]
        if ((card.motion?.focus?.value ?: 0f) <= 0f) drawCard(scene, card, card.x - scroll, textures, alpha)
    }
    for (i in cards.indices) {
        val card = cards[i]
        if ((card.motion?.focus?.value ?: 0f) > 0f) drawCard(scene, card, card.x - scroll, textures, alpha)
    }
}

private fun DrawScope.drawCard(scene: ShelfScene, card: ShelfCard, x: Float, textures: CardTextures, alpha: Float) {
    if (x > HomeMetrics.WIDTH + SHADOW_ROOM || x + CARD_WIDTH < -SHADOW_ROOM) return
    val px = scene.px
    val focus = card.motion?.focus?.value ?: 0f
    val tiltX = card.motion?.tiltX?.value ?: 0f
    val tiltY = card.motion?.tiltY?.value ?: 0f
    val w = CARD_WIDTH * px
    val h = CARD_HEIGHT * px
    val size = IntSize(w.roundToInt(), h.roundToInt())
    withTransform({
        translate(x * px, -CARDS_ABOVE * px)
        if (focus != 0f) {
            val grown = lerp(1f, CARD_FOCUS_SCALE, focus)
            scale(grown, grown, Offset(w / 2, h / 2))
        }
    }) {
        if (focus > 0f) {
            val room = SHADOW_ROOM * px
            drawImage(
                textures.shadow,
                dstOffset = IntOffset((-room).roundToInt(), (-room + 20f * px).roundToInt()),
                dstSize = IntSize((w + room * 2).roundToInt(), (h + room * 2).roundToInt()),
                alpha = (0.55f * focus * alpha).coerceIn(0f, 1f),
                colorFilter = null,
            )
        }
        val canvas = drawContext.canvas.nativeCanvas
        val tilted = tiltX != 0f || tiltY != 0f
        if (tilted) {
            canvas.save()
            canvas.concat(scene.cardTilt.matrix(tiltX, tiltY, w / 2, h / 2))
        }
        val image = card.image
        val arrival = if (image == null) 0f else card.arrival.value
        if (arrival < 1f) drawImage(textures.empty, dstSize = size, alpha = alpha * (1f - arrival))
        if (image != null && arrival > 0f) drawImage(image, dstSize = size, alpha = alpha * arrival)
        if (focus > 0f) {
            drawImage(textures.sheen, dstSize = size, alpha = (alpha * focus * (0.7f - tiltY * 0.6f)).coerceIn(0f, 1f))
        }
        if (tilted) canvas.restore()
    }
}
