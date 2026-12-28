package dev.atv.launcher.ui.overlay

import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.Graph
import dev.atv.launcher.R
import dev.atv.launcher.data.Access
import dev.atv.launcher.data.NetworkKind
import dev.atv.launcher.data.Profile
import dev.atv.launcher.data.Sound
import dev.atv.launcher.data.SystemScreens
import dev.atv.launcher.data.Track
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.glass.GlassGroup
import dev.atv.launcher.ui.glass.captureGlass
import dev.atv.launcher.ui.glass.groupGlass
import dev.atv.launcher.ui.glass.rememberGlassGroup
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
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** What Control Center shows below its tabs. The sleep timer belongs to the general tab. */
private enum class Page(@param:DrawableRes val icon: Int = 0) {
    NowPlaying(R.drawable.ic_music),
    General(R.drawable.ic_control_center),
    Profiles,
    SleepTimer,
}

private enum class TileStyle { Large, Capsule, Round, Profile, Option, Transport }

/** One control. Positions are in points from the top-left corner of the area below the tabs. */
@Stable
private class Tile(
    val key: String,
    val style: TileStyle,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val label: String,
    val state: String? = null,
    @param:DrawableRes val icon: Int = 0,
    val lit: Boolean = false,
    val checked: Boolean = false,
    val profile: Profile? = null,
    val action: () -> Unit,
)

/**
 * Control Center as in tvOS 26: the clock turns into a row of tabs, and the controls are separate
 * pieces of glass floating over whatever is on screen.
 */
