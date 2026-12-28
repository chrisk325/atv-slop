package dev.atv.launcher.model

/** One entry in the Top Shelf, taken from the system TV provider. */
data class ShelfItem(
    val id: String,
    val packageName: String,
    val section: String,
    val title: String,
    val episodeTitle: String? = null,
    val season: String? = null,
    val episode: String? = null,
    val description: String? = null,
    val artUri: String? = null,
    val wideArt: Boolean = true,
    val logoUri: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val intentUri: String? = null,
    val continueWatching: Boolean = false,
    val lastEngagement: Long = 0,
    val weight: Int = 0,
) {
    /** 0..1, or 0 when the app did not report one. */
    val progress: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    val minutesLeft: Int
        // Some apps only know a percentage and publish a synthetic, very short duration.
        get() = if (durationMs >= 5 * 60_000 && positionMs in 1..durationMs)
            ((durationMs - positionMs + 59_999) / 60_000).toInt() else 0

    val episodeLabel: String?
        get() = when {
            season != null && episode != null -> "S$season, E$episode"
            episode != null -> "Episode $episode"
            else -> null
        }

    /** The same title often appears in both Watch Next and the app's own channel. */
    val dedupeKey: String
        get() = "${title.trim().lowercase()}|${season.orEmpty()}|${episode.orEmpty()}"
}

data class PreviewChannel(val id: Long, val packageName: String, val name: String)

object ShelfBuilder {
    private val resumeWords = listOf(
        "continue", "resume", "keep watching", "up next", "watch next", "next up", "on deck",
        "weiter", "reprendre", "continuer", "seguir viendo", "continuar", "riprendi", "продолж",
    )

    fun isResumeChannel(name: String): Boolean {
        val lower = name.lowercase()
        return resumeWords.any { it in lower }
    }

    /**
     * Builds the shelf for every package: things to resume first (newest first), then the app's
     * other rows in the order the app ranked them.
     */
    fun build(
        channels: List<PreviewChannel>,
        previews: List<Pair<Long, ShelfItem>>,
        watchNext: List<ShelfItem>,
        limitPerApp: Int = 20,
    ): Map<String, List<ShelfItem>> {
        val byChannel = previews.groupBy({ it.first }, { it.second })
        val result = LinkedHashMap<String, MutableList<ShelfItem>>()

        watchNext.sortedByDescending { it.lastEngagement }.forEach {
            result.getOrPut(it.packageName) { mutableListOf() } += it.copy(continueWatching = true)
        }

        channels.sortedByDescending { isResumeChannel(it.name) }.forEach { channel ->
            val items = byChannel[channel.id].orEmpty()
                .filter { it.packageName == channel.packageName }
                .sortedByDescending { it.weight }
            if (items.isEmpty()) return@forEach
            val resume = isResumeChannel(channel.name)
            result.getOrPut(channel.packageName) { mutableListOf() } += items.map {
                it.copy(
                    section = if (resume) CONTINUE_WATCHING else channel.name.ifBlank { it.section },
                    continueWatching = resume,
                )
            }
        }

        return result.mapValues { (_, items) ->
            items.sortedByDescending { it.continueWatching }
                .distinctBy { it.dedupeKey }
                .take(limitPerApp)
        }
    }

    const val CONTINUE_WATCHING = "Continue Watching"
}
