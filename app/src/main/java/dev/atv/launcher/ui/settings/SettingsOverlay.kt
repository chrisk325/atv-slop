package dev.atv.launcher.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.R
import dev.atv.launcher.data.Sound
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.glass.rimBrush
import dev.atv.launcher.ui.home.HomeState
import dev.atv.launcher.ui.home.TileImage
import dev.atv.launcher.ui.overlay.Overlay
import dev.atv.launcher.ui.theme.Avatar
import dev.atv.launcher.ui.theme.Label
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.Swap
import dev.atv.launcher.ui.theme.TintIcon
import dev.atv.launcher.ui.theme.TintLabel
import dev.atv.launcher.ui.theme.focusAsState
import dev.atv.launcher.ui.theme.focusShadow
import dev.atv.launcher.ui.theme.lerp
import dev.atv.launcher.ui.theme.textStyle
import kotlin.math.abs

/** The launcher's Settings, laid out like the Settings app on Apple TV. */
class SettingsOverlay(val home: HomeState) : Overlay() {
    override val usesBackdrop get() = false

    private val graph = home.graph
    private val dock = DockEditor(graph)
    private val pages = SettingsPages(home, dock, ::push, ::pop)
    private val stack = mutableStateListOf(OpenPage(pages.root(), 0f))
    private val current: OpenPage get() = stack.last { !it.leaving }
    private var pressed by mutableStateOf(false)

    private fun push(page: Page) {
        stack += OpenPage(page, 1f)
    }

    private fun pop() {
        current.leaving = true
    }

    // Remote ----------------------------------------------------------------------------------

    override fun onMove(dir: Dir, repeat: Boolean) {
        val moved = when {
            dock.active -> dock.move(dir)
            dir.dy == 0 -> false
            current.move(dir.dy) -> true
            else -> dir == Dir.Up && current.page.body == Page.Body.Dock && dock.enter()
        }
        if (moved) graph.sounds.play(Sound.Move) else if (!repeat) graph.sounds.play(Sound.Edge)
    }

    override fun onSelectDown() {
        pressed = true
    }

    override fun onSelectCancel() {
        pressed = false
    }

    override fun onSelect() {
        pressed = false
        if (dock.active) {
            graph.sounds.play(Sound.Select)
            dock.select()
            return
        }
        val action = current.focused?.onSelect ?: return
        graph.sounds.play(Sound.Select)
        action()
    }

    override fun onBack() {
        graph.sounds.play(Sound.Back)
        when {
            dock.active -> dock.back()
            stack.count { !it.leaving } > 1 -> pop()
            else -> close()
        }
    }

    private fun onTap(page: OpenPage, item: Item) {
        if (page !== current) return
        dock.leave()
        page.focus(item)
        onSelect()
    }

    // Drawing ---------------------------------------------------------------------------------