class ControlCenterOverlay(
    val graph: Graph,
    val actions: HostActions,
    val onSaver: () -> Unit,
    val onSettings: () -> Unit,
) : Overlay() {
    private var page by mutableStateOf(Page.General)

    /** Key of the focused control, or null while the tabs have focus. */
    private var focusedKey by mutableStateOf<String?>(null)
    private var pressed by mutableStateOf(false)

    private val notifications = graph.app.getSystemService(NotificationManager::class.java)
    private val search =
        SystemScreens.find(graph.app, Intent.ACTION_ASSIST, Intent.ACTION_SEARCH_LONG_PRESS, Intent.ACTION_VOICE_COMMAND)
    private val policyAccess =
        SystemScreens.find(graph.app, Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
    private val hasQuiet = policyAccess != null || notifications.isNotificationPolicyAccessGranted
    private var quiet by mutableStateOf(isQuiet())

    private val pages by derivedStateOf {
        listOfNotNull(Page.NowPlaying.takeIf { graph.nowPlaying.track != null }, Page.General, Page.Profiles)
    }
    private val tab get() = if (page == Page.SleepTimer) Page.General else page

    // Derived, so moving focus reuses the same tiles and only two of them recompose.
    private val content = Page.entries.associateWith { page -> derivedStateOf { build(page) } }
    private fun tiles(page: Page): List<Tile> = content.getValue(page).value

    private fun text(id: Int) = graph.app.getString(id)
    private fun plural(id: Int, count: Int) = graph.app.resources.getQuantityString(id, count, count)

    // Controls --------------------------------------------------------------------------------

    private fun build(page: Page): List<Tile> = when (page) {
        Page.General -> generalTiles()
        Page.SleepTimer -> timerTiles()
        Page.Profiles -> profileTiles()
        Page.NowPlaying -> transportTiles()
    }

    private class Control(
        val key: String,
        val icon: Int,
        val label: String,
        val state: String? = null,
        val lit: Boolean = false,
        val action: () -> Unit,
    )

    private fun generalTiles(): List<Tile> = buildList {
        val capsules = capsules()
        val rounds = rounds()
        val canLock = graph.accessVersion.let { Build.VERSION.SDK_INT >= 28 && Access.homeButton(graph.app) }
        add(
            Tile(
                "power", TileStyle.Large, 0f, 0f, WIDE, WIDE,
                label = text(if (canLock) R.string.cc_power_off else R.string.cc_sleep),
                icon = R.drawable.ic_power, action = ::sleep,
            ),
        )
        // The large tile takes up the left half of the first two rows.
        capsules.forEachIndexed { i, it ->
            val column = if (i < 2) 1 else i % 2
            val row = if (i < 2) i else 1 + i / 2
            add(
                Tile(
                    it.key, TileStyle.Capsule, column * PITCH * 2, row * PITCH, WIDE, UNIT,
                    it.label, it.state, it.icon, it.lit, action = it.action,
                ),
            )
        }
        val top = (1 + (capsules.size + 1) / 2) * PITCH
        rounds.forEachIndexed { i, it ->
            add(Tile(it.key, TileStyle.Round, i * PITCH, top, UNIT, UNIT, it.label, null, it.icon, it.lit, action = it.action))
        }
    }

    private fun capsules(): List<Control> = buildList {
        val system = graph.system
        val online = system.network != NetworkKind.None
        val (icon, name) = when (system.network) {
            NetworkKind.Wifi -> R.drawable.ic_wifi to R.string.cc_wifi
            NetworkKind.Ethernet -> R.drawable.ic_ethernet to R.string.cc_ethernet
            NetworkKind.Other -> R.drawable.ic_ethernet to R.string.cc_network
            NetworkKind.None -> R.drawable.ic_wifi_off to R.string.cc_wifi
        }
        val status = if (!online) R.string.cc_offline else if (system.vpn) R.string.cc_vpn else R.string.cc_connected
        add(Control(NETWORK, icon, text(name), text(status), lit = online) { open(Settings.ACTION_WIFI_SETTINGS) })
        if (hasQuiet) {
            add(Control("quiet", R.drawable.ic_moon, text(R.string.cc_do_not_disturb), lit = quiet, action = ::toggleQuiet))
        }
        val headphones = system.headphones
        add(
            Control(
                "audio", if (headphones != null) R.drawable.ic_headphones else R.drawable.ic_speaker,
                headphones ?: text(R.string.cc_tv_speakers), lit = headphones != null,
            ) { open(Settings.ACTION_SOUND_SETTINGS) },
        )
        val minutes = minutesLeft()
        add(
            Control(
                TIMER, R.drawable.ic_timer, text(if (minutes > 0) R.string.cc_sleep_in else R.string.cc_sleep_timer),
                if (minutes > 0) plural(R.plurals.cc_minutes_short, minutes) else null, lit = minutes > 0,
            ) { show(Page.SleepTimer, focus = OPTION + 0) },
        )
        if (!hasQuiet) add(saver())
        add(Control("settings", R.drawable.ic_home, text(R.string.cc_launcher_settings)) { closeThen(onSettings) })
        add(Control("tv", R.drawable.ic_settings, text(R.string.cc_tv_settings)) { open() })
    }

    private fun rounds(): List<Control> = buildList {
        val gamepad = graph.system.controller
        add(
            Control(
                "remotes", if (gamepad) R.drawable.ic_gamepad else R.drawable.ic_tv_remote,
                text(if (gamepad) R.string.cc_controllers else R.string.cc_remotes),
            ) { open(Settings.ACTION_BLUETOOTH_SETTINGS) },
        )
        add(
            Control("accessibility", R.drawable.ic_accessibility, text(R.string.cc_accessibility)) {
                open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            },
        )
        if (search != null) {
            add(Control("search", R.drawable.ic_search, text(R.string.cc_search)) { if (actions.open(search)) close() })
        }
        if (hasQuiet) add(saver())
    }

    /** Takes the capsule next to the sleep timer when Do Not Disturb is missing, else a round button. */
    private fun saver() = Control("saver", R.drawable.ic_sparkles, text(R.string.cc_screen_saver)) { closeThen(onSaver) }

    private fun timerTiles(): List<Tile> = TIMER_MINUTES.mapIndexed { i, minutes ->
        Tile(
            OPTION + i, TileStyle.Option, OPTION_INSET, OPTIONS_TOP + i * OPTION_PITCH, WIDTH - OPTION_INSET * 2, OPTION_HEIGHT,
            label = when {
                minutes == 0 -> text(if (graph.sleepAt > 0) R.string.cc_cancel_timer else R.string.cc_off)
                minutes % 60 == 0 -> plural(R.plurals.cc_hours, minutes / 60)
                else -> plural(R.plurals.cc_minutes, minutes)
            },
            checked = minutes == 0 && graph.sleepAt == 0L,
        ) {
            graph.setSleepTimer(minutes)
            show(Page.General, focus = TIMER)
        }
    }

    private fun profileTiles(): List<Tile> {
        fun at(i: Int, key: String, label: String, icon: Int, profile: Profile?, action: () -> Unit) = Tile(
            key, TileStyle.Profile, (i % 2) * PITCH * 2, (i / 2) * PROFILE_PITCH, WIDE, PROFILE_HEIGHT, label,
            icon = icon, checked = profile?.id == graph.settings.profileId, profile = profile, action = action,
        )
        val profiles = graph.settings.profiles
        return profiles.mapIndexed { i, profile ->
            at(i, profile.id, profile.name, 0, profile) {
                if (profile.id != graph.settings.profileId) graph.switchProfile(profile.id)
                close()
            }
        } + at(profiles.size, "manage", text(R.string.cc_manage_profiles), R.drawable.ic_user_plus, null) { closeThen(onSettings) }
    }

    private fun transportTiles(): List<Tile> {
        val playing = graph.nowPlaying.track?.playing == true
        fun button(i: Int, key: String, icon: Int, action: () -> Unit) = Tile(
            key, TileStyle.Transport, WIDTH / 2 + (i - 1) * TRANSPORT_PITCH - TRANSPORT / 2, TRANSPORT_TOP, TRANSPORT, TRANSPORT,
            label = "", icon = icon, action = action,
        )
        return listOf(
            button(0, "previous", R.drawable.ic_previous) { graph.nowPlaying.previous() },
            button(1, PLAY, if (playing) R.drawable.ic_pause else R.drawable.ic_play) { graph.nowPlaying.togglePlay() },
            button(2, "next", R.drawable.ic_next) { graph.nowPlaying.next() },
        )
    }

    private fun open(vararg screens: String) {
        if (actions.open(SystemScreens.open(graph.app, *screens))) close()
    }

    private fun closeThen(next: () -> Unit) {
        close()
        next()
    }

    private fun sleep() {
        close()
        val asleep = graph.sleepNow()
        if (!asleep && Build.VERSION.SDK_INT >= 28) actions.toast(text(R.string.cc_sleep_needs_service))
    }

    private fun isQuiet() = notifications.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL

    private fun toggleQuiet() {
        if (!notifications.isNotificationPolicyAccessGranted) {
            if (policyAccess != null && actions.open(policyAccess)) close()
            return
        }
        quiet = !quiet
        notifications.setInterruptionFilter(
            if (quiet) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL,
        )
    }

    /** Reading the clock makes this update every minute. */
    private fun minutesLeft(): Int = graph.system.clock.let {
        val left = graph.sleepAt - SystemClock.uptimeMillis()
        if (left <= 0) 0 else ((left + 59_999) / 60_000).toInt()
    }

    // Remote ----------------------------------------------------------------------------------

    private fun show(next: Page, focus: String?) {
        page = next
        focusedKey = focus
    }

    private fun focused(): Tile? = focusedKey?.let { key -> tiles(page).firstOrNull { it.key == key } }

    override fun onMove(dir: Dir, repeat: Boolean) {
        val from = focused()
        val moved = if (from == null) moveTabs(dir) else moveTiles(from, dir)
        if (moved) graph.sounds.play(Sound.Move) else if (!repeat) graph.sounds.play(Sound.Edge)
    }

    private fun moveTabs(dir: Dir): Boolean {
        if (dir == Dir.Up) return false
        if (dir == Dir.Down) {
            val tiles = tiles(page)
            val entry = when (page) {
                Page.NowPlaying -> PLAY
                Page.Profiles -> graph.settings.profileId
                else -> NETWORK
            }
            focusedKey = (tiles.firstOrNull { it.key == entry } ?: tiles.first()).key
            return true
        }
        val next = pages.getOrNull(pages.indexOf(tab) + dir.dx) ?: return false
        show(next, focus = null)
        return true
    }

    private fun moveTiles(from: Tile, dir: Dir): Boolean {
        val next = nearest(from, dir)
        if (next == null && (dir != Dir.Up || page == Page.SleepTimer)) return false
        focusedKey = next?.key
        return true
    }

    /** The closest control in that direction, preferring those straight ahead. */
    private fun nearest(from: Tile, dir: Dir): Tile? = tiles(page).filter { to ->
        when (dir) {
            Dir.Left -> to.x + to.width <= from.x
            Dir.Right -> to.x >= from.x + from.width
            Dir.Up -> to.y + to.height <= from.y
            Dir.Down -> to.y >= from.y + from.height
        }
    }.minByOrNull { to ->
        val dx = abs(to.x + to.width / 2 - from.x - from.width / 2)
        val dy = abs(to.y + to.height / 2 - from.y - from.height / 2)
        val ahead = if (dir.dx != 0) to.y < from.y + from.height && from.y < to.y + to.height
        else to.x < from.x + from.width && from.x < to.x + to.width
        val distance = if (dir.dx != 0) dx * 2 + dy else dy * 2 + dx
        if (ahead) distance else distance + 10_000f
    }

    override fun onSelectDown() {
        pressed = true
    }

    override fun onSelectCancel() {
        pressed = false
    }

    override fun onSelect() {
        pressed = false
        val tile = focused() ?: return
        graph.sounds.play(Sound.Select)
        tile.action()
    }

    override fun onPlayPause() = graph.nowPlaying.togglePlay()

    override fun onBack() {
        graph.sounds.play(Sound.Back)
        if (page == Page.SleepTimer) show(Page.General, focus = TIMER) else close()
    }

    private fun onTap(tile: Tile) {
        focusedKey = tile.key
        onSelect()
    }

    // Drawing ---------------------------------------------------------------------------------

    @Composable
    override fun Content(backdrop: Backdrop?) {
        val glass = rememberGlassGroup(backdrop)
        val scrim = LocalPalette.current.scrim
        if (page == Page.NowPlaying && graph.nowPlaying.track == null) {
            LaunchedEffect(Unit) { show(Page.General, focus = null) }
        }
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(scrim, alpha = 0.38f * presence.value.coerceIn(0f, 1f)) }
                .pointerInput(Unit) { detectTapGestures { close() } },
        )
        Box(Modifier.offset(LEFT.dp, TOP.dp).size(WIDTH.dp, (HEIGHT - TOP).dp).captureGlass(glass)) {
            // Everything grows out of the clock in the corner and shrinks back into it.
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    val t = presence.value
                    alpha = t.coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    if (!graph.settings.reduceMotion) {
                        transformOrigin = TransformOrigin(1f, 0f)
                        scaleX = lerp(0.72f, 1f, t)
                        scaleY = scaleX
                    }
                },
            ) {
                Swap(page, Motion.overlayIn) { shown, visibility -> PageContent(shown, visibility, glass) }
            }
        }
        TabRow()
    }

    @Composable
    private fun PageContent(shown: Page, visibility: () -> Float, glass: GlassGroup?) {
        // Tabs slide the way they are arranged; the sleep timer opens in place.
        val side = if (shown == Page.SleepTimer) 0 else shown.compareTo(tab).coerceIn(-1, 1)
        val slide = remember { SlideSide() }.apply { if (side != 0) value = side }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val t = visibility()
                // One page is gone before the other appears, so their labels never overlap.
                alpha = ((t - 0.4f) / 0.6f).coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
                if (!graph.settings.reduceMotion) {
                    translationX = slide.value * (1f - t) * 60.dp.toPx()
                    transformOrigin = TransformOrigin(1f, 0f)
                    scaleX = lerp(0.94f, 1f, t)
                    scaleY = scaleX
                }
            },
        ) {
            when (shown) {
                Page.SleepTimer -> TimerPanel(glass)
                Page.NowPlaying -> graph.nowPlaying.track?.let { NowPlayingPanel(it, glass) }
                else -> Unit
            }
            val focus = focusedKey.takeIf { shown == page && !closing }
            for (tile in tiles(shown)) key(tile.key) { TileView(tile, tile.key == focus, glass) }
        }
    }

    /** Which way a page slides out; remembered so it does not flip once the page is gone. */
    private class SlideSide(var value: Int = 0)

    @Composable
    private fun TabRow() {
        val palette = LocalPalette.current
        val date = remember(graph.system.clock) {
            DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM"), Date()).toString()
        }
        val present = Modifier.graphicsLayer {
            alpha = presence.value.coerceIn(0f, 1f)
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        Row(
            Modifier.offset(0.dp, (TAB_CENTER - TAB / 2).dp).requiredWidth(1871.dp).height(TAB.dp).then(present),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label(date, 25f, color = palette.secondary)
            Label(graph.system.clock, 25f, Modifier.padding(start = 14.dp, end = 12.dp))
            for (page in pages) key(page) { TabView(page, page == tab, page == tab && focusedKey == null) }
        }
    }

    @Composable
    private fun TabView(page: Page, selected: Boolean, focused: Boolean) {
        val palette = LocalPalette.current
        val focus = focusAsState(focused)
        val chosen = focusAsState(selected)
        val tint = ColorProducer { lerp(palette.text, palette.focusText, focus.value.coerceIn(0f, 1f)) }
        Box(
            Modifier
                .padding(start = 6.dp)
                .size(TAB.dp)
                .drawBehind {
                    drawCircle(palette.text, alpha = 0.16f * chosen.value.coerceIn(0f, 1f))
                    if (page != Page.Profiles) drawCircle(Color.White, alpha = focus.value.coerceIn(0f, 1f))
                    else drawRing(Color.White, focus.value)
                }
                .pointerInput(page) { detectTapGestures { show(page, focus = null) } },
            contentAlignment = Alignment.Center,
        ) {
            if (page == Page.Profiles) Avatar(graph.settings.profile, Modifier.size(42.dp))
            else TintIcon(page.icon, tint, Modifier.size(30.dp))
        }
    }

    private fun DrawScope.drawRing(color: Color, amount: Float) {
        if (amount <= 0f) return
        val stroke = 4.dp.toPx()
        drawCircle(color, size.minDimension / 2 - stroke / 2, alpha = amount.coerceIn(0f, 1f), style = Stroke(stroke))
    }

    @Composable
    private fun TileView(tile: Tile, focused: Boolean, glass: GlassGroup?) {
        val focus = focusAsState(focused)
        val press = animateFloatAsState(if (focused && pressed) 1f else 0f, Motion.press)
        val radius = when (tile.style) {
            TileStyle.Large -> 50f
            TileStyle.Option -> 26f
            else -> tile.height / 2
        }
        val placed = Modifier
            .offset(tile.x.dp, tile.y.dp)
            .size(tile.width.dp, tile.height.dp)
            .graphicsLayer {
                scaleX = 1f + growth(tile.style) * focus.value - 0.04f * press.value
                scaleY = scaleX
            }
        if (tile.style == TileStyle.Profile) {
            ProfileTile(tile, focus::value, placed.pointerInput(tile) { detectTapGestures { onTap(tile) } }, glass)
            return
        }
        val surface = when (tile.style) {
            TileStyle.Option -> Modifier.clip(RoundedCornerShape(radius.dp))
            TileStyle.Transport -> Modifier.clip(RoundedCornerShape(radius.dp))
                .drawBehind { drawRect(Color.White, alpha = 0.10f) }
            else -> Modifier.groupGlass(glass, tile.x.dp, tile.y.dp, radius.dp)
        }
        Box(
            placed
                .drawBehind { focusShadow(radius.dp.toPx(), focus.value) }
                .then(surface)
                .drawBehind { drawRect(Color.White, alpha = focus.value.coerceIn(0f, 1f)) }
                .pointerInput(tile) { detectTapGestures { onTap(tile) } },
        ) {
            TileFace(tile, focus::value)
        }
        if (tile.style == TileStyle.Round) RoundCaption(tile, focus::value)
    }

    @Composable
    private fun TileFace(tile: Tile, focus: () -> Float) {
        val palette = LocalPalette.current
        val text = ColorProducer { lerp(palette.text, palette.focusText, focus().coerceIn(0f, 1f)) }
        val soft = ColorProducer { lerp(palette.secondary, Color(0x99000000), focus().coerceIn(0f, 1f)) }
        val glyph = if (!tile.lit) text
        else ColorProducer { lerp(if (palette.dark) LIT else LIT_ON_WHITE, LIT_ON_WHITE, focus().coerceIn(0f, 1f)) }
        when (tile.style) {
            TileStyle.Large -> Column(
                Modifier.fillMaxSize().padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                TintIcon(tile.icon, glyph, Modifier.padding(top = 34.dp).size(112.dp))
                TintLabel(tile.label, 25f, text)
            }
            TileStyle.Capsule -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                TintIcon(tile.icon, glyph, Modifier.padding(start = 28.dp).size(42.dp))
                Column(Modifier.padding(start = 18.dp, end = 22.dp)) {
                    TintLabel(tile.label, 23f, text, maxLines = if (tile.state == null) 2 else 1)
                    if (tile.state != null) TintLabel(tile.state, 21f, soft)
                }
            }
            TileStyle.Round, TileStyle.Transport ->
                TintIcon(tile.icon, glyph, Modifier.align(tile.height * 0.45f, tile.height))
            else -> Row(
                Modifier.fillMaxSize().padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TintLabel(tile.label, 27f, text)
                if (tile.checked) TintIcon(R.drawable.ic_check, text, Modifier.size(28.dp))
            }
        }
    }

    /** Centres a square of [side] points in a square tile of [tile] points. */
    private fun Modifier.align(side: Float, tile: Float) =
        offset(((tile - side) / 2).dp, ((tile - side) / 2).dp).size(side.dp)

    /** Round buttons only have room for a glyph; their name appears below while focused. */
    @Composable
    private fun RoundCaption(tile: Tile, focus: () -> Float) = Label(
        tile.label, 21f,
        Modifier
            .offset((tile.x + (tile.width - CAPTION) / 2).dp, (tile.y + tile.height + 16).dp)
            .requiredWidth(CAPTION.dp)
            .graphicsLayer {
                alpha = focus().coerceIn(0f, 1f)
                translationY = (1f - focus()) * -8.dp.toPx()
            },
        align = TextAlign.Center, shadow = LocalPalette.current.dark,
    )

    @Composable
    private fun ProfileTile(tile: Tile, focus: () -> Float, modifier: Modifier, glass: GlassGroup?) {
        val palette = LocalPalette.current
        val inset = (tile.width - AVATAR) / 2
        val name = ColorProducer { lerp(palette.secondary, palette.text, focus().coerceIn(0f, 1f)) }
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .size(AVATAR.dp)
                    .drawBehind {
                        focusShadow(size.width / 2, focus())
                        val ring = 10.dp.toPx() * focus()
                        if (ring > 0f) drawCircle(Color.White, size.width / 2 + ring)
                    },
            ) {
                if (tile.profile != null) {
                    Avatar(tile.profile, Modifier.fillMaxSize())
                } else {
                    val glyph = ColorProducer { lerp(palette.text, palette.focusText, focus().coerceIn(0f, 1f)) }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .groupGlass(glass, (tile.x + inset).dp, tile.y.dp, (AVATAR / 2).dp)
                            .drawBehind { drawRect(Color.White, alpha = focus().coerceIn(0f, 1f)) },
                    ) { TintIcon(tile.icon, glyph, Modifier.align(72f, AVATAR)) }
                }
                if (tile.checked) CheckBadge(Modifier.align(Alignment.TopEnd))
            }
            Spacer(Modifier.height(20.dp))
            TintLabel(tile.label, 25f, name, align = TextAlign.Center)
        }
    }

    @Composable
    private fun CheckBadge(modifier: Modifier) = Box(
        modifier.size(42.dp).drawBehind { drawCircle(BADGE) },
        contentAlignment = Alignment.Center,
    ) { TintIcon(R.drawable.ic_check, { Color.White }, Modifier.size(26.dp)) }

    @Composable
    private fun TimerPanel(glass: GlassGroup?) {
        val minutes = minutesLeft()
        Row(
            Modifier
                .size(WIDTH.dp, (OPTIONS_TOP + TIMER_MINUTES.size * OPTION_PITCH + 8).dp)
                .groupGlass(glass, 0.dp, 0.dp, 42.dp)
                .padding(horizontal = 38.dp)
                .height(OPTIONS_TOP.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Label(text(R.string.cc_sleep_timer), 27f, Modifier.padding(top = 24.dp), FontWeight.SemiBold)
            if (minutes > 0) {
                Label(
                    plural(R.plurals.cc_minutes_left, minutes), 23f, Modifier.padding(top = 27.dp),
                    color = LocalPalette.current.secondary,
                )
            }
        }
    }

    @Composable
    private fun NowPlayingPanel(track: Track, glass: GlassGroup?) {
        val palette = LocalPalette.current
        val app = remember(track.packageName, graph.apps) {
            graph.apps.values.firstOrNull { it.packageName == track.packageName }?.label.orEmpty()
        }
        Box(Modifier.size(WIDTH.dp, PLAYER_HEIGHT.dp).groupGlass(glass, 0.dp, 0.dp, 42.dp)) {
            val frame = Modifier.offset(26.dp, 26.dp).size(ART.dp).clip(RoundedCornerShape(18.dp))
            if (track.art != null) {
                Image(track.art, null, frame, contentScale = ContentScale.Crop)
            } else {
                Box(frame.drawBehind { drawRect(palette.rowFill) }, contentAlignment = Alignment.Center) {
                    TintIcon(R.drawable.ic_music, { palette.secondary }, Modifier.size(56.dp))
                }
            }
            Column(
                Modifier.offset((26 + ART + 22).dp, 26.dp).size((WIDTH - ART - 74).dp, ART.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Label(track.title, 27f, weight = FontWeight.SemiBold, maxLines = 2)
                if (track.artist.isNotBlank()) Label(track.artist, 23f, Modifier.padding(top = 4.dp), color = palette.secondary)
                if (app.isNotBlank()) Label(app, 20f, Modifier.padding(top = 6.dp), color = palette.secondary)
            }
        }
    }

    private companion object {
        // Measured from tvOS 26: a grid of round units, two of which make a capsule.
        const val UNIT = 104f
        const val PITCH = 122f
        const val WIDE = UNIT + PITCH
        const val WIDTH = PITCH * 3 + UNIT
        const val LEFT = 1871f - WIDTH
        const val TOP = 137f
        const val HEIGHT = 1080f
        const val TAB = 60f
        const val TAB_CENTER = 83f

        const val CAPTION = 320f

        const val AVATAR = 172f
        const val PROFILE_PITCH = 250f
        const val PROFILE_HEIGHT = 226f

        const val OPTION_INSET = 14f
        const val OPTION_HEIGHT = 66f
        const val OPTION_PITCH = 72f
        const val OPTIONS_TOP = 78f

        const val ART = 128f
        const val TRANSPORT = 88f
        const val TRANSPORT_PITCH = 124f
        const val TRANSPORT_TOP = 184f
        const val PLAYER_HEIGHT = 300f

        const val NETWORK = "network"
        const val TIMER = "timer"
        const val PLAY = "play"
        const val OPTION = "option"
        val TIMER_MINUTES = listOf(0, 15, 30, 45, 60, 120)

        val LIT = Color(0xFF3CD3FE)
        val LIT_ON_WHITE = Color(0xFF0A84FF)
        val BADGE = Color(0xFF30D158)

        fun growth(style: TileStyle) = when (style) {
            TileStyle.Large -> 0.05f
            TileStyle.Option -> 0.03f
            TileStyle.Capsule -> 0.07f
            else -> 0.10f
        }
    }
}
