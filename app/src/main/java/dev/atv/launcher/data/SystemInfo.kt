package dev.atv.launcher.data

import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.atv.launcher.service.HomeKeyService
import java.util.Date

enum class NetworkKind { None, Wifi, Ethernet, Other }

/** Live system status shown in the clock pill and Control Center. */
class SystemInfo(private val context: Context) {
    var clock by mutableStateOf(formatClock())
        private set
    var network by mutableStateOf(NetworkKind.None)
        private set
    var vpn by mutableStateOf(false)
        private set
    var headphones by mutableStateOf<String?>(null)
        private set
    var controller by mutableStateOf(false)
        private set

    private val main = Handler(Looper.getMainLooper())
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)

    fun start() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }, filter)

        runCatching {
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(net: Network, caps: NetworkCapabilities) {
                    val kind = when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkKind.Ethernet
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkKind.Wifi
                        else -> NetworkKind.Other
                    }
                    val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    main.post { network = kind; vpn = isVpn }
                }

                override fun onLost(net: Network) {
                    main.post { network = NetworkKind.None; vpn = false }
                }
            })
        }
        refresh()
    }

    fun refresh() {
        clock = formatClock()
        headphones = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES }
            ?.productName?.toString()
        controller = InputDevice.getDeviceIds().any { id ->
            val sources = InputDevice.getDevice(id)?.sources ?: 0
            sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD &&
                sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
        }
    }

    private fun formatClock(): String = DateFormat.getTimeFormat(context).format(Date())
}

/** Everything about being the default Home app, with fallbacks for TVs that hide the setting. */
class DefaultHome(private val context: Context) {
    val isDefault: Boolean
        get() {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName == context.packageName
        }

    /**
     * The user picked us, yet Home still opens the stock launcher: Android lets a preinstalled
     * launcher declare a priority that installed apps cannot match.
     */
    val isOutranked: Boolean
        get() = Build.VERSION.SDK_INT >= 29 && !isDefault &&
            context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_HOME) == true

    /** The system's own "change Home app" screens, best first. */
    fun requestIntents(): List<Intent> = buildList {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = context.getSystemService(RoleManager::class.java)
            if (roles?.isRoleAvailable(RoleManager.ROLE_HOME) == true && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                add(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
            }
        }
        add(Intent(Settings.ACTION_HOME_SETTINGS))
        add(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
    }.filter { it.resolveActivity(context.packageManager) != null }

    val adbCommand: String
        get() = "adb shell cmd package set-home-activity ${context.packageName}/dev.atv.launcher.HomeActivity"
}

/** Permissions that Android keeps on dedicated settings pages. */
object Access {
    fun homeButton(context: Context): Boolean {
        val wanted = ComponentName(context, HomeKeyService::class.java)
        return Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.any { ComponentName.unflattenFromString(it) == wanted } == true
    }

    fun nowPlaying(context: Context): Boolean =
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?.split(':')?.any { ComponentName.unflattenFromString(it)?.packageName == context.packageName } == true

    val homeButtonIntent get() = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    val nowPlayingIntent get() = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
}

fun pauseAllMedia(context: Context) {
    val audio = context.getSystemService(AudioManager::class.java)
    for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
        audio.dispatchMediaKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PAUSE))
    }
}
