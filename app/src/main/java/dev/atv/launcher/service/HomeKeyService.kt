package dev.atv.launcher.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import dev.atv.launcher.HomeActivity
import dev.atv.launcher.OverlayActivity
import dev.atv.launcher.data.Settings
import java.io.File

/**
 * Optional. Makes the remote's Home button behave like the TV button on a Siri Remote everywhere:
 * press for Home, press twice for the app switcher, hold for Control Center. It can also bring this
 * launcher forward when a TV insists on opening its stock launcher. It never reads screen content.
 *
 * It runs in its own small process: Android gives a key filter half a second to answer and otherwise
 * hands the press to the stock launcher, so it must not share a thread with a UI that may be busy.
 */
class HomeKeyService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var held = false

    private val onHold = Runnable {
        held = true
        startActivity(
            Intent(this, OverlayActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
        )
    }

    private val sleepReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this, sleepReceiver, IntentFilter(ACTION_SLEEP), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onDestroy() {
        unregisterReceiver(sleepReceiver)
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                held = false
                handler.postDelayed(onHold, HOLD_MS)
            }
            KeyEvent.ACTION_UP -> {
                handler.removeCallbacks(onHold)
                // HomeActivity itself recognises the second press and opens the app switcher.
                if (!held && !event.isCanceled) goHome()
            }
        }
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.packageName?.toString() !in STOCK_LAUNCHERS) return
        if (File(filesDir, Settings.OVERRIDE_MARKER).exists()) goHome()
    }

    override fun onInterrupt() = Unit

    private fun goHome() = startActivity(
        Intent(this, HomeActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    companion object {
        /** Sent by the launcher to put the TV to sleep, which only a service like this may do. */
        const val ACTION_SLEEP = "dev.atv.launcher.SLEEP"

        private const val HOLD_MS = 450L

        private val STOCK_LAUNCHERS = setOf(
            "com.google.android.tvlauncher",
            "com.google.android.apps.tv.launcherx",
            "com.google.android.leanbacklauncher",
            "com.amazon.tv.launcher",
            "com.mitv.tvhome.atv",
            "com.android.tv.launcher",
        )
    }
}
