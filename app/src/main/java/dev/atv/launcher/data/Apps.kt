package dev.atv.launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.ColorUtils
import dev.atv.launcher.R
import kotlin.math.max
import kotlin.math.roundToInt

@Immutable
data class AppEntry(
    val id: String,
    val packageName: String,
    val component: ComponentName?,
    val label: String,
    val isSystem: Boolean,
    val isGame: Boolean,
) {
    val isLauncherSettings get() = id == SETTINGS_ID

    companion object {
        /** The launcher's own Settings tile; tvOS always has one on the Home Screen. */
        const val SETTINGS_ID = "launcher:settings"
    }
}

/**
 * Pre-rendered tile. [base] already has its corners, gradient and glass rim baked in, and
 * [glyph] floats above it for the parallax effect. Both live in GPU memory.
 */
@Immutable
class TileArt(val base: ImageBitmap, val glyph: ImageBitmap?, val color: Int)

class AppsRepository(private val context: Context) {
    private val pm: PackageManager = context.packageManager

    /** All launchable apps: TV apps first, then phone apps that were sideloaded. */
    fun load(): List<AppEntry> {
        val tv = query(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val tvPackages = tv.mapTo(HashSet()) { it.packageName }
        val other = query(Intent.CATEGORY_LAUNCHER).filter { it.packageName !in tvPackages }
        val seen = HashSet<String>()
        val apps = (tv + other).filter { it.packageName != context.packageName }.map { info ->
            // The first entry is keyed by package so that apps which swap their launcher alias
            // (custom icons) keep their place.
            val id = if (seen.add(info.packageName)) info.packageName else "${info.packageName}/${info.name}"
            val app = info.applicationInfo
            AppEntry(
                id = id,
                packageName = info.packageName,
                component = ComponentName(info.packageName, info.name),
                label = info.loadLabel(pm).toString().trim(),
                isSystem = app.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                isGame = app.category == ApplicationInfo.CATEGORY_GAME,
            )
        }.distinctBy { it.id }
        return apps + AppEntry(
            id = AppEntry.SETTINGS_ID,
            packageName = context.packageName,
            component = null,
            label = context.getString(R.string.settings),
            isSystem = true,
            isGame = false,
        )
    }

    private fun query(category: String): List<ActivityInfo> =
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            .mapNotNull { it.activityInfo }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }

