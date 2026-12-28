package dev.atv.launcher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.atv.launcher.ui.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Things that replace one another by fading. Every item owns its opacity, so a change in the middle
 * of a fade simply continues from what is on screen.
 */
@Stable
internal class Crossfade<T : Crossfade.Item>(
    private val scope: CoroutineScope,
    private val fadeOut: AnimationSpec<Float>,
) {
    abstract class Item {
        val alpha = Animatable(0f)
        internal var leaving = false
        internal var job: Job? = null
    }

    var items: List<T> by mutableStateOf(emptyList())
        private set

    val current: T? get() = items.lastOrNull { !it.leaving }

    fun show(next: T?, fadeIn: AnimationSpec<Float> = Motion.artwork) {
        for (item in items) if (item !== next && !item.leaving) {
            item.leaving = true
            item.job?.cancel()
            item.job = scope.launch {
                item.alpha.animateTo(0f, fadeOut)
                items = items - item
            }
        }
        if (next == null) return
        items = items + next
        next.job = scope.launch { next.alpha.animateTo(1f, fadeIn) }
    }
}
