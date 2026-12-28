package dev.atv.launcher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.atv.launcher.Graph

/**
 * An app's icon drawn exactly like on the Home Screen, for menus, folders, the app switcher and
 * settings. Fills the size given by [modifier] (use a 5:3 box). [focus] and the tilts are read
 * while drawing: 0..1 adds the focused shadow, sheen and rim; tilts are -1..1.
 */
@Composable
fun TileImage(
    graph: Graph,
    id: String,
    modifier: Modifier,
    focus: () -> Float = { 0f },
    tiltX: () -> Float = { 0f },
    tiltY: () -> Float = { 0f },
) {}