    fun observe(onChange: () -> Unit) {
        val callback = object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String?, user: UserHandle?) = onChange()
            override fun onPackageAdded(packageName: String?, user: UserHandle?) = onChange()
            override fun onPackageChanged(packageName: String?, user: UserHandle?) = onChange()
            override fun onPackagesAvailable(names: Array<out String>?, user: UserHandle?, replacing: Boolean) = onChange()
            override fun onPackagesUnavailable(names: Array<out String>?, user: UserHandle?, replacing: Boolean) = onChange()
        }
        context.getSystemService(LauncherApps::class.java)
            ?.registerCallback(callback, Handler(Looper.getMainLooper()))
    }

    /** Suggested first dock: popular streaming apps that are installed, then whatever is there. */
    fun suggestedDock(apps: List<AppEntry>, count: Int): List<String> {
        val favourites = listOf(
            "com.nuvio.tv", "com.nuvio.app", "com.google.android.youtube.tv", "com.netflix.ninja",
            "com.disney.disneyplus", "com.amazon.amazonvideo.livingroom", "com.apple.atve.androidtv.appletv",
            "com.stremio.one", "org.smarttube.stable", "com.teamsmart.videomanager.tv", "com.spotify.tv.android",
            "com.plexapp.android", "org.jellyfin.androidtv", "com.android.vending",
        )
        val ids = apps.map { it.id }
        val picked = favourites.filter { it in ids }
        val rest = apps.filter { it.id !in picked && !it.isSystem }.map { it.id }
        return (picked + rest).take(count)
    }

    fun loadTile(app: AppEntry, width: Int, height: Int): TileArt {
        if (app.isLauncherSettings) return settingsTile(width, height)
        val info = app.component?.let { runCatching { pm.getActivityInfo(it, 0) }.getOrNull() }
        val banner = info?.loadBannerOrNull()
        if (banner != null) return bannerTile(banner, width, height)
        val icon = runCatching { info?.loadIcon(pm) ?: pm.getApplicationIcon(app.packageName) }
            .getOrElse { pm.defaultActivityIcon }
        return iconTile(icon, width, height)
    }

    private fun ActivityInfo.loadBannerOrNull(): Drawable? = runCatching {
        loadBanner(pm) ?: applicationInfo.loadBanner(pm)
    }.getOrNull()

    private fun bannerTile(banner: Drawable, w: Int, h: Int): TileArt {
        val art = drawBitmap(w, h) { drawCovering(banner, w, h) }
        val color = art.averageColor()
        // Some banners have transparent margins; give those a backing.
        val base = drawBitmap(w, h) {
            drawColor(tileBacking(color))
            drawBitmap(art, 0f, 0f, null)
        }
        art.recycle()
        return finish(base, null, color, w, h)
    }

    private fun iconTile(icon: Drawable, w: Int, h: Int): TileArt {
        if (icon is AdaptiveIconDrawable && icon.background != null && icon.foreground != null) {
            // Android's two icon layers map directly onto tvOS's layered icons. The background
            // fills the whole tile; the foreground keeps its proportions and floats above it.
            val base = drawBitmap(w, h) {
                val side = (w * 1.12f).roundToInt()
                val x = (w - side) / 2
                val y = (h - side) / 2
                drawColor(Color.BLACK)
                icon.background.setBounds(x, y, x + side, y + side)
                icon.background.draw(this)
            }
            val glyph = drawBitmap(w, h) {
                val side = (h * 1.5f).roundToInt()
                val x = (w - side) / 2
                val y = (h - side) / 2
                icon.foreground.setBounds(x, y, x + side, y + side)
                icon.foreground.draw(this)
            }
            return finish(base, glyph, base.averageColor(), w, h)
        }
        val side = (h * 0.68f).roundToInt()
        val image = drawBitmap(side, side) {
            icon.setBounds(0, 0, side, side)
            icon.draw(this)
        }
        val color = image.averageColor()
        val base = drawBitmap(w, h) { fillGradient(tileBacking(color), w, h) }
        val glyph = drawBitmap(w, h) {
            drawBitmap(image, (w - side) / 2f, (h - side) / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        image.recycle()
        return finish(base, glyph, color, w, h)
    }

    private fun settingsTile(w: Int, h: Int): TileArt {
        val base = drawBitmap(w, h) {
            drawPaint(Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFFA7A7AD.toInt(), 0xFF636368.toInt(), Shader.TileMode.CLAMP)
            })
        }
        val glyph = drawBitmap(w, h) {
            val side = (h * 0.78f).roundToInt()
            context.getDrawable(R.drawable.ic_gear)?.apply {
                setBounds((w - side) / 2, (h - side) / 2, (w + side) / 2, (h + side) / 2)
                draw(this@drawBitmap)
            }
        }
        return finish(base, glyph, 0xFF8E8E93.toInt(), w, h)
    }

    /** Bakes continuous corners and the thin light-catching rim every tvOS 26 icon has. */
    private fun finish(base: Bitmap, glyph: Bitmap?, color: Int, w: Int, h: Int): TileArt {
        val radius = h * CORNER_FRACTION
        val masked = base.maskContinuous(radius)
        Canvas(masked).apply {
            val stroke = max(1f, h / 110f)
            val inset = stroke / 2f
            drawPath(
                continuousRect(RectF(inset, inset, w - inset, h - inset), radius - inset),
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = stroke
                    shader = LinearGradient(
                        0f, 0f, w * 0.35f, h.toFloat(),
                        intArrayOf(0x59FFFFFF, 0x14FFFFFF, 0x0AFFFFFF, 0x2EFFFFFF),
                        floatArrayOf(0f, 0.4f, 0.7f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                },
            )
        }
        return TileArt(masked.toGpu().asImageBitmap(), glyph?.toGpu()?.asImageBitmap(), color)
    }

    /**
     * Full-screen artwork for apps that publish nothing: their own banner melted into a
     * backdrop of its edge colour, like the static Top Shelf images on tvOS.
     */
    fun brandArt(app: AppEntry, w: Int, h: Int): Bitmap? {
        if (app.isLauncherSettings) return null
        val info = app.component?.let { runCatching { pm.getActivityInfo(it, 0) }.getOrNull() } ?: return null
        val banner = info.loadBannerOrNull()
        val source = banner ?: runCatching { info.loadIcon(pm) }.getOrNull() ?: return null
        if (source is AdaptiveIconDrawable && source.background != null && source.foreground != null) {
            return drawBitmap(w, h) {
                drawColor(Color.BLACK)
                source.background.setBounds(0, (h - w) / 2, w, (h + w) / 2)
                source.background.draw(this)
                val side = (h * 0.66f).roundToInt()
                val top = (h * 0.36f).roundToInt() - side / 2
                source.foreground.setBounds((w - side) / 2, top, (w + side) / 2, top + side)
                source.foreground.draw(this)
            }
        }
        val aw = if (banner != null) (w * 0.42f).roundToInt() else (h * 0.40f).roundToInt()
        val ah = if (banner != null) aw * 9 / 16 else aw
        val art = drawBitmap(aw, ah) {
            if (banner != null) drawCovering(source, aw, ah) else {
                source.setBounds(0, 0, aw, ah)
                source.draw(this)
            }
        }
        val x = (w - aw) / 2f
        val y = h * 0.36f - ah / 2f
        val backdrop = if (banner != null) art.extended(x / w, y / h, aw / w.toFloat()) else null
        return drawBitmap(w, h) {
            val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
            if (backdrop != null) {
                drawBitmap(backdrop, null, Rect(0, 0, w, h), smooth)
                backdrop.recycle()
                art.featherEdges()
            } else {
                fillGradient(tileBacking(art.averageColor()), w, h)
            }
            drawBitmap(art, x, y, smooth)
            art.recycle()
        }
    }

    /**
     * A small, soft 16:9 picture in which this banner's outermost colours continue outwards from
     * where it will be drawn. The sharp banner on top then has no visible outline.
     */
    private fun Bitmap.extended(left: Float, top: Float, widthFraction: Float): Bitmap {
        val w = 192
        val h = 108
        val source = this
        val scale = w * widthFraction / width
        val small = drawBitmap(w, h) {
            drawColor(tileBacking(source.averageColor()))
            drawPaint(Paint(Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(Matrix().apply {
                        setScale(scale, scale)
                        postTranslate(left * w, top * h)
                    })
                }
            })
        }
        return small.blurred(radius = 7).also { small.recycle() }
    }

    private fun Bitmap.featherEdges() {
        val canvas = Canvas(this)
        val f = 0.08f
        val clear = Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        val stops = floatArrayOf(0f, f, 1f - f, 1f)
        val colors = intArrayOf(0, Color.BLACK, Color.BLACK, 0)
        clear.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, colors, stops, Shader.TileMode.CLAMP)
        canvas.drawPaint(clear)
        clear.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), colors, stops, Shader.TileMode.CLAMP)
        canvas.drawPaint(clear)
    }

    private fun Canvas.drawCovering(drawable: Drawable, w: Int, h: Int) {
        if (drawable is ColorDrawable) return drawColor(drawable.color)
        (drawable as? BitmapDrawable)?.bitmap?.let { bitmap ->
            if (bitmap.config != Bitmap.Config.HARDWARE && bitmap.width > w * 2) {
                val scaled = bitmap.scaledCrop(w, h)
                drawBitmap(scaled, 0f, 0f, null)
                scaled.recycle()
                return
            }
        }
        val dw = drawable.intrinsicWidth.takeIf { it > 0 } ?: 320
        val dh = drawable.intrinsicHeight.takeIf { it > 0 } ?: 180
        val scale = max(w / dw.toFloat(), h / dh.toFloat())
        val sw = (dw * scale).roundToInt()
        val sh = (dh * scale).roundToInt()
        drawable.setBounds((w - sw) / 2, (h - sh) / 2, (w - sw) / 2 + sw, (h - sh) / 2 + sh)
        drawable.draw(this)
    }

    private fun Canvas.fillGradient(color: Int, w: Int, h: Int) = drawPaint(Paint().apply {
        isDither = true
        shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            ColorUtils.blendARGB(color, Color.WHITE, 0.10f),
            ColorUtils.blendARGB(color, Color.BLACK, 0.28f),
            Shader.TileMode.CLAMP,
        )
    })

    private fun Bitmap.averageColor(): Int {
        val tiny = Bitmap.createScaledBitmap(this, 8, 8, true)
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            val c = tiny.getPixel(x, y)
            val a = Color.alpha(c)
            r += Color.red(c) * a; g += Color.green(c) * a; b += Color.blue(c) * a; n += a
        }
        if (tiny !== this) tiny.recycle()
        return if (n == 0L) 0xFF3A3A3C.toInt() else Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    /** A pleasant tile colour derived from an icon: never blinding white, never pure grey mud. */
    private fun tileBacking(color: Int): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = (hsl[1] * 1.15f).coerceAtMost(0.75f)
        hsl[2] = hsl[2].coerceIn(0.16f, 0.46f)
        return ColorUtils.HSLToColor(hsl)
    }

    companion object {
        /** tvOS: 27pt corners on a 150pt tall icon. */
        const val CORNER_FRACTION = 0.18f
    }
}
