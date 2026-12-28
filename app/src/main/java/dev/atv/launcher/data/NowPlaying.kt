package dev.atv.launcher.data

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.atv.launcher.service.MediaAccessService

data class Track(
    val packageName: String,
    val title: String,
    val artist: String,
    val art: ImageBitmap?,
    val playing: Boolean,
)

/** The media session currently playing on the device, for Control Center's Now Playing tab. */
class NowPlaying(private val context: Context) {
    var track by mutableStateOf<Track?>(null)
        private set

    private val main = Handler(Looper.getMainLooper())
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private var controller: MediaController? = null
    private var listening = false

    private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { attach(it.orEmpty()) }
    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onSessionDestroyed() = refresh()
    }

    /** Safe to call any time; does nothing until the user has granted notification access. */
    fun refresh() {
        if (!Access.nowPlaying(context)) {
            attach(emptyList())
            return
        }
        val component = ComponentName(context, MediaAccessService::class.java)
        runCatching {
            if (!listening) {
                sessions.addOnActiveSessionsChangedListener(sessionListener, component, main)
                listening = true
            }
            attach(sessions.getActiveSessions(component))
        }
    }

    fun togglePlay() {
        val c = controller ?: return
        if (track?.playing == true) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() = controller?.transportControls?.skipToNext() ?: Unit
    fun previous() = controller?.transportControls?.skipToPrevious() ?: Unit

    private fun attach(list: List<MediaController>) {
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        if (best?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = best
            best?.registerCallback(callback, main)
        }
        publish()
    }

    private fun publish() {
        val c = controller
        val meta = c?.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
        track = if (c == null || meta == null || title == null) null else Track(
            packageName = c.packageName,
            title = title,
            artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty(),
            art = (meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON))?.shrink(),
            playing = c.playbackState?.state == PlaybackState.STATE_PLAYING,
        )
    }

    private fun Bitmap.shrink(): ImageBitmap? = runCatching {
        val size = 256
        val software = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this
        software.scaledCrop(size, size).asImageBitmap()
    }.getOrNull()
}
