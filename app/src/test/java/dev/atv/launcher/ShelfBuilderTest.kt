package dev.atv.launcher

import dev.atv.launcher.model.PreviewChannel
import dev.atv.launcher.model.ShelfBuilder
import dev.atv.launcher.model.ShelfItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfBuilderTest {
    private fun item(pkg: String, title: String, weight: Int = 0, at: Long = 0, episode: String? = null) =
        ShelfItem(
            id = "$pkg-$title-$episode", packageName = pkg, section = "", title = title,
            weight = weight, lastEngagement = at, season = episode?.let { "1" }, episode = episode,
        )

    @Test fun `continue watching comes before recommendations`() {
        val shelves = ShelfBuilder.build(
            channels = listOf(
                PreviewChannel(1, "nuvio", "Popular"),
                PreviewChannel(2, "nuvio", "Continue Watching"),
            ),
            previews = listOf(
                1L to item("nuvio", "Trending", weight = 99),
                2L to item("nuvio", "Second", weight = 1),
                2L to item("nuvio", "First", weight = 2),
            ),
            watchNext = emptyList(),
        )
        val items = shelves.getValue("nuvio")
        assertEquals(listOf("First", "Second", "Trending"), items.map { it.title })
        assertTrue(items[0].continueWatching)
        assertFalse(items[2].continueWatching)
        assertEquals("Popular", items[2].section)
    }

    @Test fun `a title published twice is shown once`() {
        val shelves = ShelfBuilder.build(
            channels = listOf(PreviewChannel(1, "nuvio", "Continue Watching")),
            previews = listOf(1L to item("nuvio", "Show", episode = "4")),
            watchNext = listOf(item("nuvio", "show ", at = 5, episode = "4"), item("nuvio", "Show", at = 9, episode = "5")),
        )
        assertEquals(listOf("5", "4"), shelves.getValue("nuvio").map { it.episode })
    }

    @Test fun `rows are kept per app and cannot be planted by another app`() {
        val shelves = ShelfBuilder.build(
            channels = listOf(PreviewChannel(1, "youtube", "Recommended")),
            previews = listOf(1L to item("youtube", "Video"), 1L to item("evil", "Spoof")),
            watchNext = listOf(item("netflix", "Movie")),
        )
        assertEquals(setOf("youtube", "netflix"), shelves.keys)
        assertEquals(listOf("Video"), shelves.getValue("youtube").map { it.title })
    }

    @Test fun `time left ignores synthetic durations`() {
        val base = item("a", "x")
        assertEquals(24, base.copy(positionMs = 36 * 60_000, durationMs = 60 * 60_000).minutesLeft)
        assertEquals(0, base.copy(positionMs = 40_000, durationMs = 100_000).minutesLeft)
        assertEquals(0.4f, base.copy(positionMs = 40_000, durationMs = 100_000).progress, 0.001f)
    }
}
