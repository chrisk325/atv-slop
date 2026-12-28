package dev.atv.launcher.data

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.net.toUri
import dev.atv.launcher.model.ShelfItem
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * One full-screen artwork in the three forms the Home Screen needs. The blurred versions are
 * tiny textures computed once, which is what keeps scrolling at full frame rate on weak GPUs.
 */
@Immutable
class ShelfArt(
    val key: String,
    /** Sharp, shown behind the dock. */
    val sharp: ImageBitmap,
    /** Slightly blurred; what the dock's glass refracts. */
    val glass: ImageBitmap,
    /** Heavily blurred; the wallpaper behind the app grid. */
    val wallpaper: ImageBitmap,
    val luminance: Float,
)

class ArtLoader(private val context: Context, private val apps: AppsRepository) {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val worker: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(2)
    private val network = Semaphore(4)
    private val cacheDir = File(context.cacheDir, "art")
    private val screenWidth = context.resources.displayMetrics.widthPixels.coerceIn(960, 1920)
    private val lowRam = context.getSystemService(ActivityManager::class.java).isLowRamDevice

    private val arts = object : LruCache<String, ShelfArt>(if (lowRam) 24 shl 20 else 56 shl 20) {
        override fun sizeOf(key: String, value: ShelfArt) = value.sharp.width * value.sharp.height * 4
    }
    private val images = object : LruCache<String, ImageBitmap>(if (lowRam) 12 shl 20 else 28 shl 20) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun cachedArt(key: String): ShelfArt? = arts.get(key)
    fun cachedImage(uri: String, width: Int): ImageBitmap? = images.get("$uri@$width")

    fun trim() {
        arts.trimToSize(12 shl 20)
        images.trimToSize(6 shl 20)
    }

    suspend fun art(item: ShelfItem): ShelfArt? {
        val uri = item.artUri ?: return null
        return art(uri) { fetch(uri, screenWidth)?.let { if (item.wideArt) it else letterbox(it) } }
    }

    suspend fun brandArt(app: AppEntry): ShelfArt? =
        art("brand:${app.id}") { apps.brandArt(app, 1280, 720) }

    private suspend fun art(key: String, load: suspend () -> Bitmap?): ShelfArt? {
        arts.get(key)?.let { return it }
        return withContext(worker) {
            val source = load() ?: return@withContext null
            // Cap at screen resolution and force 16:9 so every artwork lines up when crossfading.
            val w = minOf(source.width, screenWidth)
            val full = if (source.width == w && source.height * 16 == w * 9) source
            else source.scaledCrop(w, w * 9 / 16).also { source.recycle() }
            val small = full.scaledCrop(480, 270)
            val tiny = small.scaledCrop(192, 108)
            val art = ShelfArt(
                key = key,
                luminance = tiny.luminance(),
                glass = small.blurred(radius = 3, saturation = 1.35f).toGpu().asImageBitmap(),
                wallpaper = tiny.blurred(radius = 11, saturation = 1.25f, gain = 0.92f).toGpu().asImageBitmap(),
                sharp = full.toGpu().asImageBitmap(),
            )
            small.recycle()
            tiny.recycle()
            arts.put(key, art)
            art
        }
    }

    /** A plain image (card artwork, title logo) scaled to [width] pixels. */
    suspend fun image(uri: String, width: Int): ImageBitmap? {
        val key = "$uri@$width"
        images.get(key)?.let { return it }
        return withContext(worker) {
            val bitmap = fetch(uri, width) ?: return@withContext null
            val scaled = if (bitmap.width > width * 5 / 4) {
                bitmap.scaledCrop(width, (width.toLong() * bitmap.height / bitmap.width).toInt().coerceAtLeast(1))
                    .also { bitmap.recycle() }
            } else bitmap
            scaled.toGpu().asImageBitmap().also { images.put(key, it) }
        }
    }

