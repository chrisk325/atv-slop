package dev.atv.launcher

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.core.app.ActivityOptionsCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import dev.atv.launcher.data.Access
import dev.atv.launcher.data.ShelfRepository
import dev.atv.launcher.ui.FrameWatch
import dev.atv.launcher.ui.Remote
import dev.atv.launcher.ui.home.HomeScreen
import dev.atv.launcher.ui.home.HomeState
import dev.atv.launcher.ui.overlay.ConfirmOverlay
import dev.atv.launcher.ui.overlay.HostActions
import dev.atv.launcher.ui.overlay.SaverOverlay
import dev.atv.launcher.ui.overlay.WelcomeOverlay
import dev.atv.launcher.ui.settings.SettingsOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class HomeActivity : ComponentActivity(), HostActions {
    private lateinit var state: HomeState
    private lateinit var remote: Remote

    // Springs need Compose's frame clock, which lifecycleScope does not have.
    private val animationScope = CoroutineScope(AndroidUiDispatcher.Main + SupervisorJob())
    private var idleJob: Job? = null
    private var visible = false
    private var visibleSince = 0L
    private var lastHomePress = 0L

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        graph.refreshAccess()
        if (!granted && !shouldShowRequestPermissionRationale(ShelfRepository.PERMISSION)) {
            // Denied for good (or this TV has no dialog): the app's settings page still works.
            open(
                Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", packageName, null),
                ),
            )
        }
    }
    private val homeRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        graph.refreshAccess()
        if (graph.defaultHome.isOutranked && !Access.homeButton(this)) {
            state.overlays.push(
                ConfirmOverlay(
                    title = getString(R.string.outranked_title),
                    message = getString(R.string.outranked_message),
                    confirm = getString(R.string.outranked_confirm),
                ) { open(Access.homeButtonIntent) },
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        state = HomeState(graph, animationScope, this)
        remote = Remote(lifecycleScope) { state.overlays.top ?: state }
        FrameWatch.attach(this, graph.settings)
        setContent { HomeScreen(state) }
        if (!graph.settings.welcomed) state.overlays.push(WelcomeOverlay(graph, this))
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        visibleSince = SystemClock.uptimeMillis()
    }

    override fun onResume() {
        super.onResume()
        state.onReturn()
        graph.refreshAccess()
        restartIdleTimer()
    }

    override fun onPause() {
        super.onPause()
        state.resumed = false
        idleJob?.cancel()
        remote.reset()
    }

    override fun onStop() {
        super.onStop()
        visible = false
    }

    override fun onDestroy() {
        animationScope.cancel()
        super.onDestroy()
    }

    /** Home was pressed. Twice quickly opens the app switcher, like the TV button on tvOS. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (handle(intent)) return
        val now = SystemClock.uptimeMillis()
        val returning = !visible || now - visibleSince < 500
        when {
            now - lastHomePress < DOUBLE_PRESS_MS -> state.openSwitcher()
            returning -> Unit // Coming back from an app keeps that app focused.
            !state.overlays.isEmpty -> state.overlays.closeAll()
            else -> state.goToTop()
        }
        lastHomePress = now
    }

    private fun handle(intent: Intent): Boolean {
        if (intent.getBooleanExtra(EXTRA_SAVER, false)) {
            intent.removeExtra(EXTRA_SAVER)
            state.openSaver()
            return true
        }
        if (intent.getBooleanExtra(EXTRA_SETTINGS, false)) {
            intent.removeExtra(EXTRA_SETTINGS)
            if (state.overlays.top !is SettingsOverlay) {
                state.overlays.closeAll()
                state.overlays.push(SettingsOverlay(state))
            }
            return true
        }
        return false
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        restartIdleTimer()
        return remote.dispatch(event) || super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        restartIdleTimer()
        return super.dispatchTouchEvent(event)
    }

    private fun restartIdleTimer() {
        idleJob?.cancel()
        val minutes = graph.settings.saverMinutes
        if (minutes <= 0 || !graph.settings.welcomed) return
        idleJob = lifecycleScope.launch {
            delay(minutes * 60_000L)
            if (state.overlays.top !is SaverOverlay && graph.nowPlaying.track?.playing != true) state.openSaver()
        }
    }

    // HostActions -------------------------------------------------------------------------------

    override fun open(intent: Intent): Boolean = try {
        val fade = ActivityOptionsCompat.makeCustomAnimation(this, R.anim.app_enter, R.anim.hold)
        startActivity(intent, fade.toBundle())
        true
    } catch (e: Exception) { // ActivityNotFound, or an app that exported its activity wrongly
        toast(getString(R.string.cannot_open))
        false
    }

    override fun requestShelfPermission() = permission.launch(ShelfRepository.PERMISSION)

    override fun requestDefaultHome() {
        for (intent in graph.defaultHome.requestIntents()) {
            if (runCatching { homeRequest.launch(intent) }.isSuccess) return
        }
        toast(getString(R.string.no_home_setting))
    }

    override fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_SAVER = "saver"
        const val EXTRA_SETTINGS = "settings"
        private const val DOUBLE_PRESS_MS = 420L
    }
}
