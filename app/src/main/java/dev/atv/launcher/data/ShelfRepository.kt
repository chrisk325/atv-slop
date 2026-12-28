package dev.atv.launcher.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.media.tv.TvContract
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.net.toUri
import dev.atv.launcher.model.PreviewChannel
import dev.atv.launcher.model.ShelfBuilder
import dev.atv.launcher.model.ShelfItem

/**
 * Reads "Continue Watching" and other rows that apps publish to Android's TV provider: the Watch
 * Next table and each app's preview channels. With READ_TV_LISTINGS the provider returns other
 * apps' rows too. It rejects any selection from callers like us, so filtering happens here.
 */
class ShelfRepository(private val context: Context) {
    private val resolver = context.contentResolver

    val hasPermission: Boolean
        get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    val isSupported: Boolean
        get() = context.packageManager.resolveContentProvider(TvContract.AUTHORITY, 0) != null

    fun load(): Map<String, List<ShelfItem>> {
        if (!hasPermission) return emptyMap()
        return ShelfBuilder.build(loadChannels(), loadPreviews(), loadWatchNext())
    }

    fun observe(onChange: () -> Unit) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = onChange()
        }
        for (uri in listOf(
            TvContract.WatchNextPrograms.CONTENT_URI,
            TvContract.PreviewPrograms.CONTENT_URI,
            TvContract.Channels.CONTENT_URI,
        )) {
            runCatching { resolver.registerContentObserver(uri, true, observer) }
        }
    }

    private fun loadChannels(): List<PreviewChannel> = query(
        TvContract.Channels.CONTENT_URI,
        arrayOf(
            TvContract.Channels._ID, TvContract.Channels.COLUMN_PACKAGE_NAME,
            TvContract.Channels.COLUMN_DISPLAY_NAME, TvContract.Channels.COLUMN_TYPE,
        ),
    ) {
        if (text(TvContract.Channels.COLUMN_TYPE) != TvContract.Channels.TYPE_PREVIEW) return@query null
        PreviewChannel(
            id = long(TvContract.Channels._ID),
            packageName = text(TvContract.Channels.COLUMN_PACKAGE_NAME) ?: return@query null,
            name = text(TvContract.Channels.COLUMN_DISPLAY_NAME).orEmpty(),
        )
    }

    private fun loadPreviews(): List<Pair<Long, ShelfItem>> = query(
        TvContract.PreviewPrograms.CONTENT_URI,
        PROGRAM_COLUMNS + TvContract.PreviewPrograms.COLUMN_CHANNEL_ID + TvContract.PreviewPrograms.COLUMN_WEIGHT,
    ) {
        if (int(TvContract.PreviewPrograms.COLUMN_BROWSABLE, 1) == 0) return@query null
        val item = program("p") ?: return@query null
        long(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID) to
            item.copy(weight = int(TvContract.PreviewPrograms.COLUMN_WEIGHT))
    }

    private fun loadWatchNext(): List<ShelfItem> = query(
        TvContract.WatchNextPrograms.CONTENT_URI,
        PROGRAM_COLUMNS + TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
    ) {
        if (int(TvContract.WatchNextPrograms.COLUMN_BROWSABLE, 1) == 0) return@query null
        program("w")?.copy(
            section = ShelfBuilder.CONTINUE_WATCHING,
            lastEngagement = long(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS),
        )
    }

    private fun Cursor.program(prefix: String): ShelfItem? {
        val pkg = text(TvContract.PreviewPrograms.COLUMN_PACKAGE_NAME) ?: return null
        val title = text(TvContract.PreviewPrograms.COLUMN_TITLE)
            ?: text(TvContract.PreviewPrograms.COLUMN_EPISODE_TITLE) ?: return null
        val poster = text(TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI)
        val thumbnail = text(TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI)
        val aspect = int(TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, -1)
        val wide = aspect < 0 || aspect == TvContract.PreviewPrograms.ASPECT_RATIO_16_9 ||
            aspect == TvContract.PreviewPrograms.ASPECT_RATIO_3_2 ||
            aspect == TvContract.PreviewPrograms.ASPECT_RATIO_4_3
        // A landscape thumbnail beats a portrait poster on a television.
        val useThumbnail = poster == null || (!wide && thumbnail != null)
        return ShelfItem(
            id = "$prefix${long(TvContract.PreviewPrograms._ID)}",
            packageName = pkg,
            section = "",
            title = title,
            episodeTitle = text(TvContract.PreviewPrograms.COLUMN_EPISODE_TITLE)?.takeIf { it != title },
            season = text(TvContract.PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER),
            episode = text(TvContract.PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER),
            description = text(TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION),
            artUri = if (useThumbnail) thumbnail else poster,
            wideArt = wide || useThumbnail,
            logoUri = text(TvContract.PreviewPrograms.COLUMN_LOGO_URI),
            positionMs = long(TvContract.PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS),
            durationMs = long(TvContract.PreviewPrograms.COLUMN_DURATION_MILLIS),
            intentUri = text(TvContract.PreviewPrograms.COLUMN_INTENT_URI),
        )
    }

    private fun <T : Any> query(uri: Uri, columns: Array<String>, read: Cursor.() -> T?): List<T> = runCatching {
        resolver.query(uri, columns, null, null, null)?.use { cursor ->
            buildList { while (cursor.moveToNext()) cursor.read()?.let(::add) }
        }
    }.onFailure { Log.w("Shelf", "Could not read $uri", it) }.getOrNull().orEmpty()

    private fun Cursor.text(column: String): String? =
        getColumnIndex(column).takeIf { it >= 0 }?.let(::getString)?.takeIf { it.isNotBlank() }

    private fun Cursor.long(column: String): Long =
        getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong) ?: 0

    private fun Cursor.int(column: String, default: Int = 0): Int =
        getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getInt) ?: default

    companion object {
        const val PERMISSION = "android.permission.READ_TV_LISTINGS"

        private val PROGRAM_COLUMNS = arrayOf(
            TvContract.PreviewPrograms._ID,
            TvContract.PreviewPrograms.COLUMN_PACKAGE_NAME,
            TvContract.PreviewPrograms.COLUMN_TITLE,
            TvContract.PreviewPrograms.COLUMN_EPISODE_TITLE,
            TvContract.PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER,
            TvContract.PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER,
            TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION,
            TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI,
            TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO,
            TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI,
            TvContract.PreviewPrograms.COLUMN_LOGO_URI,
            TvContract.PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            TvContract.PreviewPrograms.COLUMN_DURATION_MILLIS,
            TvContract.PreviewPrograms.COLUMN_INTENT_URI,
            TvContract.PreviewPrograms.COLUMN_BROWSABLE,
        )
    }
}

/**
 * Turns a published intent into one that is safe to start. It came from another app, so it may
 * only ever open that same app and never carries URI permissions of ours.
 */
fun ShelfItem.toIntent(): Intent? {
    val uri = intentUri ?: return null
    val intent = runCatching {
        when {
            uri.startsWith("intent:") -> Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
            uri.startsWith("android-app:") -> Intent.parseUri(uri, Intent.URI_ANDROID_APP_SCHEME)
            uri.startsWith("#Intent;") -> Intent.parseUri(uri, 0)
            else -> Intent(Intent.ACTION_VIEW, uri.toUri())
        }
    }.getOrNull() ?: return null
    if (intent.component != null && intent.component?.packageName != packageName) return null
    val uriGrants = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    intent.selector = null
    intent.clipData = null
    intent.setPackage(packageName)
    intent.flags = (intent.flags and uriGrants.inv()) or Intent.FLAG_ACTIVITY_NEW_TASK
    return intent
}
