package dev.atv.launcher

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import dev.atv.launcher.data.Access
import dev.atv.launcher.data.AppEntry
import dev.atv.launcher.data.AppsRepository
import dev.atv.launcher.data.ArtLoader
import dev.atv.launcher.data.DefaultHome
import dev.atv.launcher.data.NowPlaying
import dev.atv.launcher.data.Settings
import dev.atv.launcher.data.ShelfArt
import dev.atv.launcher.data.ShelfRepository
import dev.atv.launcher.data.Sounds
import dev.atv.launcher.data.SystemInfo
import dev.atv.launcher.data.TileArt
import dev.atv.launcher.data.blurred
import dev.atv.launcher.data.drawBitmap
import dev.atv.launcher.data.pauseAllMedia
import dev.atv.launcher.data.toGpu
import dev.atv.launcher.model.FolderItem
import dev.atv.launcher.model.HomeLayout
import dev.atv.launcher.model.ShelfItem
import dev.atv.launcher.service.HomeKeyService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LauncherApp : Application() {
    val graph by lazy(LazyThreadSafetyMode.NONE) { Graph(this) }

    override fun onCreate() {
        super.onCreate()
        // The Home button service lives in a process of its own and needs none of this.
        if (isMainProcess()) graph.start()
    }

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) getProcessName() else {
            getSystemService(ActivityManager::class.java).runningAppProcesses
                ?.firstOrNull { it.pid == Process.myPid() }?.processName
        }
        return name == null || name == packageName
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) graph.art.trim()
    }
}

val Context.graph: Graph get() = (applicationContext as LauncherApp).graph

