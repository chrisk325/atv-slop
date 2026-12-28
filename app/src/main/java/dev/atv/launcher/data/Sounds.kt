package dev.atv.launcher.data

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import dev.atv.launcher.R

enum class Sound { Move, Select, Back, Edge }

/** Soft navigation clicks. Loaded lazily and mixed natively, so playing one never costs a frame. */
class Sounds(context: Context, private val settings: Settings) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        ).build()

    private val ids = mapOf(
        Sound.Move to pool.load(context, R.raw.move, 1),
        Sound.Select to pool.load(context, R.raw.select, 1),
        Sound.Back to pool.load(context, R.raw.back, 1),
        Sound.Edge to pool.load(context, R.raw.edge, 1),
    )

    fun play(sound: Sound) {
        if (settings.sounds) ids[sound]?.let { pool.play(it, 0.6f, 0.6f, 1, 0, 1f) }
    }
}
