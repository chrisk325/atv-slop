package dev.atv.launcher.data

import android.content.Context
import android.content.Intent
import android.provider.Settings

/** Finds the settings screens a TV really has; manufacturers leave many of Android's out. */
object SystemScreens {
    private val known = HashMap<String, Boolean>()

    /** The first of [actions] that something on this TV handles, or null. */
    fun find(context: Context, vararg actions: String): Intent? = actions.firstOrNull { action ->
        known.getOrPut(action) { Intent(action).resolveActivity(context.packageManager) != null }
    }?.let { Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    /** Like [find], but falls back to the main settings screen, which every TV has. */
    fun open(context: Context, vararg actions: String): Intent =
        find(context, *actions) ?: Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