/** Long-lived state shared by every screen. The process stays alive while we are the Home app. */
class Graph(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = Settings(app)
    val repository = AppsRepository(app)
    val shelf = ShelfRepository(app)
    val art = ArtLoader(app, repository)
    val system = SystemInfo(app)
    val defaultHome = DefaultHome(app)
    val nowPlaying = NowPlaying(app)
    val sounds = Sounds(app, settings)

    var apps: Map<String, AppEntry> by mutableStateOf(emptyMap())
        private set
    var layout: HomeLayout by mutableStateOf(HomeLayout())
        private set
    var shelves: Map<String, List<ShelfItem>> by mutableStateOf(emptyMap())
        private set
    var loaded by mutableStateOf(false)
        private set
    var defaultArt: ShelfArt? by mutableStateOf(null)
        private set

    /** Uptime when the TV should go to sleep, or 0. */
    var sleepAt by mutableStateOf(0L)
        private set

    /** Bumped when permissions or the default launcher may have changed. */
    var accessVersion by mutableStateOf(0)
        private set

    private val tiles = HashMap<String, MutableState<TileArt?>>()
    private var tileSize = 0 to 0
    private var appsJob: Job? = null
    private var shelfJob: Job? = null
    private var tileJob: Job? = null
    private var sleepJob: Job? = null
    private var observingShelf = false

    fun start() {
        system.start()
        repository.observe(::reloadApps)
        reloadApps()
        reloadShelves(immediately = true)
        scope.launch { defaultArt = withContext(Dispatchers.Default) { makeDefaultArt() } }
    }

    fun refreshAccess() {
        accessVersion++
        system.refresh()
        nowPlaying.refresh()
        reloadShelves()
    }

    // Apps and layout -------------------------------------------------------------------------

    private fun reloadApps() {
        appsJob?.cancel()
        appsJob = scope.launch {
            if (loaded) delay(250) // Installs arrive as several broadcasts.
            val list = withContext(Dispatchers.Default) { repository.load() }
            val byId = list.associateBy { it.id }
            val changed = loaded && byId != apps
            apps = byId
            applyLayout(settings.loadLayout(settings.profileId) ?: initialLayout(list), save = false)
            loaded = true
            loadTiles(force = changed)
        }
    }

    private fun initialLayout(list: List<AppEntry>): HomeLayout {
        val dock = repository.suggestedDock(list, settings.iconSize.columns)
        return HomeLayout().reconcile(dock, dock.size.coerceAtLeast(1))
            .let { it.copy(dock = it.grid.ifEmpty { it.dock }, grid = emptyList()) }
    }

    fun edit(change: HomeLayout.(capacity: Int) -> HomeLayout) =
        applyLayout(layout.change(settings.iconSize.columns), save = true)

    private fun applyLayout(next: HomeLayout, save: Boolean) {
        layout = next.reconcile(apps.keys, settings.iconSize.columns)
        if (save || settings.loadLayout(settings.profileId) == null) settings.saveLayout(settings.profileId, layout)
    }

    fun relayout() = applyLayout(layout, save = true)

    fun resetLayout() {
        settings.deleteLayout(settings.profileId)
        reloadApps()
    }

    fun switchProfile(id: String) {
        settings.selectProfile(id)
        applyLayout(settings.loadLayout(id) ?: layout.copy(), save = true)
    }

    fun rememberLaunch(id: String) {
        settings.recents = (listOf(id) + (settings.recents - id)).take(12)
    }

    // Tiles -----------------------------------------------------------------------------------

    fun tile(id: String): State<TileArt?> = tileState(id)

    private fun tileState(id: String) = tiles.getOrPut(id) { mutableStateOf(null) }

    /** Called with the largest size a tile is ever drawn at, so focused icons stay crisp. */
    fun setTileSize(width: Int, height: Int) {
        if (tileSize == width to height) return
        tileSize = width to height
        loadTiles(force = true)
    }

    private fun loadTiles(force: Boolean) {
        val (w, h) = tileSize
        if (w == 0 || apps.isEmpty()) return
        tileJob?.cancel()
        tileJob = scope.launch {
            // Dock first, then the grid in reading order: what is visible appears first.
            val order = layout.dock.map { it.id } +
                layout.grid.flatMap { (it as? FolderItem)?.apps ?: listOf(it.id) } +
                layout.hidden
            for (id in order) {
                val app = apps[id] ?: continue
                val state = tileState(id)
                if (!force && state.value != null) continue
                state.value = withContext(Dispatchers.Default) {
                    runCatching { repository.loadTile(app, w, h) }.getOrNull()
                } ?: state.value
            }
        }
    }

    // Top Shelf -------------------------------------------------------------------------------

    private fun reloadShelves(immediately: Boolean = false) {
        shelfJob?.cancel()
        shelfJob = scope.launch {
            if (!immediately) delay(300) // Apps rewrite their rows one insert at a time.
            shelves = withContext(Dispatchers.IO) { shelf.load() }
            if (!observingShelf && shelf.hasPermission) {
                observingShelf = true
                shelf.observe { reloadShelves() }
            }
        }
    }

    fun shelfFor(id: String?): List<ShelfItem> {
        val app = apps[id ?: return emptyList()] ?: return emptyList()
        if (app.id in settings.shelfDisabled) return emptyList()
        val hidden = settings.hiddenShelfItems
        return shelves[app.packageName].orEmpty().filter { hidden.isEmpty() || it.hideKey !in hidden }
    }

    fun hideShelfItem(item: ShelfItem) {
        settings.hiddenShelfItems = settings.hiddenShelfItems + item.hideKey
    }

    // The position is part of the key, so watching more of something brings it back.
    private val ShelfItem.hideKey get() = "$packageName|$dedupeKey|$positionMs"

    private fun makeDefaultArt(): ShelfArt {
        fun paint(w: Int, h: Int): Bitmap = drawBitmap(w, h) {
            val p = Paint().apply { isDither = true }
            p.shader = LinearGradient(0f, 0f, w * 0.4f, h.toFloat(), 0xFF2A3350.toInt(), 0xFF07080D.toInt(), Shader.TileMode.CLAMP)
            drawPaint(p)
            for ((x, y, color) in listOf(
                Triple(0.18f, 0.10f, 0x994F6BB5.toInt()),
                Triple(0.78f, 0.02f, 0x99814E9C.toInt()),
                Triple(0.58f, 0.62f, 0x55286B7A),
            )) {
                p.shader = RadialGradient(w * x, h * y, w * 0.5f, color, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                drawPaint(p)
            }
        }
        return ShelfArt(
            key = "default",
            sharp = paint(960, 540).toGpu().asImageBitmap(),
            glass = paint(480, 270).toGpu().asImageBitmap(),
            wallpaper = paint(192, 108).blurred(6).toGpu().asImageBitmap(),
            luminance = 0.2f,
        )
    }

    // Sleep -----------------------------------------------------------------------------------

    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        sleepAt = 0
        if (minutes <= 0) return
        val duration = minutes * 60_000L
        sleepAt = SystemClock.uptimeMillis() + duration
        sleepJob = scope.launch {
            delay(duration)
            sleepAt = 0
            sleepNow()
        }
    }

    /** Turns the screen off when the Home button service is on; otherwise pauses and goes Home. */
    fun sleepNow(): Boolean {
        pauseAllMedia(app)
        if (Build.VERSION.SDK_INT >= 28 && Access.homeButton(app)) {
            app.sendBroadcast(
                Intent(HomeKeyService.ACTION_SLEEP).setPackage(app.packageName).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            )
            return true
        }
        app.startActivity(
            Intent(app, HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(HomeActivity.EXTRA_SAVER, true),
        )
        return false
    }
}
