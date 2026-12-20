package app.shiori

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.shiori.data.ArticleRow
import app.shiori.data.ShioriDatabase
import app.shiori.data.buildShiori
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class MigrationTest {
    /** 以前の版で保存したデータを、失わずに開けること */
    @Test fun opensDatabaseFromVersion1() = runBlocking {
        val dir = createTempDirectory("shiori").toFile()
        try {
            val file = File(dir, "shiori.db")
            createVersion1(file)
            val db = Room.databaseBuilder<ShioriDatabase>(file.absolutePath).buildShiori(Dispatchers.IO)
            val rows = db.dao().bookmarks().first().associateBy { it.id }
            assertEquals("残すメモ", rows.getValue("plain").memo)
            // 画像のないページだけ、もう一度読みに行く
            assertEquals(listOf("plain"), db.dao().pendingIds())
            assertEquals(listOf("棚" to null), db.dao().folders().first().map { it.name to it.parentId })
            // 本文の表が増え、ブックマークを消すと一緒に消える
            db.dao().putArticle(ArticleRow("plain", "<p>本文</p>", savedAt = 1))
            assertEquals(listOf("plain"), db.dao().articleIds().first())
            db.dao().deleteArticlesOfDeleted()
            assertEquals(listOf("plain"), db.dao().articleIds().first())
            db.dao().putArticle(ArticleRow("picture", "<p>本文</p>", savedAt = 1))
            db.dao().setDeleted(listOf("picture"), deletedAt = 2, now = 2)
            db.dao().deleteArticlesOfDeleted()
            assertEquals(listOf("plain"), db.dao().articleIds().first())
            db.dao().purge("plain")
            assertEquals(emptyList(), db.dao().articleIds().first())
            db.close()
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createVersion1(file: File) {
        val schema = File("schemas/app.shiori.data.ShioriDatabase/1.json").readText()
        val connection = BundledSQLiteDriver().open(file.absolutePath)
        Regex(""""tableName": "(\w+)",\s*"createSql": "((?:[^"\\]|\\.)*)"""").findAll(schema).forEach { match ->
            val (table, sql) = match.destructured
            connection.execSQL(sql.replace("\${TABLE_NAME}", table).replace("\\\"", "\""))
        }
        Regex(""""createSql": "(CREATE INDEX(?:[^"\\]|\\.)*)"""").findAll(schema).forEach { match ->
            val (sql) = match.destructured
            connection.execSQL(sql.replace("\${TABLE_NAME}", if ("bookmarkId" in sql) "bookmark_tag" else "bookmark"))
        }
        val columns = "id, url, urlKey, title, titleEdited, description, siteName, imageUrl, memo, metaPending, createdAt, updatedAt"
        connection.execSQL("INSERT INTO bookmark ($columns) VALUES ('plain', 'https://e.com/1', 'e.com/1', 't', 0, '', '', NULL, '残すメモ', 0, 1, 1)")
        connection.execSQL("INSERT INTO bookmark ($columns) VALUES ('picture', 'https://e.com/2', 'e.com/2', 't', 0, '', '', 'https://e.com/i.png', '', 0, 2, 2)")
        connection.execSQL("INSERT INTO folder (id, name, colorIndex, position, updatedAt) VALUES ('f', '棚', 1, 0, 1)")
        connection.execSQL("PRAGMA user_version = 1")
        connection.close()
    }
}
