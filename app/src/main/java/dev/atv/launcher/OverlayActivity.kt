package dev.atv.launcher

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import dev.atv.launcher.data.Appearance
import dev.atv.launcher.ui.Remote
import dev.atv.launcher.ui.RemoteTarget
import dev.atv.launcher.ui.glass.GlassMode
import dev.atv.launcher.ui.glass.LocalGlassMode
import dev.atv.launcher.ui.overlay.ControlCenterOverlay
import dev.atv.launcher.ui.overlay.HostActions
import dev.atv.launcher.ui.overlay.OverlayLayer
import dev.atv.launcher.ui.overlay.OverlayStack
import dev.atv.launcher.ui.theme.TvTheme

/**
 * Control Center above another app, opened by holding Home while the Home button service is on.
 * The app keeps playing underneath. Its picture cannot be sampled, so the tiles are solid here.
 */
class OverlayActivity : ComponentActivity(), HostActions {
    private val overlays = OverlayStack()
    private val remote = Remote(lifecycleScope) { overlays.top ?: NoTarget }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        overlays.push(
            ControlCenterOverlay(
                graph, this,
                onSaver = { openHome(HomeActivity.EXTRA_SAVER) },
                onSettings = { openHome(HomeActivity.EXTRA_SETTINGS) },
            ),
        )
        setContent {
            val dark = when (graph.settings.appearance) {
                Appearance.Automatic -> isSystemInDarkTheme()
                Appearance.Light -> false
                Appearance.Dark -> true
            }
            TvTheme(dark) {
                CompositionLocalProvider(LocalGlassMode provides GlassMode.Performance) { OverlayLayer(overlays, null) }
            }
            if (overlays.isEmpty) LaunchedEffect(Unit) { finishQuietly() }
        }
    }

    override fun onResume() {
        super.onResume()
        graph.system.refresh()
        graph.nowPlaying.refresh()
    }

    override fun onPause() {
        super.onPause()
        remote.reset()
    }

    /** Holding Home again closes Control Center. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        overlays.closeAll()
    }

    /** Home was pressed, or one of the controls opened something. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        finishQuietly()
    }

    override fun onStop() {
        super.onStop()
        finish()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = remote.dispatch(event) || super.dispatchKeyEvent(event)

    private fun finishQuietly() {
        finish()
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun openHome(extra: String) {
        startActivity(
            Intent(this, HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(extra, true),
        )
    }

    // HostActions -------------------------------------------------------------------------------

    override fun open(intent: Intent): Boolean = try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) { // ActivityNotFound, or a screen that is not exported
        toast(getString(R.string.cannot_open))
        false
    }

    // These need the Home Screen's own dialogs.
    override fun requestShelfPermission() = openHome(HomeActivity.EXTRA_SETTINGS)
    override fun requestDefaultHome() = openHome(HomeActivity.EXTRA_SETTINGS)
    override fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    /** Receives presses while the last overlay is animating out. */
    private object NoTarget : RemoteTarget
}
