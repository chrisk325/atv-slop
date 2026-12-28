package dev.atv.launcher.ui.home

import android.content.res.Resources
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.drawscope.DrawScope
import dev.atv.launcher.R
import dev.atv.launcher.model.ShelfItem

/** The words that belong to one artwork: logo or title, facts, description and button labels. */
internal class Hero(
    val item: ShelfItem,
    val hasLogo: Boolean,
    val title: Picture,
    val facts: Picture?,
    /** The same without the remaining time, which is on the Resume button there. */
    val episode: Picture?,
    val about: Picture?,
    val play: Picture,
    val open: Picture,
) : Crossfade.Item() {
    /** -1..1: how far this page has slid sideways in the full-screen shelf. */
    val slide = Animatable(0f)
}

/** Builds a [Hero]. Call on a worker thread. */
internal fun ShelfType.hero(res: Resources, item: ShelfItem, appName: String, logo: Picture?): Hero {
    val left = item.minutesLeft.takeIf { it > 0 }?.let { res.timeLeft(it) }
    val episode = listOfNotNull(item.episodeLabel, item.episodeTitle)
    fun line(parts: List<String>) =
        if (parts.isEmpty()) null else picture(parts.joinToString(" · "), 27f, 600, 1100f)
    return Hero(
        item = item,
        hasLogo = logo != null,
        title = logo ?: picture(item.title, 68f, 700, 980f, lines = 2),
        facts = line(episode + listOfNotNull(left)),
        episode = line(episode),
        about = item.description?.let { picture(it, 27f, 500, 820f, lines = 3) },
        play = picture(
            text = SpannableStringBuilder(res.getString(if (item.progress > 0f) R.string.resume else R.string.play)).apply {
                if (left != null) {
                    val from = length
                    append("  ").append(left)
                    setSpan(ForegroundColorSpan(SECONDARY), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            },
            size = 27f, weight = 600, width = 520f, shadow = false,
        ),
        open = picture(res.getString(R.string.shelf_open_app, appName), 27f, 600, 420f, shadow = false),
    )
}

private val SECONDARY = Color.argb(150, 255, 255, 255)

internal fun Resources.timeLeft(minutes: Int): String =
    if (minutes < 60) getString(R.string.shelf_minutes_left, minutes)
    else getString(R.string.shelf_hours_left, minutes / 60, minutes % 60)

internal fun Resources.timeShort(minutes: Int): String =
    if (minutes < 60) getString(R.string.shelf_minutes_short, minutes)
    else getString(R.string.shelf_hours_short, minutes / 60, minutes % 60)

/** Title block at the top left while the dock shows, or at the lower left of the full-screen shelf. */
internal fun DrawScope.drawHeroes(scene: ShelfScene) {
    val page = scene.state.page.value
    if (page > 0.5f) return
    val full = scene.state.full.value
    val inDock = fade(1f - page * 2.4f) * fade(1f - full * 2.2f)
    val inFull = fade(full * 1.8f - 0.8f)
    val px = scene.px
    val heroes = scene.heroes.items
    for (i in heroes.indices) {
        val hero = heroes[i]
        val alpha = hero.alpha.value
        if (inDock > 0f) {
            val x = HomeMetrics.MARGIN * px
            var y = (75f - 260f * page + 90f * full) * px
            with(hero.title) { draw(x, y, alpha * inDock) }
            y += hero.title.height + 16f * px
            hero.facts?.run { draw(x, y, alpha * inDock * 0.92f) }
        }
        if (inFull > 0f) {
            val slide = hero.slide.value * px
            val x = HomeMetrics.MARGIN * px
            var y = (FULL_TEXT_BOTTOM + 46f * (1f - full)) * px
            // The further down, the further it travels: depth without a third dimension.
            hero.about?.run {
                y -= height
                draw(x + slide * 330f, y, alpha * inFull * 0.85f)
                y -= 12f * px
            }
            hero.episode?.run {
                y -= height
                draw(x + slide * 270f, y, alpha * inFull)
                y -= 12f * px
            }
            with(hero.title) { draw(x + slide * 200f, y - height - 10f * px, alpha * inFull) }
        }
    }
}

/** Smoothstep of a value that may run past 0..1. */
internal fun fade(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

private const val FULL_TEXT_BOTTOM = 838f
