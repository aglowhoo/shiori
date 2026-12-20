package app.shiori

import app.shiori.model.Folder
import app.shiori.model.FolderTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FolderTreeTest {
    private fun folder(id: String, parent: String? = null) = Folder(id, id, 0, parent)

    // read > dev > android、read > design、tweets
    private val tree = FolderTree(
        listOf(folder("read"), folder("dev", "read"), folder("android", "dev"), folder("design", "read"), folder("tweets")),
    )

    @Test fun opensFoldersThatHaveFolders() {
        assertNull(tree.levelOf(null))
        assertNull(tree.levelOf("tweets"))
        assertEquals("read", tree.levelOf("read"))
        assertEquals("read", tree.levelOf("design"))
        assertEquals("dev", tree.levelOf("android"))
        assertEquals(listOf("read", "dev", "android"), tree.pathTo("android").map { it.id })
        assertEquals(listOf("read", "tweets"), tree.childrenOf(null).map { it.id })
    }

    @Test fun limitsDepth() {
        assertTrue(tree.canAddTo(null))
        assertTrue(tree.canAddTo("dev"))
        assertFalse(tree.canAddTo("android"))
        assertTrue(tree.canMove("tweets", "dev"))
        assertFalse(tree.canMove("tweets", "android"))
        // 中身ごと移すので、中のフォルダの深さも数える
        assertTrue(tree.canMove("dev", "tweets"))
        assertFalse(tree.canMove("read", "tweets"))
    }

    @Test fun doesNotMoveIntoItself() {
        assertFalse(tree.canMove("dev", "dev"))
        assertFalse(tree.canMove("dev", "android"))
        assertFalse(tree.canMove("dev", "read"))
        assertTrue(tree.canMove("dev", null))
        assertFalse(tree.canMove("read", null))
    }
}
