package dev.atv.launcher.ui.home

import android.graphics.Matrix
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import dev.atv.launcher.data.AppEntry
import dev.atv.launcher.data.ShelfArt
import dev.atv.launcher.data.ShelfStyle
import dev.atv.launcher.model.ShelfItem
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** One artwork in the stack behind the Home Screen. */
internal class ArtLayer(val art: ShelfArt, width: Float, height: Float, moves: Boolean) {
    val alpha = Animatable(0f)

    /** New artwork arrives slightly enlarged and settles: 1 to 0. */
    val settle = Animatable(if (moves) 1f else 0f)
    var leaving = false
    var job: Job? = null

    /** The blurred versions as brushes in screen space; their edge pixels continue past the screen. */
    val glass by lazy(LazyThreadSafetyMode.NONE) { screenBrush(art.glass, width, height) }
    val wallpaper by lazy(LazyThreadSafetyMode.NONE) { screenBrush(art.wallpaper, width, height) }

    private fun screenBrush(image: ImageBitmap, width: Float, height: Float) = ShaderBrush(
        ImageShader(image).also {
            it.setLocalMatrix(Matrix().apply { setScale(width / image.width, height / image.height) })
        },
    )
}

/**
 * The artwork behind the Home Screen, the words and cards that go with it, and how they change.
 * Everything visible is prepared on worker threads and then only drawn, so moving along the dock
 * never waits for a picture, a font or a recomposition.
 */
