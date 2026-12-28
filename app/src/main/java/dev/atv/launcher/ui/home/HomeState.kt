package dev.atv.launcher.ui.home

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import dev.atv.launcher.Graph
import dev.atv.launcher.R
import dev.atv.launcher.data.AppEntry
import dev.atv.launcher.data.ShelfStyle
import dev.atv.launcher.data.Sound
import dev.atv.launcher.data.toIntent
import dev.atv.launcher.model.AppItem
import dev.atv.launcher.model.FolderItem
import dev.atv.launcher.model.HomeItem
import dev.atv.launcher.model.ShelfItem
import dev.atv.launcher.model.Slot
import dev.atv.launcher.model.Zone
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.RemoteTarget
import dev.atv.launcher.ui.overlay.ConfirmOverlay
import dev.atv.launcher.ui.overlay.ControlCenterOverlay
import dev.atv.launcher.ui.overlay.FolderOverlay
import dev.atv.launcher.ui.overlay.HostActions
import dev.atv.launcher.ui.overlay.MenuEntry
import dev.atv.launcher.ui.overlay.MenuOverlay
import dev.atv.launcher.ui.overlay.OverlayStack
import dev.atv.launcher.ui.overlay.SaverOverlay
import dev.atv.launcher.ui.overlay.SwitcherOverlay
import dev.atv.launcher.ui.overlay.TextPromptOverlay
import dev.atv.launcher.ui.settings.SettingsOverlay
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** Which part of the Home Screen has focus. */
enum class Area {
    /** An icon in the dock or grid ([HomeState.focusedId]). */
    Icons,

    /** A card in the Top Shelf row above the dock ([HomeState.shelfIndex]). */
    Cards,

    /** The full-screen Top Shelf, with the dock out of the way. */
    FullShelf,

    /** The clock and profile pill that opens Control Center. */
    Status,
}

/** An app opening out of (or closing back into) [from], a rectangle in 1920x1080 points. */
@Stable
class LaunchZoom(val id: String, from: Rect, corner: Float) {
    var from by mutableStateOf(from)
    var corner by mutableFloatStateOf(corner)
    val progress = Animatable(0f)
}

/**
 * All Home Screen behaviour: focus, scrolling, rearranging, menus and launching. The UI only
 * observes this; animated values are read while drawing.
 */
