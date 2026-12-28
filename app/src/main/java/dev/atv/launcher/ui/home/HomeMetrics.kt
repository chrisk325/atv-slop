package dev.atv.launcher.ui.home

import dev.atv.launcher.data.IconSize
import dev.atv.launcher.ui.theme.lerp

/** Home Screen geometry in tvOS points on a 1920 x 1080 canvas, measured from tvOS 26. */
class HomeMetrics(size: IconSize) {
    val columns = size.columns
    val iconWidth = if (size == IconSize.Default) 250f else 300f
    val iconHeight = iconWidth * 0.6f
    private val gap = (CONTENT - columns * iconWidth) / (columns - 1)
    val pitchX = iconWidth + gap
    val rowPitch = iconHeight + 110f
    val corner = iconHeight * 0.18f
    val focusScale = 1.21f

    val platterPadding = 40f
    val platterWidth = CONTENT + platterPadding * 2
    val platterHeight = iconHeight + platterPadding * 2
    val platterLeft = MARGIN - platterPadding
    val platterRadius = corner + platterPadding

    /** Dock icon top while the Top Shelf shows, and once the page has scrolled to the grid. */
    private val dockShelf = 1014f - platterPadding - iconHeight
    private val dockGrid = 99f
    private val gridShelf = 1055f
    private val gridGrid = dockGrid + rowPitch

    /** Rows of the grid that fit under the dock. */
    val visibleRows = ((1080f - gridGrid) / rowPitch).toInt().coerceAtLeast(1)

    fun x(column: Float) = MARGIN + column * pitchX

    /**
     * Screen position of a row while the page is [page] of the way from shelf to grid. Row 0 is the
     * dock. Fractional rows are valid, so icons can fly smoothly between the dock and the grid.
     */
    fun y(row: Float, page: Float, scroll: Float): Float {
        val dock = lerp(dockShelf, dockGrid, page)
        val grid = lerp(gridShelf, gridGrid, page)
        val y = if (row <= 1f) lerp(dock, grid, row) else grid + (row - 1f) * rowPitch
        return y - scroll * rowPitch
    }

    companion object {
        const val MARGIN = 90f
        const val CONTENT = 1920f - MARGIN * 2
        const val WIDTH = 1920f
        const val HEIGHT = 1080f
    }
}
