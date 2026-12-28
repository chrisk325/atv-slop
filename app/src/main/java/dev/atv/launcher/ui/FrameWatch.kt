package dev.atv.launcher.ui

import android.app.Activity
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import dev.atv.launcher.data.GlassQuality
import dev.atv.launcher.data.Settings

/**
 * Watches real frame times. If this TV's GPU cannot keep up with the current glass while things
 * are moving, "Automatic" quietly steps down one level and remembers it, so the launcher stays
 * smooth on hardware nobody could test in advance.
 */
object FrameWatch {
    private const val WINDOW = 90
    private const val MAX_SLOW = 26
    private const val STRIKES = 3

    fun attach(activity: Activity, settings: Settings) {
        val thread = HandlerThread("frames").apply { start() }
        val refresh = activity.windowManager.defaultDisplay.refreshRate.coerceIn(24f, 120f)
        val budget = (1_000_000_000L / refresh * 1.5f).toLong()
        var frames = 0
        var slow = 0
        var strikes = 0
        var lastFrame = 0L

        activity.window.addOnFrameMetricsAvailableListener(
            Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
                val now = System.nanoTime()
                // Isolated frames say nothing about animation smoothness.
                val continuous = now - lastFrame < 120_000_000L
                lastFrame = now
                if (!continuous) return@OnFrameMetricsAvailableListener

                frames++
                if (metrics.getMetric(FrameMetrics.TOTAL_DURATION) > budget) slow++
                if (frames >= WINDOW) {
                    if (slow > MAX_SLOW) strikes++ else if (strikes > 0) strikes--
                    frames = 0
                    slow = 0
                    if (strikes >= STRIKES) {
                        strikes = 0
                        activity.runOnUiThread {
                            if (settings.glass == GlassQuality.Automatic && settings.glassCap < 2) settings.glassCap++
                        }
                    }
                }
            },
            Handler(thread.looper),
        )
    }
}
