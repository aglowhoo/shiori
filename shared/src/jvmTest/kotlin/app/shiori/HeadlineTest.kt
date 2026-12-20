package app.shiori

import app.shiori.data.Headline
import app.shiori.data.headline
import app.shiori.model.Bookmark
import kotlin.test.Test
import kotlin.test.assertEquals

class HeadlineTest {
    private fun bookmark(url: String, title: String, memo: String = "", siteName: String = "") = Bookmark(
        id = "a", url = url, title = title, description = "", siteName = siteName, imageUrl = null, imageRatio = null,
        iconUrl = null, siteColor = null, memo = memo, sourceUrl = null, folderId = null, tags = emptyList(), isLoading = false, createdAt = 0,
    )

    @Test fun pageUsesTitleAndSite() {
        assertEquals(
            Headline("栞の歴史 / 紹介", "example.com"),
            bookmark("https://example.com/history", "栞の歴史 / 紹介").headline(),
        )
    }

    @Test fun postUsesItsTextAndAuthor() {
        val post = bookmark(
            "https://x.com/BarackObama/status/266031293945503744", "XユーザーのBarack Obama（@BarackObama）さん",
            memo = "Barack Obama（@BarackObama）\nFour more years.",
        )
        assertEquals(Headline("Four more years.", "Barack Obama（@BarackObama）"), post.headline())
    }

    @Test fun postFindsTextAfterOwnNoteAndStopsBeforeReplies() {
        val post = bookmark(
            "https://twitter.com/someone/status/1?s=20", "Xユーザーのsomeoneさん",
            memo = "あとで読む\n\nだれか（@someone）\n1行目\n2行目\n\n返信先\nほか（@other）\n元の話",
        )
        assertEquals(Headline("1行目 2行目", "だれか（@someone）"), post.headline())
    }

    @Test fun postWithoutTextKeepsTitle() {
        val post = bookmark("https://x.com/a/status/2", "Xユーザーのaさん", memo = "a（@a）", siteName = "X")
        assertEquals(Headline("Xユーザーのaさん", "X"), post.headline())
    }
}