@Stable
class HomeState(
    val graph: Graph,
    private val scope: CoroutineScope,
    val actions: HostActions,
) : RemoteTarget {
    val overlays = OverlayStack()
    private val settings get() = graph.settings
    val layout get() = graph.layout
    var metrics by mutableStateOf(HomeMetrics(settings.iconSize))
        private set

    var area by mutableStateOf(Area.Icons)
        private set
    var focusedId by mutableStateOf<String?>(null)
        private set

    /** The dock app whose content fills the Top Shelf; keeps its value while in the grid. */
    var shelfId by mutableStateOf<String?>(null)
        private set
    var shelfIndex by mutableIntStateOf(0)
        private set

    /** Highlighted button in the full-screen shelf: 0 plays, 1 opens the app. */
    var shelfButton by mutableIntStateOf(0)
        private set

    /** -1, 0 or 1: which way the last full-screen page turn went. */
    var shelfDirection by mutableIntStateOf(0)
        private set

    var editing by mutableStateOf(false)
        private set
    var carriedId by mutableStateOf<String?>(null)
        private set

    /** 0 = Top Shelf visible, 1 = scrolled to the grid. */
    val page = Animatable(0f)

    /** Rows of the grid scrolled past the top. */
    val scroll = Animatable(0f)

    /** 0 = dock visible, 1 = dock out of the way for the full-screen shelf. */
    val full = Animatable(0f)

    /** 1 while a Top Shelf card has focus. */
    val cards = Animatable(0f)

    /** 1 while the clock pill has focus. */
    val status = Animatable(0f)

    /** Seconds, advancing only while icons jiggle. */
    var jiggleTime by mutableFloatStateOf(0f)

    /** 1 while editing; fades the jiggle in and out. */
    val jiggle = Animatable(0f)

    var zoom by mutableStateOf<LaunchZoom?>(null)
        private set

    val shelfItems: List<ShelfItem> get() = graph.shelfFor(shelfId)
    val shelfItem: ShelfItem? get() = shelfItems.let { it.getOrNull(shelfIndex) ?: it.firstOrNull() }

    /** Cards appear above the dock in the Continue Watching style. */
    val showsCards: Boolean
        get() = settings.shelfStyle == ShelfStyle.ContinueWatching && shelfItems.isNotEmpty()

    private val motions = HashMap<String, TileMotion>()
    private var lastFocusedMotion: String? = null
    private var launchJob: Job? = null

    /** From pressing OK until the app has taken over (or failed to); input is ignored meanwhile. */
    private var launching = false

    /** Set by the activity: false while another app is in front. */
    var resumed = false

    fun motion(id: String): TileMotion = motions.getOrPut(id) {
        val (column, row) = position(layout.slotOf(id) ?: Slot(Zone.Grid, 0))
        TileMotion(scope, column, row, id.hashCode())
    }

    private fun position(slot: Slot): Pair<Float, Float> =
        if (slot.zone == Zone.Dock) slot.index.toFloat() to 0f
        else (slot.index % metrics.columns).toFloat() to 1f + slot.index / metrics.columns

    /** Where the tile is drawn right now, at its focused size, in points. */
    fun tileRect(id: String): Rect {
        val m = metrics
        val motion = motion(id)
        val scale = lerp(1f, m.focusScale, motion.focus.value)
        val cx = m.x(motion.column.value) + m.iconWidth / 2
        val cy = m.y(motion.row.value, page.value, scroll.value) + m.iconHeight / 2
        val w = m.iconWidth * scale / 2
        val h = m.iconHeight * scale / 2
        return Rect(cx - w, cy - h, cx + w, cy + h)
    }

    // Reacting to data ------------------------------------------------------------------------

    /** Called whenever the layout or icon size changed; slides icons to their new places. */
    fun onLayoutChanged(animate: Boolean) {
        if (metrics.columns != settings.iconSize.columns) metrics = HomeMetrics(settings.iconSize)
        val ids = HashSet<String>()
        layout.dock.forEachIndexed { i, item -> ids += item.id; place(item, Slot(Zone.Dock, i), animate) }
        layout.grid.forEachIndexed { i, item -> ids += item.id; place(item, Slot(Zone.Grid, i), animate) }
        motions.keys.retainAll(ids)

        if (focusedId !in ids) {
            carriedId = null
            focusedId = layout.dock.firstOrNull()?.id ?: layout.grid.firstOrNull()?.id
        }
        if (shelfId == null || layout.dock.none { it.id == shelfId }) {
            shelfId = layout.dock.firstOrNull()?.id
            shelfIndex = 0
        }
        syncFocus(null)
        syncScroll()
    }

    private fun place(item: HomeItem, slot: Slot, animate: Boolean) {
        val (column, row) = position(slot)
        motion(item.id).moveTo(column, row, animate && !settings.reduceMotion)
    }

    fun onShelvesChanged() {
        val size = shelfItems.size
        if (shelfIndex >= size) shelfIndex = (size - 1).coerceAtLeast(0)
        if (size == 0 && (area == Area.Cards || area == Area.FullShelf)) enter(Area.Icons)
    }

    // Focus -----------------------------------------------------------------------------------

    fun isFocused(id: String) = area == Area.Icons && focusedId == id

    private fun focusItem(id: String, from: Dir?) {
        focusedId = id
        area = Area.Icons
        if (layout.slotOf(id)?.zone == Zone.Dock && shelfId != id) {
            shelfId = id
            shelfIndex = 0
        }
        syncFocus(from)
        syncScroll()
    }

    /** Pointer or touch support: hovering an icon focuses it, like a remote would. */
    fun focusFromPointer(id: String) {
        if (overlays.isEmpty && carriedId == null && !isFocused(id)) focusItem(id, null)
    }

    private fun enter(next: Area) {
        area = next
        syncFocus(null)
        syncScroll()
    }

    private fun syncFocus(from: Dir?) {
        val now = focusedId.takeIf { area == Area.Icons }
        if (now != lastFocusedMotion) {
            lastFocusedMotion?.let { motions[it]?.unfocus() }
            now?.let { motion(it).focus(from, tilt = !settings.reduceMotion) }
            lastFocusedMotion = now
        }
        animate(cards, if (area == Area.Cards) 1f else 0f)
        animate(full, if (area == Area.FullShelf) 1f else 0f)
        animate(status, if (area == Area.Status) 1f else 0f)
    }

    private fun syncScroll() {
        val slot = focusedId?.let(layout::slotOf)
        val inGrid = area == Area.Icons && slot?.zone == Zone.Grid
        val rows = (layout.grid.size + metrics.columns - 1) / metrics.columns
        val row = if (inGrid) slot!!.index / metrics.columns else 0
        // Keep one more row visible below the focused one whenever there is one.
        val first = (row - (metrics.visibleRows - 2).coerceAtLeast(0))
            .coerceIn(0, (rows - metrics.visibleRows).coerceAtLeast(0))
        animate(page, if (inGrid) 1f else 0f)
        animate(scroll, if (inGrid) first.toFloat() else 0f)
    }

    private fun animate(value: Animatable<Float, *>, target: Float) {
        if (value.targetValue == target) return
        scope.launch { value.animateTo(target, Motion.scroll) }
    }

    private fun nudge(dir: Dir) {
        graph.sounds.play(Sound.Edge)
        if (area == Area.Icons && !settings.reduceMotion) focusedId?.let { motion(it).nudge(dir) }
    }

    override fun onMove(dir: Dir, repeat: Boolean) {
        if (launching) return
        val moved = when (area) {
            Area.Icons -> if (carriedId != null) carry(dir) else moveIcons(dir)
            Area.Cards -> moveCards(dir)
            Area.FullShelf -> moveFullShelf(dir)
            Area.Status -> if (dir == Dir.Down || dir == Dir.Left) {
                enter(Area.Icons)
                true
            } else false
        }
        if (moved) graph.sounds.play(Sound.Move) else if (!repeat) nudge(dir)
    }

    private fun moveIcons(dir: Dir): Boolean {
        val slot = focusedId?.let(layout::slotOf) ?: return false
        if (slot.zone == Zone.Dock && dir == Dir.Up) {
            if (editing) return false
            enter(if (showsCards) Area.Cards else if (shelfItems.isNotEmpty()) Area.FullShelf else Area.Status)
            return true
        }
        val target = neighbour(slot, dir) ?: return false
        val item = layout.itemAt(target) ?: return false
        focusItem(item.id, dir)
        return true
    }

    /** The occupied slot next to [slot], or null at an edge. */
    private fun neighbour(slot: Slot, dir: Dir): Slot? {
        val columns = metrics.columns
        val dockLast = layout.dock.lastIndex
        val gridLast = layout.grid.lastIndex
        return if (slot.zone == Zone.Dock) when (dir) {
            Dir.Left -> Slot(Zone.Dock, slot.index - 1).takeIf { slot.index > 0 }
            Dir.Right -> Slot(Zone.Dock, slot.index + 1).takeIf { slot.index < dockLast }
            Dir.Down -> Slot(Zone.Grid, slot.index.coerceAtMost(gridLast)).takeIf { gridLast >= 0 }
            Dir.Up -> null
        } else {
            val column = slot.index % columns
            when (dir) {
                Dir.Left -> Slot(Zone.Grid, slot.index - 1).takeIf { column > 0 }
                Dir.Right -> Slot(Zone.Grid, slot.index + 1).takeIf { column < columns - 1 && slot.index < gridLast }
                Dir.Up -> if (slot.index >= columns) Slot(Zone.Grid, slot.index - columns)
                else Slot(Zone.Dock, column.coerceAtMost(dockLast)).takeIf { dockLast >= 0 }
                Dir.Down -> when {
                    slot.index + columns <= gridLast -> Slot(Zone.Grid, slot.index + columns)
                    slot.index / columns < gridLast / columns -> Slot(Zone.Grid, gridLast)
                    else -> null
                }
            }
        }
    }

    private fun moveCards(dir: Dir): Boolean = when (dir) {
        Dir.Left -> (shelfIndex > 0).also { if (it) shelfIndex-- }
        Dir.Right -> (shelfIndex < shelfItems.lastIndex).also { if (it) shelfIndex++ }
        Dir.Down -> true.also { enter(Area.Icons) }
        Dir.Up -> true.also {
            shelfButton = 0
            shelfDirection = 0
            enter(Area.FullShelf)
        }
    }

    private fun moveFullShelf(dir: Dir): Boolean = when (dir) {
        Dir.Left -> when {
            shelfButton > 0 -> true.also { shelfButton-- }
            shelfIndex > 0 -> true.also { turnPage(-1) }
            else -> false
        }
        Dir.Right -> when {
            shelfButton < 1 -> true.also { shelfButton++ }
            shelfIndex < shelfItems.lastIndex -> true.also { turnPage(1) }
            else -> false
        }
        Dir.Down -> true.also { enter(if (showsCards) Area.Cards else Area.Icons) }
        Dir.Up -> true.also { enter(Area.Status) }
    }

    private fun turnPage(by: Int) {
        shelfDirection = by
        shelfButton = 0
        shelfIndex += by
    }

    // Selecting -------------------------------------------------------------------------------

    override fun onSelectDown() {
        if (area == Area.Icons) focusedId?.let { motion(it).press() }
    }

    override fun onSelectCancel() {
        focusedId?.let { motion(it).release() }
    }

    override fun onSelect() {
        onSelectCancel()
        if (launching) return
        graph.sounds.play(Sound.Select)
        when (area) {
            Area.Icons -> {
                val id = focusedId ?: return
                if (editing) {
                    if (carriedId == null) pickUp(id) else drop()
                } else openItem(id)
            }
            Area.Cards -> shelfItem?.let(::play)
            Area.FullShelf -> if (shelfButton == 0) shelfItem?.let(::play) else shelfId?.let(::openItem)
            Area.Status -> openControlCenter()
        }
    }

    override fun onHoldSelect(): Boolean {
        onSelectCancel()
        if (launching) return false
        when (area) {
            Area.Icons -> {
                val id = focusedId ?: return false
                if (carriedId != null) return false
                openItemMenu(id)
            }
            Area.Cards, Area.FullShelf -> openShelfMenu(shelfItem ?: return false)
            Area.Status -> return false
        }
        graph.sounds.play(Sound.Select)
        return true
    }

    override fun onPlayPause() {
        if (editing) {
            if (carriedId != null) drop()
            focusedId?.let(::openItemMenu)
        } else if (area != Area.Icons || focusedId == shelfId) {
            shelfItem?.let(::play)
        }
    }

    override fun onMenu() {
        if (!editing) openControlCenter()
    }

    override fun onHoldBack() {
        if (!editing) openControlCenter()
    }

    /** Like the Menu button on tvOS: step out, then to the first dock app, then screen saver. */
    override fun onBack() {
        if (launching) return
        graph.sounds.play(Sound.Back)
        when {
            editing -> stopEditing()
            area == Area.FullShelf && showsCards -> enter(Area.Cards)
            area != Area.Icons -> enter(Area.Icons)
            focusedId != layout.dock.firstOrNull()?.id -> goToTop()
            else -> openSaver()
        }
    }

    /** Home pressed while already Home. */
    fun goToTop() {
        if (editing) stopEditing()
        val first = layout.dock.firstOrNull()?.id ?: layout.grid.firstOrNull()?.id ?: return
        focusItem(first, null)
    }

    fun openItem(id: String) {
        when (val item = layout.slotOf(id)?.let(layout::itemAt)) {
            is FolderItem -> overlays.push(FolderOverlay(this, item.id))
            else -> graph.apps[id]?.let { openApp(it, tileRect(id)) }
        }
    }

    /** Opens an app with the zoom starting at [from]. Used by the dock, folders and switcher. */
    fun openApp(app: AppEntry, from: Rect) {
        if (app.isLauncherSettings) {
            overlays.push(SettingsOverlay(this))
            return
        }
        val component = app.component ?: return
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        launch(app.id, intent, from)
    }

    fun play(item: ShelfItem) {
        val app = graph.apps.values.firstOrNull { it.packageName == item.packageName }
        val intent = item.toIntent()
        if (intent == null) {
            app?.let { openApp(it, tileRect(it.id)) }
            return
        }
        launch(app?.id ?: return, intent, tileRect(shelfId ?: app.id))
    }

    /** The icon grows to fill the screen while the app starts underneath the animation. */
    private fun launch(id: String, intent: Intent, from: Rect) {
        if (launching) return
        graph.rememberLaunch(id)
        if (settings.reduceMotion) {
            actions.open(intent)
            return
        }
        val next = LaunchZoom(id, from, metrics.corner * from.width / metrics.iconWidth)
        zoom = next
        launching = true
        launchJob?.cancel()
        launchJob = scope.launch {
            launch { next.progress.animateTo(1f, Motion.zoom) }
            delay(230)
            if (actions.open(intent)) {
                // Normally the app covers us long before this; if it never showed up, recover.
                delay(2500)
                if (!resumed) return@launch
            }
            shrinkBack()
        }
    }

    /** Called when Home is in front again: the app shrinks back into its icon. */
    fun onReturn() {
        resumed = true
        val current = zoom ?: return
        if (overlays.isEmpty) {
            // The app may have been opened from somewhere that is gone now, like the switcher.
            val home = if (layout.slotOf(current.id) != null) current.id else layout.folderContaining(current.id)?.id
            if (home != null) {
                current.from = tileRect(home)
                current.corner = metrics.corner * current.from.width / metrics.iconWidth
            }
        }
        shrinkBack()
    }

    private fun shrinkBack() {
        val current = zoom ?: return
        launching = false
        launchJob?.cancel()
        launchJob = scope.launch {
            current.progress.animateTo(0f, Motion.zoomBack)
            if (zoom === current) zoom = null
        }
    }

    // Menus -----------------------------------------------------------------------------------

    private fun text(id: Int, vararg args: Any) = graph.app.getString(id, *args)

    private fun openItemMenu(id: String) {
        when (val item = layout.slotOf(id)?.let(layout::itemAt)) {
            is AppItem -> openAppMenu(graph.apps[id] ?: return, tileRect(id))
            is FolderItem -> overlays.push(
                MenuOverlay(
                    tileId = id, tileRect = tileRect(id), title = item.name,
                    entries = listOf(
                        MenuEntry(text(R.string.edit_home_screen), R.drawable.ic_grid) { startEditing(id) },
                        MenuEntry(text(R.string.rename_folder), R.drawable.ic_pencil) { renameFolder(id) },
                        MenuEntry(text(R.string.remove_folder), R.drawable.ic_folder_minus) {
                            graph.edit { dissolveFolder(id) }
                        },
                    ),
                ),
            )
            null -> Unit
        }
    }

    /** The menu for one app. [rect] is where its icon currently is, in points. */
    fun openAppMenu(app: AppEntry, rect: Rect) {
        val id = app.id
        val folder = layout.folderContaining(id)
        val inDock = layout.slotOf(id)?.zone == Zone.Dock
        val destinations = buildList {
            if (!inDock) add(MenuEntry(text(R.string.dock), R.drawable.ic_dock) { graph.edit { addToDock(id, it) } })
            if (inDock || folder != null) {
                add(MenuEntry(text(R.string.home_screen), R.drawable.ic_grid) {
                    graph.edit { if (inDock) removeFromDock(id) else moveOutOfFolder(id) }
                })
            }
            add(MenuEntry(text(R.string.new_folder), R.drawable.ic_folder_plus) { newFolder(app) })
            layout.folders.filter { it.id != folder?.id }.forEach { other ->
                add(MenuEntry(other.name, R.drawable.ic_folder) { graph.edit { moveToFolder(id, other.id) } })
            }
        }
        val shelfOn = id !in settings.shelfDisabled
        val hasShelf = graph.shelves[app.packageName].orEmpty().isNotEmpty()
        val entries = buildList {
            if (folder == null) {
                add(MenuEntry(text(R.string.edit_home_screen), R.drawable.ic_grid) { startEditing(id) })
            }
            add(MenuEntry(text(R.string.move_to), R.drawable.ic_folder, children = destinations))
            if (hasShelf) {
                add(MenuEntry(
                    text(if (shelfOn) R.string.hide_top_shelf else R.string.show_top_shelf), R.drawable.ic_shelf,
                ) {
                    settings.shelfDisabled = if (shelfOn) settings.shelfDisabled + id else settings.shelfDisabled - id
                })
            }
            if (!app.isLauncherSettings) {
                add(MenuEntry(text(R.string.hide_app), R.drawable.ic_eye_off) { graph.edit { hide(id) } })
                add(MenuEntry(text(R.string.app_info), R.drawable.ic_info) {
                    actions.open(appIntent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
                })
                if (!app.isSystem) {
                    add(MenuEntry(text(R.string.delete_app), R.drawable.ic_trash, destructive = true) {
                        overlays.push(
                            ConfirmOverlay(
                                title = text(R.string.delete_app_title, app.label),
                                message = text(R.string.delete_app_message),
                                confirm = text(R.string.delete),
                                destructive = true,
                            ) { actions.open(appIntent(Intent.ACTION_DELETE, app)) },
                        )
                    })
                }
            }
        }
        overlays.push(MenuOverlay(tileId = id, tileRect = rect, title = app.label, entries = entries))
    }

    private fun appIntent(action: String, app: AppEntry) =
        Intent(action, android.net.Uri.fromParts("package", app.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun openShelfMenu(item: ShelfItem) {
        val app = graph.apps.values.firstOrNull { it.packageName == item.packageName } ?: return
        overlays.push(
            MenuOverlay(
                tileId = app.id, tileRect = null, title = item.title,
                entries = listOf(
                    MenuEntry(text(if (item.progress > 0f) R.string.resume else R.string.play), R.drawable.ic_play) { play(item) },
                    MenuEntry(text(R.string.go_to_app, app.label), R.drawable.ic_shelf) { openItem(app.id) },
                    MenuEntry(text(R.string.remove_from_shelf), R.drawable.ic_eye_off, destructive = true) {
                        graph.hideShelfItem(item)
                    },
                ),
            ),
        )
    }

    private fun newFolder(app: AppEntry) {
        val id = "folder:${UUID.randomUUID()}"
        val name = text(if (app.isGame) R.string.folder_games else R.string.folder_entertainment)
        graph.edit { createFolder(app.id, id, name) }
        scope.launch {
            delay(60) // Let the new tile exist before the folder opens out of it.
            focusItem(id, null)
            overlays.push(FolderOverlay(this@HomeState, id))
        }
    }

    fun renameFolder(id: String) {
        val folder = layout.folder(id) ?: return
        overlays.push(
            TextPromptOverlay(text(R.string.rename_folder), folder.name) { name ->
                if (name.isNotBlank()) graph.edit { renameFolder(id, name.trim()) }
            },
        )
    }

    fun openControlCenter() = overlays.push(ControlCenterOverlay(graph, actions, ::openSaver) {
        overlays.push(SettingsOverlay(this))
    })

    fun openSwitcher() {
        if (overlays.top is SwitcherOverlay) return
        overlays.closeAll()
        overlays.push(SwitcherOverlay(this))
    }

    fun openSaver() {
        if (overlays.top is SaverOverlay) return
        overlays.closeAll()
        overlays.push(SaverOverlay(graph))
    }

    // Rearranging -----------------------------------------------------------------------------

    fun startEditing(id: String) {
        editing = true
        focusItem(id, null)
        pickUp(id)
        scope.launch { jiggle.animateTo(1f, Motion.quick) }
    }

    private fun stopEditing() {
        if (carriedId != null) drop()
        editing = false
        scope.launch { jiggle.animateTo(0f, Motion.quick) }
    }

    private fun pickUp(id: String) {
        carriedId = id
        motion(id).lift(true)
    }

    private fun drop() {
        carriedId?.let { motions[it]?.lift(false) }
        carriedId = null
    }

    private fun carry(dir: Dir): Boolean {
        val id = carriedId ?: return false
        val slot = layout.slotOf(id) ?: return false
        val columns = metrics.columns
        val target = if (slot.zone == Zone.Dock && dir == Dir.Down) {
            // Below the dock there is always a place to drop, even in an empty grid.
            Slot(Zone.Grid, slot.index.coerceAtMost(layout.grid.size))
        } else if (slot.zone == Zone.Grid && slot.index < columns && dir == Dir.Up) {
            if (layout.folder(id) != null) return false
            Slot(Zone.Dock, slot.index.coerceAtMost(layout.dock.size))
        } else {
            neighbour(slot, dir) ?: return false
        }
        graph.edit { move(id, target, it) }
        focusItem(id, null)
        return true
    }

    // Pointer support ---------------------------------------------------------------------------

    fun onPointerSelect(id: String) {
        if (!overlays.isEmpty) return
        focusFromPointer(id)
        onSelect()
    }

    fun onPointerHold(id: String) {
        if (!overlays.isEmpty || carriedId != null) return
        focusFromPointer(id)
        onHoldSelect()
    }
}
