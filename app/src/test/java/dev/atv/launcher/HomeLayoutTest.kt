package dev.atv.launcher

import dev.atv.launcher.model.AppItem
import dev.atv.launcher.model.FolderItem
import dev.atv.launcher.model.HomeLayout
import dev.atv.launcher.model.Slot
import dev.atv.launcher.model.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class HomeLayoutTest {
    private fun apps(vararg ids: String) = ids.map(::AppItem)
    private fun HomeLayout.dockIds() = dock.map { it.id }
    private fun HomeLayout.gridIds() = grid.map { it.id }

    private val layout = HomeLayout(dock = apps("a", "b", "c"), grid = apps("d", "e", "f"))

    @Test fun `new apps are appended and removed apps disappear`() {
        val result = layout.reconcile(listOf("a", "c", "d", "e", "f", "z"), capacity = 6)
        assertEquals(listOf("a", "c"), result.dockIds())
        assertEquals(listOf("d", "e", "f", "z"), result.gridIds())
    }

    @Test fun `dock overflow spills to the front of the grid`() {
        val result = layout.reconcile(listOf("a", "b", "c", "d", "e", "f"), capacity = 2)
        assertEquals(listOf("a", "b"), result.dockIds())
        assertEquals(listOf("c", "d", "e", "f"), result.gridIds())
    }

    @Test fun `hidden apps stay hidden after an update`() {
        val hidden = layout.hide("e")
        val result = hidden.reconcile(listOf("a", "b", "c", "d", "e", "f"), capacity = 6)
        assertNull(result.slotOf("e"))
        assertEquals("e", result.unhide("e").gridIds().last())
    }

    @Test fun `moving within a row shifts neighbours`() {
        val result = layout.move("a", Slot(Zone.Dock, 2), capacity = 6)
        assertEquals(listOf("b", "c", "a"), result.dockIds())
    }

    @Test fun `moving into a full dock pushes the last app out`() {
        val result = layout.move("e", Slot(Zone.Dock, 0), capacity = 3)
        assertEquals(listOf("e", "a", "b"), result.dockIds())
        assertEquals(listOf("c", "d", "f"), result.gridIds())
    }

    @Test fun `moving into the last dock slot of a full dock keeps the moved app`() {
        val result = layout.move("e", Slot(Zone.Dock, 5), capacity = 3)
        assertEquals(listOf("a", "b", "e"), result.dockIds())
        assertEquals("c", result.gridIds().first())
        assertEquals(listOf("a", "b", "e"), layout.addToDock("e", 3).dockIds())
    }

    @Test fun `folders cannot enter the dock`() {
        val withFolder = layout.createFolder("d", "folder", "Games")
        assertSame(withFolder, withFolder.move("folder", Slot(Zone.Dock, 0), capacity = 6))
    }

    @Test fun `folder lifecycle`() {
        var result = layout.createFolder("e", "folder", "Entertainment")
        assertEquals(listOf("d", "folder", "f"), result.gridIds())

        result = result.moveToFolder("a", "folder")
        assertEquals(listOf("b", "c"), result.dockIds())
        assertEquals(listOf("e", "a"), result.folder("folder")!!.apps)

        result = result.reorderInFolder("folder", 0, 1).renameFolder("folder", "TV")
        assertEquals(FolderItem("folder", "TV", listOf("a", "e")), result.folder("folder"))

        result = result.moveOutOfFolder("a")
        assertEquals(listOf("d", "folder", "a", "f"), result.gridIds())

        // Removing the last app deletes the folder and leaves the app in its place.
        result = result.moveOutOfFolder("e")
        assertEquals(listOf("d", "e", "a", "f"), result.gridIds())
    }

    @Test fun `dissolving a folder keeps its apps`() {
        val result = layout.createFolder("d", "folder", "x").moveToFolder("e", "folder")
        assertEquals(listOf("d", "e", "f"), result.dissolveFolder("folder").gridIds())
    }

    @Test fun `an app moved into the folder it is alone in stays there`() {
        val single = layout.createFolder("d", "folder", "x")
        assertSame(single, single.moveToFolder("d", "folder"))
    }

    @Test fun `json round trip`() {
        val original = layout.createFolder("d", "folder", "Über \"TV\"").hide("f")
        assertEquals(original, HomeLayout.fromJson(original.toJson()))
    }
}
