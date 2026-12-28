package dev.atv.launcher.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.atv.launcher.model.HomeLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.reflect.KProperty

enum class Appearance { Automatic, Light, Dark }
enum class IconSize(val columns: Int) { Default(6), Large(5) }
enum class ShelfStyle { ContinueWatching, FullScreen }

/** How glass is drawn. Automatic picks the best one the device's Android version supports. */
enum class GlassQuality { Automatic, Liquid, Frosted, Performance }
enum class SaverStyle { Artwork, Drift }

data class Profile(val id: String, val name: String, val color: Int)

/** All preferences. Values are observable Compose state backed by SharedPreferences. */
class Settings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var appearance by enum("appearance", Appearance.Dark)
    var iconSize by enum("icon_size", IconSize.Default)
    var shelfStyle by enum("shelf_style", ShelfStyle.ContinueWatching)
    var glass by enum("glass", GlassQuality.Automatic)

    /** How far Automatic glass has stepped down on this device: 0 Liquid, 1 Frosted, 2 Performance. */
    var glassCap by int("glass_cap", 0)
    var saverStyle by enum("saver_style", SaverStyle.Artwork)
    var saverMinutes by int("saver_minutes", 5)
    var sounds by bool("sounds", true)
    var reduceMotion by bool("reduce_motion", false)
    var welcomed by bool("welcomed", false)
    var shelfDisabled by set("shelf_disabled")
    var hiddenShelfItems by set("shelf_hidden_items")

    /** A file instead of a preference, because the Home button service reads it from its own process. */
    private val overrideMarker = File(context.filesDir, OVERRIDE_MARKER)
    private var overrides by mutableStateOf(overrideMarker.exists())
    var overrideStockLauncher: Boolean
        get() = overrides
        set(value) {
            overrides = value
            if (value) overrideMarker.createNewFile() else overrideMarker.delete()
        }

    var profiles: List<Profile> by mutableStateOf(loadProfiles())
        private set
    var profileId: String by mutableStateOf(prefs.getString("profile", null) ?: profiles.first().id)
        private set
    val profile: Profile get() = profiles.firstOrNull { it.id == profileId } ?: profiles.first()

    fun saveProfiles(list: List<Profile>) {
        if (list.isEmpty()) return
        profiles = list
        val json = JSONArray(list.map { JSONObject().put("id", it.id).put("name", it.name).put("color", it.color) })
        prefs.edit().putString("profiles", json.toString()).apply()
        if (list.none { it.id == profileId }) selectProfile(list.first().id)
    }

    fun selectProfile(id: String) {
        profileId = id
        prefs.edit().putString("profile", id).apply()
    }

    fun newProfileId(): String = UUID.randomUUID().toString()

    fun loadLayout(profile: String): HomeLayout? =
        prefs.getString("layout_$profile", null)?.let { runCatching { HomeLayout.fromJson(it) }.getOrNull() }

    fun saveLayout(profile: String, layout: HomeLayout) =
        prefs.edit().putString("layout_$profile", layout.toJson()).apply()

    fun deleteLayout(profile: String) = prefs.edit().remove("layout_$profile").apply()

    var recents: List<String>
        get() = prefs.getString("recents", null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
        set(value) = prefs.edit().putString("recents", value.joinToString("\n")).apply()

    private fun loadProfiles(): List<Profile> = runCatching {
        val array = JSONArray(prefs.getString("profiles", null))
        (0 until array.length()).map { i ->
            array.getJSONObject(i).let { Profile(it.getString("id"), it.getString("name"), it.getInt("color")) }
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: listOf(Profile("default", "Home", 0))

    private inline fun <reified T : Enum<T>> enum(key: String, default: T) = Pref(
        initial = prefs.getString(key, null)?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: default,
    ) { prefs.edit().putString(key, it.name).apply() }

    private fun bool(key: String, default: Boolean) =
        Pref(prefs.getBoolean(key, default)) { prefs.edit().putBoolean(key, it).apply() }

    private fun int(key: String, default: Int) =
        Pref(prefs.getInt(key, default)) { prefs.edit().putInt(key, it).apply() }

    private fun set(key: String) =
        Pref<Set<String>>(prefs.getStringSet(key, null)?.toSet().orEmpty()) {
            prefs.edit().putStringSet(key, it.toSet()).apply()
        }

    private class Pref<T>(initial: T, private val save: (T) -> Unit) {
        private var state by mutableStateOf(initial)
        operator fun getValue(owner: Any?, property: KProperty<*>): T = state
        operator fun setValue(owner: Any?, property: KProperty<*>, value: T) {
            if (value == state) return
            state = value
            save(value)
        }
    }

    companion object {
        const val OVERRIDE_MARKER = "override_stock_launcher"
    }
}