@Stable
class ShelfScene internal constructor(
    val state: HomeState,
    private val scope: CoroutineScope,
    internal val px: Float,
    palette: Palette,
) {
    private val graph = state.graph
    private val type = ShelfType(graph.app, px)
    private val painter = CardPainter(type, graph.app.resources, px)

    internal var palette by mutableStateOf(palette)
    internal var layers: List<ArtLayer> by mutableStateOf(emptyList())
        private set
    internal val heroes = Crossfade<Hero>(scope, Motion.quick)
    internal val rows = Crossfade<CardRow>(scope, Motion.artwork)
    internal var cardTextures: CardTextures? by mutableStateOf(null)
        private set
    internal val cardTilt = CardTilt()

    /** Pages of the full-screen shelf, and the page the dots show (fractional while moving). */
    internal var pages by mutableIntStateOf(0)
        private set
    internal val dot = Animatable(0f)

    /** 1 while cards show, which need a darker background than artwork alone. */
    internal val shade = Animatable(0f)

    private val arts = Loads<ShelfArt>(graph.scope)
    private val images = Loads<ImageBitmap>(graph.scope)
    private val warmed = HashSet<String>()
    private var shownApp: String? = null
    private var lastChange = 0L

    /** What the Top Shelf should show now. */
    private data class Target(
        val appId: String?,
        val app: AppEntry?,
        val item: ShelfItem?,
        val items: List<ShelfItem>,
        val cards: Boolean,
        val fallback: ShelfArt?,
    )

    internal suspend fun run(): Unit = coroutineScope {
        launch { cardTextures = withContext(Dispatchers.Default) { cardTextures(px) } }
        launch {
            snapshotFlow {
                val items = state.shelfItems
                Target(state.shelfId, graph.apps[state.shelfId], state.shelfItem, items, state.showsCards, graph.defaultArt)
            }.collectLatest(::present)
        }
        launch {
            snapshotFlow { (if (state.area == Area.Cards) state.shelfIndex else -1) to rows.current }
                .collect { (index, row) -> if (row != null && row.appId == state.shelfId) follow(row, index) }
        }
        launch {
            snapshotFlow { state.shelfIndex to state.shelfId }.collectLatest { (index, _) ->
                if (state.full.value > 0f) dot.animateTo(index.toFloat(), Motion.focusOut) else dot.snapTo(index.toFloat())
            }
        }
        launch {
            snapshotFlow { state.showsCards }.collectLatest { shade.animateTo(if (it) 1f else 0f, Motion.artwork) }
        }
        launch {
            snapshotFlow { graph.shelves }.collect { warmed.clear() }
        }
        launch {
            // Anything the user does postpones preloading.
            snapshotFlow { listOf(state.focusedId, state.shelfIndex, state.area, graph.shelves, state.layout.dock) }
                .collectLatest {
                    delay(IDLE_MS)
                    warm()
                }
        }
    }

    // Showing -----------------------------------------------------------------------------------

    private suspend fun present(target: Target) {
        val now = SystemClock.uptimeMillis()
        val hurried = now - lastChange < HURRIED_MS
        lastChange = now
        if (hurried) delay(DEBOUNCE_MS)

        val item = target.item
        val sameApp = target.appId == shownApp
        val art = item?.let(::loadArt)
        val logo = item?.logoUri?.let(::loadLogo)
        // Within an app the previous artwork simply stays until the next one is there.
        var picture = art?.within(if (sameApp) 0 else PATIENCE_MS)
        var words = item?.let { hero(it, target, logo?.within(LOGO_PATIENCE_MS)) }
        val row = if (target.cards) makeRow(target) else null

        val background = picture
            ?: (if (sameApp && item != null && layers.isNotEmpty()) null else target.app?.let { loadBrand(it).await() } ?: target.fallback)
        shownApp = target.appId
        pages = target.items.size
        if (row !== rows.current) {
            rows.show(row)
            if (row != null) loadCards(row)
        }
        val current = heroes.current
        if (words?.item != current?.item || (words?.hasLogo == true && current?.hasLogo == false)) showHero(words)
        if (background != null) showArt(background)

        if (picture == null) {
            picture = art?.await()
            if (picture != null) showArt(picture) else if (item != null && sameApp) {
                (target.app?.let { loadBrand(it).await() } ?: target.fallback)?.let { showArt(it) }
            }
        }
        if (words != null && !words.hasLogo) {
            words = hero(words.item, target, logo?.await() ?: return)
            showHero(words)
        }
    }

    private suspend fun showArt(art: ShelfArt) {
        val known = layers.firstOrNull { it.art.key == art.key }
        if (known == null) {
            // More than three full-screen textures at once is too much for small GPUs.
            snapshotFlow { layers.size }.first { it < MAX_LAYERS }
            val moves = layers.isNotEmpty() && !graph.settings.reduceMotion
            val layer = ArtLayer(art, HomeMetrics.WIDTH * px, HomeMetrics.HEIGHT * px, moves)
            layers = layers + layer
            enter(layer)
            scope.launch { layer.settle.animateTo(0f, SettleSpec) }
        } else {
            // Going back to something still on screen just uncovers it again.
            for (layer in layers.drop(layers.indexOf(known) + 1)) leave(layer)
            if (known.leaving) enter(known)
        }
    }

    private fun enter(layer: ArtLayer) {
        layer.leaving = false
        layer.job?.cancel()
        layer.job = scope.launch {
            layer.alpha.animateTo(1f, Motion.artwork)
            layers = layers.dropWhile { it !== layer }
        }
    }

    private fun leave(layer: ArtLayer) {
        if (layer.leaving) return
        layer.leaving = true
        layer.job?.cancel()
        layer.job = scope.launch {
            layer.alpha.animateTo(0f, Motion.artwork)
            layers = layers - layer
        }
    }

    private fun showHero(next: Hero?) {
        val current = heroes.current
        val direction = state.shelfDirection
        if (state.area == Area.FullShelf && direction != 0 && next?.item != current?.item && !graph.settings.reduceMotion) {
            current?.let { scope.launch { it.slide.animateTo(-direction.toFloat(), Motion.scroll) } }
            next?.let {
                scope.launch {
                    it.slide.snapTo(direction.toFloat())
                    it.slide.animateTo(0f, Motion.scroll)
                }
            }
        }
        heroes.show(next)
    }

    private suspend fun hero(item: ShelfItem, target: Target, logo: ImageBitmap?): Hero =
        withContext(Dispatchers.Default) {
            type.hero(graph.app.resources, item, target.app?.label.orEmpty(), logo?.let { heroLogoPicture(it, px) })
        }

    private suspend fun makeRow(target: Target): CardRow {
        val current = rows.current
        val id = target.appId.orEmpty()
        if (current?.appId == id && current.items == target.items) return current
        val from = if (current == null || current.appId == id || graph.settings.reduceMotion) 0
        else sign((dockIndex(id) - dockIndex(current.appId)).toFloat()).toInt()
        val scroll = if (current?.appId == id) current.scroll.value else 0f
        return withContext(Dispatchers.Default) { type.cardRow(id, target.items, from, scroll) }
    }

    private fun dockIndex(id: String) = state.layout.dock.indexOfFirst { it.id == id }

    /** Moves focus and the scroll position of [row] to card [index], or only takes focus away. */
    private fun follow(row: CardRow, index: Int) {
        val before = row.focused
        val from = when {
            index < 0 || graph.settings.reduceMotion -> null
            before < 0 -> Dir.Up
            else -> if (index > before) Dir.Right else Dir.Left
        }
        row.focus(index, from, scope)
        val scroll = row.scrollFor(if (index < 0) state.shelfIndex else index)
        if (row.scroll.targetValue != scroll) scope.launch { row.scroll.animateTo(scroll, Motion.scroll) }
    }

    // Loading -----------------------------------------------------------------------------------

    private fun loadArt(item: ShelfItem) = arts.start("art:${item.artUri}") { graph.art.art(item) }
    private fun loadBrand(app: AppEntry) = arts.start("brand:${app.id}") { graph.art.brandArt(app) }

    private fun loadLogo(uri: String) = images.start("logo:$uri") {
        graph.art.composed("logo|$uri|$px") { load ->
            load(uri, (LOGO_WIDTH * px).roundToInt())?.let { raw -> raw.heroLogo(px).also { raw.recycle() } }
        }
    }

    private fun loadCard(item: ShelfItem) = images.start(painter.key(item)) {
        graph.art.composed(painter.key(item)) { load -> painter.paint(item, load) }
    }

    /** Fills the row outwards from the focused card. Stops when the row goes away. */
    private fun loadCards(row: CardRow) = scope.launch {
        val center = state.shelfIndex
        for (card in row.cards.withIndex().sortedBy { abs(it.index - center) }.map { it.value }) {
            if (row.leaving) return@launch
            val loading = loadCard(card.item)
            val cached = loading.isCompleted
            card.image = loading.await() ?: plainCard(card.item)
            if (cached) card.arrival.snapTo(1f) else launch { card.arrival.animateTo(1f, Motion.artwork) }
        }
    }

    private suspend fun plainCard(item: ShelfItem) =
        graph.art.composed("plain|${painter.key(item)}") { painter.paintPlain(item) }

    /** Quietly prepares what is one press away: neighbouring cards, then the other dock apps. */
    private suspend fun warm() {
        val items = state.shelfItems
        for (step in intArrayOf(1, -1, 2)) items.getOrNull(state.shelfIndex + step)?.let { warm(it) }
        for (entry in state.layout.dock) {
            if (entry.id == state.shelfId) continue
            val app = graph.apps[entry.id] ?: continue
            val shelf = graph.shelfFor(app.id)
            val first = shelf.firstOrNull()
            if (first == null || first.artUri == null) {
                once("brand:${app.id}") { loadBrand(app).await() }
                continue
            }
            warm(first)
            if (graph.settings.shelfStyle == ShelfStyle.ContinueWatching) {
                for (card in shelf.take(VISIBLE_CARDS)) once(painter.key(card)) { loadCard(card).await() }
            }
        }
    }

    private suspend fun warm(item: ShelfItem) {
        once("art:${item.artUri}") { loadArt(item).await() }
        item.logoUri?.let { uri -> once("logo:$uri") { loadLogo(uri).await() } }
    }

    /** Each thing is preloaded once; if memory pressure drops it again, it loads when needed. */
    private suspend inline fun once(key: String, load: () -> Any?) {
        if (key !in warmed && load() != null) warmed += key
    }

    private companion object {
        const val HURRIED_MS = 260L
        const val DEBOUNCE_MS = 110L
        const val PATIENCE_MS = 350L
        const val LOGO_PATIENCE_MS = 120L
        const val IDLE_MS = 700L
        const val MAX_LAYERS = 3
        const val VISIBLE_CARDS = 5
        val SettleSpec = tween<Float>(1100, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
    }
}

private suspend fun <T> Deferred<T>.within(millis: Long): T? =
    if (isCompleted) await() else if (millis <= 0) null else withTimeoutOrNull(millis) { await() }

/**
 * Loads that keep going when the caller loses interest: the result lands in the cache, and a
 * blocked download can never hold up whatever is shown next. Main thread only.
 */
private class Loads<T : Any>(private val scope: CoroutineScope) {
    private val running = HashMap<String, Deferred<T?>>()

    fun start(key: String, load: suspend () -> T?): Deferred<T?> {
        running[key]?.let { return it }
        val job = scope.async(start = CoroutineStart.UNDISPATCHED) {
            try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) { // A broken or enormous picture must not take Home down.
                null
            }
        }
        if (job.isActive) {
            running[key] = job
            job.invokeOnCompletion { running.remove(key) }
        }
        return job
    }
}
