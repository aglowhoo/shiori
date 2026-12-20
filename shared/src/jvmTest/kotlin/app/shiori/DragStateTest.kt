package app.shiori

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.shiori.model.Bookmark
import app.shiori.model.Folder
import app.shiori.ui.DragState
import app.shiori.ui.DropTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DragStateTest {
    private val bookmark = Bookmark(
        id = "a", url = "https://example.com", title = "", description = "", siteName = "", imageUrl = null, siteColor = null,
        imageRatio = null, iconUrl = null, memo = "", sourceUrl = null, folderId = null, tags = emptyList(), isLoading = false, createdAt = 0,
    )

    @Test fun slipRisingUnderFingerIsNotATargetUntilMoved() {
        val drag = DragState(tapSlop = 16f)
        drag.place(DropTarget.Unsorted, Rect(0f, 500f, 100f, 900f))
        drag.start(setOf("a"), bookmark, Offset(50f, 600f))
        assertNull(drag.hovered)
        drag.moveTo(Offset(55f, 605f)) // 指の小さな震え
        assertNull(drag.hovered)
        drag.moveTo(Offset(60f, 640f))
        assertEquals(DropTarget.Unsorted, drag.hovered)
        // 一度動かしたら、元の位置に戻っても落とせる
        drag.moveTo(Offset(50f, 600f))
        assertEquals(DropTarget.Unsorted, drag.hovered)
    }

    @Test fun openedFolderIsTheTargetUntilMoved() {
        val drag = DragState(tapSlop = 16f)
        drag.start(setOf("a"), bookmark, Offset(50f, 100f))
        drag.moveTo(Offset(50f, 600f))
        drag.switchLevel("read")
        drag.place(DropTarget.Into("dev"), Rect(0f, 500f, 100f, 900f))
        // 切り替わる途中で指が動いても、出てきた栞には入れない
        drag.moveTo(Offset(50f, 640f))
        assertEquals(DropTarget.Into("read"), drag.hovered)
        drag.levelReady()
        drag.moveTo(Offset(50f, 645f))
        assertEquals(DropTarget.Into("dev"), drag.hovered)
        // 栞の並んでいない余白で離しても、開いたフォルダに入る。待っても外側へは戻らない
        drag.moveTo(Offset(500f, 645f))
        assertEquals(DropTarget.Into("read"), drag.hovered)
        assertNull(drag.under)
        // 棚から離れたら、どこにも入れない
        drag.moveTo(Offset(500f, 300f))
        assertNull(drag.hovered)
        // いちばん外側に戻った直後は、どこにも入れない
        drag.switchLevel(null)
        assertNull(drag.hovered)
    }

    @Test fun folderOnlyGoesWhereItFits() {
        val drag = DragState(tapSlop = 16f)
        drag.place(DropTarget.Into("read"), Rect(0f, 500f, 100f, 900f))
        drag.place(DropTarget.Root, Rect(110f, 500f, 200f, 900f))
        drag.start(Folder("dev", "技術", 0, "read"), Offset(300f, 600f)) { it == DropTarget.Root }
        drag.moveTo(Offset(50f, 600f))
        assertNull(drag.hovered)
        assertEquals(DropTarget.Into("read"), drag.under) // 入れられなくても、待てば開ける
        drag.moveTo(Offset(150f, 600f))
        assertEquals(DropTarget.Root, drag.hovered)
        drag.start(setOf("a"), bookmark, Offset(300f, 600f))
        drag.moveTo(Offset(150f, 600f))
        assertNull(drag.hovered) // ブックマークは「すべて」には入れられない
    }
}