    /**
     * A finished picture, such as a card with its text, put together off the main thread. [draw] can
     * load images in ordinary memory; when it returns null nothing is remembered and the next call
     * tries again.
     */
    suspend fun composed(
        key: String,
        draw: suspend (load: suspend (uri: String, width: Int) -> Bitmap?) -> Bitmap?,
    ): ImageBitmap? {
        images.get(key)?.let { return it }
        return withContext(worker) {
            draw(::fetch)?.toGpu()?.asImageBitmap()?.also { images.put(key, it) }
        }
    }

    /** Portrait posters sit on a blurred copy of themselves instead of being cropped to a strip. */
    private fun letterbox(poster: Bitmap): Bitmap {
        val w = 1280
        val h = 720
        val background = poster.scaledCrop(160, 90).let { small ->
            small.blurred(radius = 7, saturation = 1.2f, gain = 0.7f).also { small.recycle() }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            drawBitmap(background, null, Rect(0, 0, w, h), paint)
            // Flush right, melting into the backdrop on the left so no hard edge shows.
            val left = w - h * poster.width / poster.height
            val fade = left + (w - left) * 0.45f
            val layer = saveLayer(left.toFloat(), 0f, w.toFloat(), h.toFloat(), null)
            drawBitmap(poster, null, Rect(left, 0, w, h), paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            paint.shader = LinearGradient(left.toFloat(), 0f, fade, 0f, 0, Color.BLACK, Shader.TileMode.CLAMP)
            drawRect(left.toFloat(), 0f, w.toFloat(), h.toFloat(), paint)
            restoreToCount(layer)
        }
        background.recycle()
        poster.recycle()
        return out
    }

    private suspend fun fetch(uriString: String, targetWidth: Int): Bitmap? = runCatching {
        val uri = optimise(uriString, targetWidth).toUri()
        when (uri.scheme?.lowercase()) {
            "http", "https" -> decode(targetWidth) { download(uri.toString()).inputStream() }
            "content", "android.resource", "file" ->
                decode(targetWidth) { context.contentResolver.openInputStream(uri) }
            else -> null
        }
    }.getOrElse { if (it is kotlin.coroutines.cancellation.CancellationException) throw it else null }

    /** TMDB "original" files are often 4K; w1280 looks the same here and loads far faster. */
    private fun optimise(uri: String, targetWidth: Int): String {
        if ("image.tmdb.org/t/p/original/" !in uri) return uri
        return uri.replace("/original/", if (targetWidth > 780) "/w1280/" else "/w780/")
    }

    private suspend fun download(url: String): File = network.withPermit {
        withContext(Dispatchers.IO) {
            val name = MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
                .joinToString("") { "%02x".format(it) }
            val file = File(cacheDir, name)
            if (file.length() > 0) {
                file.setLastModified(System.currentTimeMillis())
                return@withContext file
            }
            cacheDir.mkdirs()
            val temp = File.createTempFile("dl", null, cacheDir)
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                try {
                    check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
                    check(connection.contentLengthLong <= MAX_DOWNLOAD) { "Too large" }
                    connection.inputStream.use { input ->
                        temp.outputStream().use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var total = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                check(total <= MAX_DOWNLOAD) { "Too large" }
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                temp.renameTo(file)
            } finally {
                temp.delete()
            }
            trimDisk()
            file
        }
    }

    private fun trimDisk() {
        val files = cacheDir.listFiles() ?: return
        var size = files.sumOf { it.length() }
        if (size < MAX_DISK) return
        for (file in files.sortedBy { it.lastModified() }) {
            size -= file.length()
            file.delete()
            if (size < MAX_DISK * 3 / 4) break
        }
    }

    private suspend fun decode(targetWidth: Int, open: suspend () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        (open() ?: return null).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return open()?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private companion object {
        const val MAX_DOWNLOAD = 24L shl 20
        const val MAX_DISK = 96L shl 20
    }
}
