package dev.atv.launcher.model

import org.json.JSONArray
import org.json.JSONObject

/** Something that occupies one slot on the Home Screen. */
sealed interface HomeItem {
    val id: String
}

/** An app, identified by its package name (or "package/activity" for extra launcher entries). */
data class AppItem(override val id: String) : HomeItem

data class FolderItem(override val id: String, val name: String, val apps: List<String>) : HomeItem

enum class Zone { Dock, Grid }

data class Slot(val zone: Zone, val index: Int)

/**
 * The arrangement of the Home Screen: the dock (top row), the grid below it, folders and
 * hidden apps. Immutable; every edit returns a new, always-valid layout.
 */
data class HomeLayout(
    val dock: List<HomeItem> = emptyList(),
    val grid: List<HomeItem> = emptyList(),
    val hidden: Set<String> = emptySet(),
) {
    val folders: List<FolderItem> get() = grid.filterIsInstance<FolderItem>()

    fun slotOf(id: String): Slot? {
        dock.forEachIndexed { i, item -> if (item.id == id) return Slot(Zone.Dock, i) }
        grid.forEachIndexed { i, item -> if (item.id == id) return Slot(Zone.Grid, i) }
        return null
    }

    fun itemAt(slot: Slot): HomeItem? =
        (if (slot.zone == Zone.Dock) dock else grid).getOrNull(slot.index)

    fun folder(id: String): FolderItem? = folders.firstOrNull { it.id == id }

    fun folderContaining(app: String): FolderItem? = folders.firstOrNull { app in it.apps }

    /** Drops apps that are gone, adds new ones at the end, and keeps the dock within [capacity]. */
    fun reconcile(installed: Collection<String>, capacity: Int): HomeLayout {
        val available = installed.toSet()
        val seen = HashSet<String>()

        fun clean(items: List<HomeItem>, allowFolders: Boolean) = items.mapNotNull { item ->
            when (item) {
                is AppItem -> item.takeIf { it.id in available && it.id !in hidden && seen.add(it.id) }
                is FolderItem -> {
                    val apps = item.apps.filter { it in available && it !in hidden && seen.add(it) }
                    if (apps.isEmpty() || !allowFolders) null else item.copy(apps = apps)
                }
            }
        }

        val cleanDock = clean(dock, allowFolders = false)
        val cleanGrid = clean(grid, allowFolders = true)
        val added = installed.filter { it !in hidden && seen.add(it) }.map(::AppItem)
        return copy(dock = cleanDock, grid = cleanGrid + added).fitDock(capacity)
    }

    /** Overflowing dock items spill into the first grid slots, like on tvOS. */
    fun fitDock(capacity: Int): HomeLayout =
        if (dock.size <= capacity) this
        else copy(dock = dock.take(capacity), grid = dock.drop(capacity) + grid)

    private fun without(id: String): HomeLayout = copy(
        dock = dock.filterNot { it.id == id },
        grid = grid.mapNotNull { item ->
            when {
                item.id == id -> null
                item is FolderItem && id in item.apps -> {
                    val rest = item.apps - id
                    if (rest.isEmpty()) null else item.copy(apps = rest)
                }
                else -> item
            }
        },
    )

    /** Moves a top-level item to [target], shifting its neighbours. Folders stay in the grid. */
    fun move(id: String, target: Slot, capacity: Int): HomeLayout {
        val item = slotOf(id)?.let(::itemAt) ?: return this
        if (item is FolderItem && target.zone == Zone.Dock) return this
        val base = without(id)
        return if (target.zone == Zone.Dock) {
            val at = target.index.coerceIn(0, minOf(base.dock.size, capacity - 1))
            base.copy(dock = base.dock.toMutableList().apply { add(at, item) }).fitDock(capacity)
        } else {
            val at = target.index.coerceIn(0, base.grid.size)
            base.copy(grid = base.grid.toMutableList().apply { add(at, item) })
        }
    }

    fun addToDock(app: String, capacity: Int): HomeLayout {
        val base = without(app)
        // A full dock makes room by sending its last app back to the grid.
        val at = minOf(base.dock.size, capacity - 1)
        return base.copy(
            dock = base.dock.toMutableList().apply { add(at, AppItem(app)) },
            hidden = hidden - app,
        ).fitDock(capacity)
    }

    fun removeFromDock(app: String): HomeLayout {
        if (dock.none { it.id == app }) return this
        val base = without(app)
        return base.copy(grid = listOf(AppItem(app)) + base.grid)
    }

    fun createFolder(app: String, folderId: String, name: String): HomeLayout {
        val slot = slotOf(app)
        val at = if (slot?.zone == Zone.Grid) slot.index else 0
        val base = without(app)
        val folder = FolderItem(folderId, name, listOf(app))
        return base.copy(
            grid = base.grid.toMutableList().apply { add(at.coerceAtMost(size), folder) },
        )
    }

    fun moveToFolder(app: String, folderId: String): HomeLayout {
        if (folder(folderId) == null || folder(folderId)?.apps == listOf(app)) return this
        val base = without(app)
        return base.copy(
            grid = base.grid.map {
                if (it is FolderItem && it.id == folderId) it.copy(apps = it.apps + app) else it
            },
        )
    }

    /** Takes an app out of its folder and puts it right after the folder. */
    fun moveOutOfFolder(app: String): HomeLayout {
        val folder = folderContaining(app) ?: return this
        val at = slotOf(folder.id)?.index ?: return this
        val base = without(app)
        val insertAt = if (base.folder(folder.id) != null) at + 1 else at
        return base.copy(
            grid = base.grid.toMutableList().apply { add(insertAt.coerceAtMost(size), AppItem(app)) },
        )
    }

    fun reorderInFolder(folderId: String, from: Int, to: Int): HomeLayout = copy(
        grid = grid.map {
            if (it is FolderItem && it.id == folderId && from in it.apps.indices) {
                val apps = it.apps.toMutableList()
                val moved = apps.removeAt(from)
                apps.add(to.coerceIn(0, apps.size), moved)
                it.copy(apps = apps)
            } else it
        },
    )

    fun renameFolder(folderId: String, name: String): HomeLayout = copy(
        grid = grid.map { if (it is FolderItem && it.id == folderId) it.copy(name = name) else it },
    )

    fun dissolveFolder(folderId: String): HomeLayout = copy(
        grid = grid.flatMap {
            if (it is FolderItem && it.id == folderId) it.apps.map(::AppItem) else listOf(it)
        },
    )

    fun hide(app: String): HomeLayout = without(app).let { it.copy(hidden = it.hidden + app) }

    fun unhide(app: String): HomeLayout =
        if (app !in hidden) this else copy(hidden = hidden - app, grid = grid + AppItem(app))

    fun toJson(): String = JSONObject()
        .put("dock", dock.encode())
        .put("grid", grid.encode())
        .put("hidden", JSONArray(hidden.toList()))
        .toString()

    companion object {
        fun fromJson(json: String): HomeLayout = JSONObject(json).run {
            HomeLayout(
                dock = getJSONArray("dock").decode(),
                grid = getJSONArray("grid").decode(),
                hidden = getJSONArray("hidden").strings().toSet(),
            )
        }

        private fun List<HomeItem>.encode() = JSONArray().also { array ->
            forEach { item ->
                array.put(
                    when (item) {
                        is AppItem -> item.id
                        is FolderItem -> JSONObject()
                            .put("id", item.id)
                            .put("name", item.name)
                            .put("apps", JSONArray(item.apps))
                    },
                )
            }
        }

        private fun JSONArray.decode(): List<HomeItem> = (0 until length()).map { i ->
            when (val value = get(i)) {
                is JSONObject -> FolderItem(
                    id = value.getString("id"),
                    name = value.getString("name"),
                    apps = value.getJSONArray("apps").strings(),
                )
                else -> AppItem(value.toString())
            }
        }

        private fun JSONArray.strings(): List<String> = (0 until length()).map(::getString)
    }
}