    @Composable
    override fun Content(backdrop: Backdrop?) {
        val colors = LocalPalette.current.page
        Box(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val brush = Brush.verticalGradient(colors)
                    onDrawBehind { drawRect(brush, alpha = presence.value.coerceIn(0f, 1f)) }
                }
                .pointerInput(Unit) { detectTapGestures {} },
        )
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = presence.value.coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
                if (!graph.settings.reduceMotion) {
                    scaleX = lerp(0.92f, 1f, presence.value)
                    scaleY = scaleX
                }
            },
        ) {
            val top = stack.indexOfLast { !it.leaving }
            stack.forEachIndexed { i, page -> key(page) { SlidingPage(page, covered = i < top) } }
        }
    }

    /** Sub pages slide in from the right while the page they came from leaves to the left. */
    @Composable
    private fun SlidingPage(page: OpenPage, covered: Boolean) {
        val target = if (page.leaving) 1f else if (covered) -1f else 0f
        LaunchedEffect(target) {
            page.position.animateTo(target, Motion.overlayIn)
            if (page.leaving) stack.remove(page)
        }
        val gone by remember { derivedStateOf { page.position.value <= -1f && !page.position.isRunning } }
        if (covered && gone) return
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val position = page.position.value
                // The old page is gone before the new one appears, so their text never overlaps.
                alpha = (1f - abs(position) * 2f).coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
                if (!graph.settings.reduceMotion) translationX = position * 260.dp.toPx()
            },
        ) {
            Label(
                page.page.title, 57f,
                Modifier.align(Alignment.TopCenter).padding(top = 58.dp).widthIn(max = 1400.dp),
                FontWeight.Bold, align = TextAlign.Center,
            )
            val active = page === current
            when (page.page.body) {
                Page.Body.List -> {
                    Illustration(page, LIST_ART_CENTER)
                    RowList(page, active, LIST_TOP)
                }
                Page.Body.Dock -> {
                    DockHeader()
                    Illustration(page, DOCK_ART_CENTER)
                    RowList(page, active && !dock.active, DOCK_LIST_TOP)
                }
                Page.Body.Text -> CommandSteps()
            }
        }
    }

    /** The picture and explanation of the focused row, on the left half. */
    @Composable
    private fun Illustration(page: OpenPage, center: Float) {
        val item = page.focused ?: return
        val palette = LocalPalette.current
        val description by remember(item) { derivedStateOf { item.description().orEmpty() } }
        Box(Modifier.offset((ART_X - ART_BOX / 2).dp, (center - ART_BOX / 2).dp).size(ART_BOX.dp)) {
            Swap(item.art) { art, visibility ->
                ArtPicture(
                    art,
                    Modifier.align(Alignment.Center).graphicsLayer {
                        val t = visibility()
                        alpha = t
                        scaleX = 0.94f + 0.06f * t
                        scaleY = scaleX
                    },
                )
            }
        }
        Box(Modifier.offset((ART_X - TEXT_WIDTH / 2).dp, (center + ART_BOX / 2 + 8).dp).width(TEXT_WIDTH.dp)) {
            Swap(description) { text, visibility ->
                BasicText(
                    text, Modifier.fillMaxWidth().graphicsLayer { alpha = visibility() },
                    style = textStyle(26f, color = palette.secondary, align = TextAlign.Center, lineHeight = 35f)
                        .copy(lineBreak = LineBreak.Heading),
                )
            }
        }
    }

    @Composable
    private fun ArtPicture(art: Art, modifier: Modifier) {
        val rim = rimBrush()
        when (art) {
            is Art.App -> TileImage(graph, art.id, modifier.size(430.dp, 258.dp), focus = { 1f })
            is Art.Person -> Avatar(art.profile, modifier.size(GLYPH.dp))
            is Art.Glyph -> Box(
                modifier.size(GLYPH.dp).drawWithCache {
                    val radius = GLYPH_CORNER.dp.toPx()
                    val fill = Brush.verticalGradient(listOf(art.hue.top, art.hue.bottom))
                    val stroke = Stroke(2.dp.toPx())
                    onDrawBehind {
                        focusShadow(radius, 1f)
                        drawRoundRect(fill, cornerRadius = CornerRadius(radius))
                        drawRoundRect(rim, cornerRadius = CornerRadius(radius), style = stroke)
                    }
                },
                contentAlignment = Alignment.Center,
            ) { TintIcon(art.icon, { Color.White }, Modifier.size(150.dp)) }
        }
    }

    /** Only the rows around the visible part exist, so long app lists open and scroll instantly. */
    @Composable
    private fun RowList(page: OpenPage, active: Boolean, top: Float) {
        val rows = page.rows
        val tops = remember(rows) { rowTops(rows) }
        if (rows.isEmpty()) return
        val index = page.index
        val height = 1080f - top
        val target = (tops[index] + ROW / 2 - height / 2).coerceIn(0f, (tops.last() - height).coerceAtLeast(0f))
        val scroll = remember { Animatable(target) }
        LaunchedEffect(target) { scroll.animateTo(target, Motion.scroll) }
        val background = LocalPalette.current.page
        Box(
            Modifier
                .offset((LIST_X - GUTTER).dp, top.dp)
                .size((ROW_WIDTH + GUTTER * 2).dp, height.dp)
                .clipToBounds()
                .drawWithCache {
                    // Rows melt into the page at both ends. Painting the page's own colour over
                    // them costs far less than masking the whole list.
                    val upper = lerp(background[0], background[1], top / 1080f)
                    val lower = background[1]
                    val edge = EDGE.dp.toPx()
                    val fadeTop = Brush.verticalGradient(listOf(upper, upper.copy(alpha = 0f)), 0f, edge)
                    val fadeBottom = Brush.verticalGradient(listOf(lower.copy(alpha = 0f), lower), size.height - edge, size.height)
                    onDrawWithContent {
                        drawContent()
                        drawRect(fadeTop, size = Size(size.width, edge), alpha = (scroll.value / EDGE).coerceIn(0f, 1f))
                        drawRect(
                            fadeBottom, Offset(0f, size.height - edge), Size(size.width, edge),
                            alpha = ((tops.last() - height - scroll.value) / EDGE).coerceIn(0f, 1f),
                        )
                    }
                },
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = -scroll.value.dp.toPx() }) {
                rows.forEachIndexed { i, row ->
                    if (tops[i + 1] < target - OVERSCAN || tops[i] > target + height + OVERSCAN) return@forEachIndexed
                    when (row) {
                        is Header -> key(row.title) { HeaderView(row, tops[i]) }
                        is Item -> key(row.key) { ItemView(page, row, tops[i], active && i == index) }
                    }
                }
            }
        }
    }

    /** Top of every row, plus the end of the list. */
    private fun rowTops(rows: List<Row>): FloatArray {
        val tops = FloatArray(rows.size + 1)
        var y = LIST_INSET
        rows.forEachIndexed { i, row ->
            tops[i] = y
            y += if (row is Header) HEADER else ROW_PITCH
        }
        tops[rows.size] = y + LIST_INSET
        return tops
    }

    @Composable
    private fun HeaderView(header: Header, y: Float) = Label(
        header.title.uppercase(), 23f, Modifier.offset((GUTTER + 28).dp, (y + 30).dp), FontWeight.SemiBold,
        LocalPalette.current.secondary,
    )

    @Composable
    private fun ItemView(page: OpenPage, item: Item, y: Float, focused: Boolean) {
        val palette = LocalPalette.current
        val focus = focusAsState(focused)
        val press = animateFloatAsState(if (focused && pressed) 1f else 0f, Motion.press)
        val value by remember(item) { derivedStateOf(item.value) }
        val checked by remember(item) { derivedStateOf(item.checked) }
        val rest = if (item.destructive) palette.destructive else palette.text
        val text = ColorProducer {
            lerp(rest, if (item.destructive) palette.destructive else palette.focusText, focus.value.coerceIn(0f, 1f))
        }
        val soft = ColorProducer { lerp(palette.secondary, Color(0x99000000), focus.value.coerceIn(0f, 1f)) }
        Row(
            Modifier
                .offset(GUTTER.dp, y.dp)
                .size(ROW_WIDTH.dp, ROW.dp)
                .graphicsLayer {
                    scaleX = 1f + 0.03f * focus.value - 0.015f * press.value
                    scaleY = scaleX
                }
                .drawBehind {
                    val corner = CornerRadius(ROW_CORNER.dp.toPx())
                    val lit = focus.value.coerceIn(0f, 1f)
                    focusShadow(corner.x, lit)
                    drawRoundRect(palette.rowFill, cornerRadius = corner, alpha = 1f - lit)
                    if (lit > 0f) drawRoundRect(palette.focusFill, cornerRadius = corner, alpha = lit)
                }
                .pointerInput(item) { detectTapGestures { onTap(page, item) } }
                .padding(horizontal = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (val lead = item.lead) {
                is Art.App -> TileImage(graph, lead.id, Modifier.padding(end = 22.dp).size(80.dp, 48.dp))
                is Art.Person -> Avatar(lead.profile, Modifier.padding(end = 22.dp).size(46.dp))
                else -> Unit
            }
            TintLabel(item.title, 29f, text, Modifier.weight(1f))
            value?.let { TintLabel(it, 29f, soft, Modifier.padding(start = 24.dp).widthIn(max = 400.dp)) }
            if (checked) TintIcon(R.drawable.ic_check, text, Modifier.padding(start = 20.dp).size(34.dp))
            if (item.chevron) TintIcon(R.drawable.ic_chevron_right, soft, Modifier.padding(start = 12.dp).size(30.dp))
        }
    }

    @Composable
    private fun BoxScope.DockHeader() {
        MiniDock(graph, dock, Modifier.align(Alignment.TopCenter).padding(top = DOCK_TOP.dp))
        val hint = when {
            dock.carriedId != null -> R.string.set_dock_hint_move
            dock.active -> R.string.set_dock_hint_pick
            graph.layout.dock.isEmpty() -> R.string.set_dock_empty
            else -> R.string.set_dock_hint_browse
        }
        Swap(hint) { id, visibility ->
            Label(
                graph.app.getString(id), 24f,
                Modifier
                    .offset(0.dp, (DOCK_TOP + MINI_DOCK_HEIGHT + 18).dp)
                    .fillMaxWidth()
                    .graphicsLayer { alpha = visibility() },
                color = LocalPalette.current.secondary, align = TextAlign.Center,
            )
        }
    }

    @Composable
    private fun BoxScope.CommandSteps() {
        val palette = LocalPalette.current
        val steps = remember { pages.adbSteps() }
        Column(Modifier.align(Alignment.TopCenter).padding(top = 190.dp).width(1280.dp)) {
            for (step in steps) {
                Label(step.title, 31f, weight = FontWeight.SemiBold)
                Label(step.text, 25f, Modifier.padding(top = 8.dp), color = palette.secondary, maxLines = 4)
                Column(
                    Modifier
                        .padding(top = 16.dp)
                        .fillMaxWidth()
                        .drawBehind { drawRoundRect(palette.rowFill, cornerRadius = CornerRadius(ROW_CORNER.dp.toPx())) }
                        .padding(horizontal = 28.dp, vertical = 16.dp),
                ) {
                    for (command in step.commands) {
                        BasicText(
                            command, Modifier.padding(vertical = 4.dp),
                            style = textStyle(25f, color = palette.text).copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                }
                Spacer(Modifier.height(38.dp))
            }
        }
    }

    private companion object {
        const val LIST_X = 1000f
        const val LIST_TOP = 168f
        const val LIST_INSET = 26f
        const val ROW_WIDTH = 830f
        const val ROW = 70f
        const val ROW_PITCH = 82f
        const val ROW_CORNER = 22f
        const val HEADER = 74f
        const val GUTTER = 60f
        const val EDGE = 48f

        /** Rows kept ready beyond the visible part, for the distance the scroll spring lags behind. */
        const val OVERSCAN = 330f

        const val ART_X = 500f
        const val ART_BOX = 360f
        const val GLYPH = 280f
        const val GLYPH_CORNER = 64f
        const val TEXT_WIDTH = 660f
        const val LIST_ART_CENTER = 460f

        const val DOCK_TOP = 156f
        const val DOCK_LIST_TOP = 380f
        const val DOCK_ART_CENTER = 610f
    }
}
