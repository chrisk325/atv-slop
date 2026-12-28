package dev.atv.launcher.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember

@Stable
private class SwapEntry<T>(val value: T, start: Float) {
    val progress = Animatable(start)
}

/**
 * Shows [target], fading from whatever was shown before. [content] receives its own visibility
 * (0..1) to read while drawing; the old content leaves the composition once it is invisible.
 */
@Composable
fun <T : Any> Swap(
    target: T,
    spec: AnimationSpec<Float> = Motion.quick,
    content: @Composable (value: T, visibility: () -> Float) -> Unit,
) {
    val entries = remember { mutableStateListOf(SwapEntry(target, 1f)) }
    if (entries.last().value != target) {
        val returning = entries.firstOrNull { it.value == target }
        if (returning != null) entries.remove(returning)
        entries += returning ?: SwapEntry(target, 0f)
    }
    for (entry in entries) {
        key(entry.value) {
            val current = entry === entries.last()
            LaunchedEffect(current) {
                entry.progress.animateTo(if (current) 1f else 0f, spec)
                if (!current) entries.remove(entry)
            }
            content(entry.value) { entry.progress.value }
        }
    }
}
