package dev.atv.launcher.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import dev.atv.launcher.data.Profile

/** The large picture on the left that illustrates the focused row. */
@Immutable
internal sealed interface Art {
    data class Glyph(@param:DrawableRes val icon: Int, val hue: Hue) : Art
    data class App(val id: String) : Art
    data class Person(val profile: Profile) : Art
}

/** Background gradients for [Art.Glyph], like the coloured icons in Apple's Settings. */
internal enum class Hue(val top: Color, val bottom: Color) {
    Blue(Color(0xFF5AB0FF), Color(0xFF0A62E8)),
    Graphite(Color(0xFFA3A3AA), Color(0xFF5E5E64)),
    Indigo(Color(0xFF8C8AFF), Color(0xFF4A47D1)),
    Purple(Color(0xFFD08BFF), Color(0xFF8A3FE0)),
    Pink(Color(0xFFFF8FA8), Color(0xFFE8315F)),
    Orange(Color(0xFFFFBE5C), Color(0xFFF07A0A)),
    Green(Color(0xFF72E08D), Color(0xFF1FA54B)),
    Teal(Color(0xFF7ADFE8), Color(0xFF1390A6)),
    Red(Color(0xFFFF8A80), Color(0xFFE02D24)),
}

@Immutable
internal sealed interface Row

/** A small caption above a group of rows. */
internal class Header(val title: String) : Row

/**
 * A row that can have focus. The lambdas read observable state, so a row updates itself without
 * the page being rebuilt.
 */
internal class Item(
    val key: String,
    val title: String,
    val art: Art,
    val description: () -> String? = { null },
    val value: () -> String? = { null },
    val checked: () -> Boolean = { false },
    /** Shown in the row itself, before the title. */
    val lead: Art? = null,
    val chevron: Boolean = false,
    val destructive: Boolean = false,
    /** Null for rows that only show something. */
    val onSelect: (() -> Unit)? = null,
) : Row

/** One screen of Settings. [rows] is evaluated again whenever state it reads has changed. */
@Stable
internal class Page(
    val title: String,
    /** Key of the row that has focus first; by default the first one. */
    val start: String? = null,
    val body: Body = Body.List,
    val rows: () -> List<Row> = { emptyList() },
) {
    enum class Body { List, Dock, Text }
}

/** A page on the stack, with its remembered focus. */
@Stable
internal class OpenPage(val page: Page, position: Float) {
    val rows by derivedStateOf(page.rows)

    /** 1 = waiting to the right, 0 = on screen, -1 = covered by the next page. */
    val position = Animatable(position)
    var leaving by mutableStateOf(false)

    private var remembered by mutableIntStateOf(
        rows.indexOfFirst { it is Item && (page.start == null || it.key == page.start) }.coerceAtLeast(0),
    )

    /** Index of the focused row. Stays valid when rows disappear. */
    val index: Int
        get() {
            val at = remembered.coerceAtMost(rows.lastIndex)
            if (at < 0 || rows[at] is Item) return at
            return rows.indexOfFirst { it is Item }
        }
    val focused: Item? get() = rows.getOrNull(index) as? Item

    /** Moves focus up or down, skipping captions. Returns false at either end. */
    fun move(by: Int): Boolean {
        var next = index + by
        while (next in rows.indices && rows[next] !is Item) next += by
        if (next !in rows.indices) return false
        remembered = next
        return true
    }

    fun focus(item: Item) {
        remembered = rows.indexOf(item).coerceAtLeast(0)
    }
}
