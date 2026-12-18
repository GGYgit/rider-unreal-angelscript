package com.scriptacus.riderunrealangelscript.toolwindow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.awt.event.MouseEvent
import javax.swing.JTree
import javax.swing.SwingUtilities

class ScriptFilesPanelTest {
    private fun withTree(test: (JTree) -> Unit) = SwingUtilities.invokeAndWait {
        val tree = JTree(arrayOf("First.as", "Second.as"))
        tree.showsRootHandles = true
        tree.rowHeight = 24
        tree.setSize(480, 180)
        test(tree)
    }

    private fun click(tree: JTree, x: Int, y: Int, count: Int = 2, button: Int = MouseEvent.BUTTON1,
                      popup: Boolean = false) = MouseEvent(
        tree, MouseEvent.MOUSE_CLICKED, 0L, 0, x, y, count, popup, button
    )

    @Test
    fun fullRowOpensTheClickedFileRegardlessOfSelection() = withTree { tree ->
        tree.setSelectionRow(0)
        val bounds = tree.getRowBounds(1)
        val y = bounds.y + bounds.height / 2
        for (x in listOf(0, bounds.x, bounds.x + bounds.width / 2, tree.width - 1)) {
            assertEquals(tree.getPathForRow(1), fileRowAtDoubleClick(tree, click(tree, x, y)))
        }
    }

    @Test
    fun rowEdgesDoNotOpenAdjacentFilesOrExtendBelowTheTree() = withTree { tree ->
        val bounds = tree.getRowBounds(1)
        val x = tree.width - 1
        assertEquals(tree.getPathForRow(0), fileRowAtDoubleClick(tree, click(tree, x, bounds.y - 1)))
        assertEquals(tree.getPathForRow(1), fileRowAtDoubleClick(tree, click(tree, x, bounds.y)))
        assertNull(fileRowAtDoubleClick(tree, click(tree, x, bounds.y + bounds.height)))
        assertNull(fileRowAtDoubleClick(tree, click(tree, x, tree.height - 1)))
        assertNull(fileRowAtDoubleClick(tree, click(tree, -1, bounds.y)))
        assertNull(fileRowAtDoubleClick(tree, click(tree, tree.width, bounds.y)))
    }

    @Test
    fun onlyLeftDoubleClicksOpenFiles() = withTree { tree ->
        val y = tree.getRowBounds(0).y + 1
        assertNull(fileRowAtDoubleClick(tree, click(tree, 40, y, count = 1)))
        assertNull(fileRowAtDoubleClick(tree, click(tree, 40, y, button = MouseEvent.BUTTON2)))
        assertNull(fileRowAtDoubleClick(tree, click(tree, 40, y, button = MouseEvent.BUTTON3)))
        assertNull(fileRowAtDoubleClick(tree, click(tree, 40, y, popup = true)))
    }
}
