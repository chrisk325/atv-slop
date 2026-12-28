package dev.atv.launcher.ui.settings

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import dev.atv.launcher.R
import dev.atv.launcher.data.Access
import dev.atv.launcher.data.AppEntry
import dev.atv.launcher.data.Appearance
import dev.atv.launcher.data.GlassQuality
import dev.atv.launcher.data.IconSize
import dev.atv.launcher.data.Profile
import dev.atv.launcher.data.SaverStyle
import dev.atv.launcher.data.ShelfStyle
import dev.atv.launcher.data.Sound
import dev.atv.launcher.data.SystemScreens
import dev.atv.launcher.model.Zone
import dev.atv.launcher.service.MediaAccessService
import dev.atv.launcher.ui.glass.GlassMode
import dev.atv.launcher.ui.home.HomeState
import dev.atv.launcher.ui.overlay.ConfirmOverlay
import dev.atv.launcher.ui.overlay.TextPromptOverlay
import dev.atv.launcher.ui.theme.AvatarGradients

/** What each page of Settings contains. How it looks and moves is up to [SettingsOverlay]. */
internal class SettingsPages(
    private val home: HomeState,
    private val dock: DockEditor,
    private val push: (Page) -> Unit,
    private val pop: () -> Unit,
) {
    private val graph = home.graph
    private val settings = graph.settings
    private val app = graph.app

    private fun text(id: Int, vararg args: Any): String = app.getString(id, *args)
    private fun plural(id: Int, count: Int): String = app.resources.getQuantityString(id, count, count)
    private fun onOff(on: Boolean) = text(if (on) R.string.set_on else R.string.set_off)

    /** Reads something Android only tells us when asked; asked again after returning from its screens. */
    private fun <T> system(read: () -> T): T = graph.accessVersion.let { read() }

    // Kinds of rows ---------------------------------------------------------------------------

    private fun link(title: String, art: Art, description: String?, value: () -> String? = { null }, page: () -> Page) =
        Item(title, title, art, { description }, value, chevron = true) { push(page()) }

    private fun toggle(title: String, art: Art, description: () -> String?, on: () -> Boolean, set: (Boolean) -> Unit) =
        Item(title, title, art, description, { onOff(on()) }) { set(!on()) }

    private fun action(
        title: String,
        art: Art,
        description: () -> String?,
        value: () -> String? = { null },
        chevron: Boolean = false,
        destructive: Boolean = false,
        run: () -> Unit,
    ) = Item(title, title, art, description, value, chevron = chevron, destructive = destructive, onSelect = run)

    private fun info(title: String, value: () -> String, art: Art, description: () -> String? = { null }) =
        Item(title, title, art, description, value)

    private class Option<T>(val value: T, val title: String, val description: String? = null, val art: Art? = null)

    /** Opens a list of [options] with a check mark next to the current one. */
    private fun <T> choice(
        title: String,
        art: Art,
        description: String,
        options: List<Option<T>>,
        current: () -> T,
        value: () -> String? = { options.firstOrNull { it.value == current() }?.title },
        set: (T) -> Unit,
    ) = link(title, art, description, value) {
        Page(title, start = options.firstOrNull { it.value == current() }?.title) {
            options.map { option ->
                Item(
                    option.title, option.title, option.art ?: art, { option.description ?: description },
                    checked = { option.value == current() }, lead = option.art,
                ) { set(option.value) }
            }
        }
    }

    // Root ------------------------------------------------------------------------------------

    fun root() = Page(text(R.string.settings)) {
        listOf(
            link(text(R.string.set_home), HOME, text(R.string.set_home_desc), { yesNo(isDefault()) }, ::defaultLauncher),
            link(text(R.string.dock), DOCK, text(R.string.set_dock_desc), ::dockCount, ::dock),
            link(text(R.string.set_hidden), HIDDEN, text(R.string.set_hidden_desc), ::hiddenCount, ::hiddenApps),
            link(text(R.string.set_appearance), LOOK, text(R.string.set_appearance_desc), page = ::appearance),
            link(text(R.string.set_shelf), SHELF, text(R.string.set_shelf_desc), page = ::topShelf),
            link(text(R.string.set_saver), SAVER, text(R.string.set_saver_desc), { minutes(settings.saverMinutes) }, ::screenSaver),
            link(text(R.string.set_profiles), PEOPLE, text(R.string.set_profiles_desc), { settings.profile.name }, ::profiles),
            nowPlaying(),
            action(text(R.string.set_reset), RESET, { text(R.string.set_reset_desc) }) {
                home.overlays.push(
                    ConfirmOverlay(
                        text(R.string.set_reset_title), text(R.string.set_reset_desc), text(R.string.set_reset_confirm),
                        destructive = true,
                    ) { graph.resetLayout() },
                )
            },
            action(text(R.string.set_tv), Art.Glyph(R.drawable.ic_tv, Hue.Graphite), { text(R.string.set_tv_desc) }, chevron = true) {
                home.actions.open(SystemScreens.open(app))
            },
            link(text(R.string.set_about), ABOUT, text(R.string.set_about_desc), page = ::about),
        )
    }

    private fun yesNo(yes: Boolean) = text(if (yes) R.string.set_yes else R.string.set_no)
    private fun isDefault() = system { graph.defaultHome.isDefault }
    private fun minutes(count: Int) = if (count <= 0) text(R.string.set_never) else plural(R.plurals.set_minutes, count)

    private fun dockCount() = text(R.string.set_dock_count, graph.layout.dock.size, settings.iconSize.columns)

    private fun hiddenCount() =
        graph.layout.hidden.count { it in graph.apps }.let { if (it == 0) text(R.string.set_hidden_none) else it.toString() }

    private fun nowPlaying(): Item {
        val component = ComponentName(app, MediaAccessService::class.java).flattenToString()
        val intent = SystemScreens.find(app, Access.nowPlayingIntent.action.orEmpty())
        val help = if (intent != null) text(R.string.set_playing_desc)
        else text(R.string.set_playing_adb, "adb shell cmd notification allow_listener $component")
        return action(
            text(R.string.set_playing), Art.Glyph(R.drawable.ic_music, Hue.Pink), { help },
            value = { onOff(system { Access.nowPlaying(app) }) }, chevron = intent != null,
        ) { intent?.let(home.actions::open) }
    }

    // Default launcher ------------------------------------------------------------------------

    private fun hasService() = system { Access.homeButton(app) }

    private fun defaultLauncher() = Page(text(R.string.set_home), start = text(R.string.set_make_default).takeUnless { isDefault() }) {
        val service = Art.Glyph(R.drawable.ic_tv_remote, Hue.Indigo)
        listOf(
            info(text(R.string.set_home_state), { yesNo(isDefault()) }, HOME) {
                text(if (isDefault()) R.string.set_home_state_yes else R.string.set_home_state_no)
            },
            action(text(R.string.set_make_default), HOME, { text(R.string.set_make_default_desc) }, chevron = true) {
                home.actions.requestDefaultHome()
            },
            action(
                text(R.string.set_home_button), service, { text(R.string.set_home_button_desc) },
                { onOff(hasService()) }, chevron = true,
            ) { home.actions.open(Access.homeButtonIntent) },
            toggle(
                text(R.string.set_replace_stock), Art.Glyph(R.drawable.ic_shield, Hue.Orange),
                { text(if (hasService()) R.string.set_replace_stock_desc else R.string.set_replace_stock_needs) },
                settings::overrideStockLauncher, { settings.overrideStockLauncher = it },
            ),
            link(
                text(R.string.set_other_ways), Art.Glyph(R.drawable.ic_monitor, Hue.Graphite),
                text(R.string.set_other_ways_desc), page = { Page(text(R.string.set_other_ways), body = Page.Body.Text) },
            ),
        )
    }

    class Step(val title: String, val text: String, val commands: List<String>)

    /** The "Other Ways" page: what to type on a computer. */
    fun adbSteps(): List<Step> {
        val stock = app.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }
            .firstOrNull { it != app.packageName && "settings" !in it }
            ?: "com.google.android.apps.tv.launcherx"
        return listOf(
            Step(text(R.string.set_adb_connect_title), text(R.string.set_adb_connect), listOf("adb connect <TV address>")),
            Step(text(R.string.set_adb_default_title), text(R.string.set_adb_default), listOf(graph.defaultHome.adbCommand)),
            Step(
                text(R.string.set_adb_stock_title), text(R.string.set_adb_stock),
                listOf("adb shell pm disable-user --user 0 $stock", "adb shell pm enable $stock"),
            ),
        )
    }

    // Dock and hidden apps --------------------------------------------------------------------

    private fun sortedApps(): List<AppEntry> = graph.apps.values.sortedBy { it.label.lowercase() }

    private fun dock() = Page(text(R.string.dock), body = Page.Body.Dock) {
        listOf(
            action(text(R.string.set_dock_reorder), DOCK, { text(R.string.set_dock_reorder_desc) }) { dock.enter() },
            Header(text(R.string.set_dock_apps)),
        ) + sortedApps().map { entry ->
            val inDock = { graph.layout.slotOf(entry.id)?.zone == Zone.Dock }
            Item(
                entry.id, entry.label, Art.App(entry.id),
                { text(if (inDock()) R.string.set_dock_in else R.string.set_dock_out) },
                checked = inDock, lead = Art.App(entry.id),
            ) { toggleDock(entry.id, inDock()) }
        }
    }

    private fun toggleDock(id: String, inDock: Boolean) {
        val capacity = settings.iconSize.columns
        when {
            inDock -> graph.edit { removeFromDock(id) }
            graph.layout.dock.size < capacity -> graph.edit { addToDock(id, it) }
            else -> {
                graph.sounds.play(Sound.Edge)
                home.actions.toast(text(R.string.set_dock_full, capacity))
            }
        }
    }

    private fun hiddenApps() = Page(text(R.string.set_hidden)) {
        // Hiding Settings itself would leave no obvious way back.
        sortedApps().filter { !it.isLauncherSettings }.map { entry ->
            val hidden = { entry.id in graph.layout.hidden }
            Item(
                entry.id, entry.label, Art.App(entry.id),
                { text(if (hidden()) R.string.set_hidden_app else R.string.set_shown_app) },
                value = { text(if (hidden()) R.string.set_hidden_state else R.string.set_shown_state) },
                lead = Art.App(entry.id),
            ) { graph.edit { if (hidden()) unhide(entry.id) else hide(entry.id) } }
        }
    }

    // Appearance ------------------------------------------------------------------------------

    private fun appearance() = Page(text(R.string.set_appearance)) {
        listOf(
            choice(
                text(R.string.set_appearance), Art.Glyph(R.drawable.ic_sun, Hue.Blue), text(R.string.set_theme_desc),
                listOf(
                    Option(Appearance.Automatic, text(R.string.set_automatic)),
                    Option(Appearance.Light, text(R.string.set_light)),
                    Option(Appearance.Dark, text(R.string.set_dark)),
                ),
                settings::appearance,
            ) { settings.appearance = it },
            choice(
                text(R.string.set_icon_size), Art.Glyph(R.drawable.ic_grid, Hue.Indigo), text(R.string.set_icon_size_desc),
                listOf(
                    Option(IconSize.Default, text(R.string.set_icon_default)),
                    Option(IconSize.Large, text(R.string.set_icon_large)),
                ),
                settings::iconSize,
            ) {
                settings.iconSize = it
                graph.relayout()
            },
            glass(),
            toggle(
                text(R.string.set_reduce_motion), Art.Glyph(R.drawable.ic_layers, Hue.Green),
                { text(R.string.set_reduce_motion_desc) }, settings::reduceMotion, { settings.reduceMotion = it },
            ),
            toggle(
                text(R.string.set_sounds), Art.Glyph(R.drawable.ic_speaker, Hue.Pink),
                { text(R.string.set_sounds_desc) }, settings::sounds, { settings.sounds = it },
            ),
        )
    }

    private fun glass(): Item {
        val sdk = Build.VERSION.SDK_INT
        val options = listOfNotNull(
            Option(GlassQuality.Automatic, text(R.string.set_automatic), text(R.string.set_glass_automatic_desc)),
            Option(GlassQuality.Liquid, text(R.string.set_glass_liquid), text(R.string.set_glass_liquid_desc)).takeIf { sdk >= 33 },
            Option(GlassQuality.Frosted, text(R.string.set_glass_frosted), text(R.string.set_glass_frosted_desc)).takeIf { sdk >= 31 },
            Option(GlassQuality.Performance, text(R.string.set_glass_performance), text(R.string.set_glass_performance_desc)),
        )
        return choice(
            text(R.string.set_glass), Art.Glyph(R.drawable.ic_sparkles, Hue.Teal),
            text(if (sdk >= 31) R.string.set_glass_desc else R.string.set_glass_limited),
            options, settings::glass,
            value = {
                val drawn = when (GlassMode.resolve(app, settings.glass, settings.glassCap)) {
                    GlassMode.Liquid -> R.string.set_glass_liquid
                    GlassMode.Frosted -> R.string.set_glass_frosted
                    GlassMode.Performance -> R.string.set_glass_performance
                }
                if (settings.glass == GlassQuality.Automatic) text(R.string.set_automatic_now, text(drawn)) else text(drawn)
            },
        ) {
            if (it == GlassQuality.Automatic) settings.glassCap = 0
            settings.glass = it
        }
    }

    // Top Shelf -------------------------------------------------------------------------------

    private fun topShelf() = Page(text(R.string.set_shelf)) {
        val publishing = sortedApps().filter { !graph.shelves[it.packageName].isNullOrEmpty() }
        val rows = listOf(
            shelfAccess(),
            choice(
                text(R.string.set_shelf_style), SHELF, text(R.string.set_shelf_style_desc),
                listOf(
                    Option(ShelfStyle.ContinueWatching, text(R.string.set_shelf_row), text(R.string.set_shelf_row_desc)),
                    Option(ShelfStyle.FullScreen, text(R.string.set_shelf_full), text(R.string.set_shelf_full_desc)),
                ),
                settings::shelfStyle,
            ) { settings.shelfStyle = it },
            action(
                text(R.string.set_shelf_restore), Art.Glyph(R.drawable.ic_eye, Hue.Teal),
                { text(R.string.set_shelf_restore_desc) },
                { settings.hiddenShelfItems.size.takeIf { it > 0 }?.toString() ?: text(R.string.set_hidden_none) },
            ) { settings.hiddenShelfItems = emptySet() },
        )
        if (publishing.isEmpty()) return@Page rows
        rows + Header(text(R.string.set_shelf_apps)) + publishing.map { entry ->
            val on = { entry.id !in settings.shelfDisabled }
            Item(
                entry.id, entry.label, Art.App(entry.id),
                {
                    val items = plural(R.plurals.set_items, graph.shelves[entry.packageName].orEmpty().size)
                    text(R.string.set_shelf_app_desc, items)
                },
                value = { onOff(on()) }, lead = Art.App(entry.id),
            ) { settings.shelfDisabled = if (on()) settings.shelfDisabled + entry.id else settings.shelfDisabled - entry.id }
        }
    }

    private fun shelfAccess(): Item {
        val art = Art.Glyph(R.drawable.ic_lock, Hue.Blue)
        val title = text(R.string.set_shelf_access)
        if (!graph.shelf.isSupported && graph.shelves.isEmpty()) {
            return info(title, { text(R.string.set_unavailable) }, art) { text(R.string.set_shelf_unsupported) }
        }
        val allowed = { system { graph.shelf.hasPermission } }
        return action(
            title, art,
            { text(if (allowed()) R.string.set_shelf_empty else R.string.set_shelf_access_desc) },
            { text(if (allowed()) R.string.set_allowed else R.string.set_allow) },
        ) { if (!allowed()) home.actions.requestShelfPermission() }
    }

    // Screen saver ----------------------------------------------------------------------------

    private fun screenSaver() = Page(text(R.string.set_saver)) {
        listOfNotNull(
            choice(
                text(R.string.set_saver_after), Art.Glyph(R.drawable.ic_timer, Hue.Orange), text(R.string.set_saver_after_desc),
                SAVER_MINUTES.map { Option(it, minutes(it)) }, settings::saverMinutes,
            ) { settings.saverMinutes = it },
            choice(
                text(R.string.set_shelf_style), SAVER, text(R.string.set_saver_desc),
                listOf(
                    Option(SaverStyle.Artwork, text(R.string.set_saver_artwork), text(R.string.set_saver_artwork_desc)),
                    Option(SaverStyle.Drift, text(R.string.set_saver_drift), text(R.string.set_saver_drift_desc)),
                ),
                settings::saverStyle,
            ) { settings.saverStyle = it },
            action(text(R.string.set_saver_now), Art.Glyph(R.drawable.ic_play, Hue.Purple), { text(R.string.set_saver_now_desc) }) {
                home.openSaver()
            },
            SystemScreens.find(app, Settings.ACTION_DREAM_SETTINGS)?.let { intent ->
                action(
                    text(R.string.set_saver_system), Art.Glyph(R.drawable.ic_tv, Hue.Graphite),
                    { text(R.string.set_saver_system_desc) }, chevron = true,
                ) { home.actions.open(intent) }
            },
        )
    }

    // Profiles --------------------------------------------------------------------------------

    private fun profiles() = Page(text(R.string.set_profiles)) {
        val list = settings.profiles
        list.map { profile ->
            Item(
                profile.id, profile.name, Art.Person(profile), { text(R.string.set_profile_desc) },
                value = { if (settings.profileId == profile.id) text(R.string.set_profile_current) else null },
                lead = Art.Person(profile), chevron = true,
            ) { push(profile(profile.id)) }
        } + listOfNotNull(
            action(text(R.string.set_profile_add), Art.Glyph(R.drawable.ic_user_plus, Hue.Green), { text(R.string.set_profile_add_desc) }) {
                home.overlays.push(TextPromptOverlay(text(R.string.set_profile_add), "", ::addProfile))
            }.takeIf { list.size < MAX_PROFILES },
        )
    }

    private fun addProfile(name: String) {
        if (name.isBlank()) return
        val used = settings.profiles.map { it.color }
        val color = AvatarGradients.indices.firstOrNull { it !in used } ?: 0
        settings.saveProfiles(settings.profiles + Profile(settings.newProfileId(), name.trim(), color))
    }

    private fun update(profile: Profile) =
        settings.saveProfiles(settings.profiles.map { if (it.id == profile.id) profile else it })

    private fun profile(id: String) = Page(text(R.string.set_profiles)) {
        // While a deleted profile's page slides away there is nothing left to show.
        val profile = settings.profiles.firstOrNull { it.id == id } ?: return@Page emptyList()
        val art = Art.Person(profile)
        val colors = app.resources.getStringArray(R.array.set_colors)
        listOfNotNull(
            action(text(R.string.set_profile_use), art, { text(R.string.set_profiles_desc) }) { graph.switchProfile(id) }
                .takeIf { settings.profileId != id },
            action(text(R.string.set_profile_name), art, { text(R.string.set_profile_desc) }, { profile.name }) {
                home.overlays.push(
                    TextPromptOverlay(text(R.string.set_profile_rename), profile.name) { name ->
                        if (name.isNotBlank()) update(profile.copy(name = name.trim()))
                    },
                )
            },
            choice(
                text(R.string.set_profile_color), art, text(R.string.set_profile_desc),
                colors.mapIndexed { i, name -> Option(i, name, art = Art.Person(profile.copy(color = i))) },
                { settings.profiles.firstOrNull { it.id == id }?.color },
            ) { color -> color?.let { update(profile.copy(color = it)) } },
            action(
                text(R.string.set_profile_delete), Art.Glyph(R.drawable.ic_trash, Hue.Red),
                { text(R.string.set_profile_delete_message) }, destructive = true,
            ) {
                home.overlays.push(
                    ConfirmOverlay(
                        text(R.string.set_profile_delete_title, profile.name), text(R.string.set_profile_delete_message),
                        text(R.string.delete), destructive = true,
                    ) { delete(id) },
                )
            }.takeIf { settings.profiles.size > 1 },
        )
    }

    private fun delete(id: String) {
        val rest = settings.profiles.filter { it.id != id }
        if (settings.profileId == id) graph.switchProfile(rest.first().id)
        pop()
        settings.saveProfiles(rest)
        settings.deleteLayout(id)
    }

    // About -----------------------------------------------------------------------------------

    private fun about() = Page(text(R.string.set_about)) {
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()
        val device = Art.Glyph(R.drawable.ic_tv, Hue.Graphite)
        listOf(
            info(text(R.string.set_version), { version }, ABOUT) { text(R.string.app_name) },
            info(text(R.string.set_device), { Build.MODEL }, device) { "${Build.MANUFACTURER} ${Build.MODEL}" },
            info(text(R.string.set_android), { Build.VERSION.RELEASE }, device) { Build.SUPPORTED_ABIS.joinToString() },
            info(text(R.string.set_glass_credit), { text(R.string.set_glass_credit_value) }, Art.Glyph(R.drawable.ic_sparkles, Hue.Teal)) {
                text(R.string.set_glass_credit_desc)
            },
            info(text(R.string.set_font_credit), { text(R.string.set_font_credit_value) }, Art.Glyph(R.drawable.ic_pencil, Hue.Orange)) {
                text(R.string.set_font_credit_desc)
            },
            info(text(R.string.set_icon_credit), { text(R.string.set_icon_credit_value) }, Art.Glyph(R.drawable.ic_grid, Hue.Purple)) {
                text(R.string.set_icon_credit_desc)
            },
        )
    }

    private companion object {
        val HOME = Art.Glyph(R.drawable.ic_home, Hue.Blue)
        val DOCK = Art.Glyph(R.drawable.ic_dock, Hue.Indigo)
        val HIDDEN = Art.Glyph(R.drawable.ic_eye_off, Hue.Graphite)
        val LOOK = Art.Glyph(R.drawable.ic_palette, Hue.Purple)
        val SHELF = Art.Glyph(R.drawable.ic_shelf, Hue.Orange)
        val SAVER = Art.Glyph(R.drawable.ic_sparkles, Hue.Teal)
        val PEOPLE = Art.Glyph(R.drawable.ic_user, Hue.Green)
        val RESET = Art.Glyph(R.drawable.ic_refresh, Hue.Red)
        val ABOUT = Art.Glyph(R.drawable.ic_info, Hue.Graphite)
        val SAVER_MINUTES = listOf(0, 1, 2, 5, 10, 15, 30)

        /** As many as Control Center has room for. */
        const val MAX_PROFILES = 7
    }
}
