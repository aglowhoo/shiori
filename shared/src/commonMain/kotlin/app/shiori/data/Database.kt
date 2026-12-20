package app.shiori.data

import androidx.room3.ConstructedBy
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.Transaction
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

// IDはUUID、削除は印を付けるだけにしてある。端末間で同期するときに、どの行が同じものかを見分けるため。
// 同期ではこの行をそのままJSONにして送るので、列の名前を変えるとほかの端末と話が合わなくなる。
//
// 書き換えるときの updatedAt は、いまの時刻と「前の updatedAt + 1」の大きいほうにする。
// 時計の進んだ端末から届いた行を編集しても、前の内容に負けて編集が消えないようにするため。本文の savedAt も同じ。

@Serializable
@Entity(tableName = "bookmark", indices = [Index("urlKey"), Index("folderId")])
data class BookmarkRow(
    @PrimaryKey val id: String,
    val url: String,
    val urlKey: String,
    val title: String = "",
    val titleEdited: Boolean = false,
    val description: String = "",
    val siteName: String = "",
    val imageUrl: String? = null,
    val imageRatio: Float? = null,
    val iconUrl: String? = null,
    val siteColor: Int? = null,
    val memo: String = "",
    /** ポストの中のURLを保存したときの、元のポスト。同じポストの保存し直しを見分けるキーも持つ */
    val sourceUrl: String? = null,
    val sourceKey: String? = null,
    val folderId: String? = null,
    /** ページ情報をまだ取得できていない */
    val metaPending: Boolean = true,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

@Entity(
    tableName = "bookmark_tag",
    primaryKeys = ["bookmarkId", "tag"],
    foreignKeys = [
        ForeignKey(
            entity = BookmarkRow::class,
            parentColumns = ["id"],
            childColumns = ["bookmarkId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class TagRow(val bookmarkId: String, val tag: String)

@Serializable
@Entity(tableName = "folder")
data class FolderRow(
    @PrimaryKey val id: String,
    val name: String,
    val colorIndex: Int,
    val position: Int,
    val updatedAt: Long,
    val deletedAt: Long? = null,
    val parentId: String? = null,
)

/** 端末に保存したページの本文。画像はファイルに置く */
@Entity(
    tableName = "article",
    foreignKeys = [
        ForeignKey(
            entity = BookmarkRow::class,
            parentColumns = ["id"],
            childColumns = ["bookmarkId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ArticleRow(
    @PrimaryKey val bookmarkId: String,
    val html: String,
    val savedAt: Long,
    /** 読んでいたところ */
    val position: Int = 0,
    val offset: Int = 0,
)

/** 本文を保存した時刻。[deleted] なら消した時刻 */
@Serializable
data class ArticleTime(val bookmarkId: String, val savedAt: Long, val deleted: Boolean = false)

@Serializable
data class SyncedBookmark(val row: BookmarkRow, val tags: List<String> = emptyList())

@Dao
interface ShioriDao {
    @Query("SELECT * FROM bookmark WHERE deletedAt IS NULL ORDER BY createdAt DESC")
    fun bookmarks(): Flow<List<BookmarkRow>>

    // ここから同期用。消したものも含めて読み書きする

    @Query("SELECT * FROM bookmark")
    suspend fun allBookmarks(): List<BookmarkRow>

    @Query("SELECT * FROM bookmark_tag ORDER BY rowid")
    suspend fun allTags(): List<TagRow>

    @Query("SELECT * FROM folder")
    suspend fun allFolders(): List<FolderRow>

    @Query("SELECT bookmarkId, savedAt, html = '' AS deleted FROM article")
    suspend fun articleTimes(): List<ArticleTime>

    @Query("SELECT tag FROM bookmark_tag WHERE bookmarkId = :id ORDER BY rowid")
    suspend fun tagsOf(id: String): List<String>

    @Upsert
    suspend fun upsertBookmark(row: BookmarkRow)

    @Upsert
    suspend fun upsertFolder(row: FolderRow)

    @Query("DELETE FROM bookmark_tag WHERE bookmarkId = :id")
    suspend fun clearTags(id: String)

    /** ほかの端末で変わったブックマークを、タグごと入れ替える */
    @Transaction
    suspend fun putSynced(rows: List<SyncedBookmark>) = rows.forEach { synced ->
        upsertBookmark(synced.row)
        clearTags(synced.row.id)
        synced.tags.forEach { insertTag(TagRow(synced.row.id, it)) }
    }

    @Transaction
    suspend fun putFolders(rows: List<FolderRow>) = rows.forEach { upsertFolder(it) }

    /** 親子が輪になったときに切る。どの端末でも同じフォルダを切るので、時刻は変えない */
    @Query("UPDATE folder SET parentId = NULL WHERE id = :id")
    suspend fun detachFolder(id: String)

    /** 同じページが2つあるとき、[others] のメモとタグを [keepId] に移して消す */
    @Transaction
    suspend fun absorb(keepId: String, others: List<String>, now: Long) {
        val keep = bookmark(keepId) ?: return
        var memo = keep.memo
        var folderId = keep.folderId
        for (id in others) {
            val other = bookmark(id) ?: continue
            memo = mergeNote(memo, other.memo)
            folderId = folderId ?: other.folderId
            tagsOf(id).forEach { insertTag(TagRow(keepId, it)) }
        }
        setDeleted(others, now, now)
        upsertBookmark(keep.copy(memo = memo, folderId = folderId, updatedAt = maxOf(now, keep.updatedAt + 1)))
    }

    @Query("SELECT * FROM bookmark_tag ORDER BY rowid")
    fun tags(): Flow<List<TagRow>>

    // 本文を消したときは、ほかの端末に伝えるため、本文を空にした行を消した時刻で残す

    @Query("SELECT bookmarkId FROM article WHERE html != ''")
    fun articleIds(): Flow<List<String>>

    @Query("SELECT * FROM article WHERE bookmarkId = :id AND html != ''")
    suspend fun article(id: String): ArticleRow?

    /** 本文を保存したか消した時刻 */
    @Query("SELECT savedAt FROM article WHERE bookmarkId = :id")
    suspend fun articleTime(id: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putArticle(row: ArticleRow)

    @Query("UPDATE article SET position = :position, `offset` = :offset WHERE bookmarkId = :id")
    suspend fun setReadingPosition(id: String, position: Int, offset: Int)

    /** 消したブックマークの本文は場所を取るので、ブックマークの行より先に消す */
    @Query("DELETE FROM article WHERE bookmarkId IN (SELECT id FROM bookmark WHERE deletedAt IS NOT NULL)")
    suspend fun deleteArticlesOfDeleted()

    /** @param at 消した時刻。ほかの端末で消したものなら、その時刻 */
    @Query("UPDATE article SET html = '', savedAt = MAX(:at, savedAt + 1), position = 0, `offset` = 0 WHERE bookmarkId = :id")
    suspend fun deleteArticle(id: String, at: Long)

    @Query("SELECT * FROM folder WHERE deletedAt IS NULL ORDER BY position")
    fun folders(): Flow<List<FolderRow>>

    @Query("SELECT * FROM bookmark WHERE id = :id")
    suspend fun bookmark(id: String): BookmarkRow?

    @Query("SELECT * FROM bookmark WHERE (urlKey = :urlKey OR sourceKey = :urlKey) AND deletedAt IS NULL LIMIT 1")
    suspend fun findByUrlKey(urlKey: String): BookmarkRow?

    @Query("SELECT id FROM bookmark WHERE metaPending = 1 AND deletedAt IS NULL")
    suspend fun pendingIds(): List<String>

    @Insert
    suspend fun insertBookmark(row: BookmarkRow)

    /** 同じページがなければ追加する。すでにあればその行を返す */
    @Transaction
    suspend fun insertIfNew(row: BookmarkRow): BookmarkRow? {
        val existing = findByUrlKey(row.urlKey)
        if (existing == null) insertBookmark(row)
        return existing
    }

    /** ポストの中のURL用。元のポストが同じでも別のページなので、URLだけで見分ける */
    @Query("SELECT COUNT(*) FROM bookmark WHERE urlKey = :urlKey AND deletedAt IS NULL")
    suspend fun countByUrlKey(urlKey: String): Int

    @Transaction
    suspend fun insertLinkIfNew(row: BookmarkRow): Boolean {
        if (countByUrlKey(row.urlKey) > 0) return false
        insertBookmark(row)
        return true
    }

    @Query(
        """UPDATE bookmark SET
            title = CASE WHEN titleEdited = 1 OR :title = '' THEN title ELSE :title END,
            description = :description, siteName = :siteName,
            imageUrl = :imageUrl, imageRatio = NULL, iconUrl = :iconUrl, siteColor = :siteColor,
            metaPending = 0, updatedAt = MAX(:now, updatedAt + 1)
            WHERE id = :id""",
    )
    suspend fun setMeta(
        id: String, title: String, description: String, siteName: String,
        imageUrl: String?, iconUrl: String?, siteColor: Int?, now: Long,
    )

    @Transaction
    suspend fun addNote(id: String, note: String, now: Long) {
        val memo = bookmark(id)?.memo ?: return
        val merged = mergeNote(memo, note)
        if (merged != memo) setMemo(id, merged, now)
    }

    @Query("UPDATE bookmark SET sourceUrl = url, sourceKey = urlKey, url = :url, urlKey = :urlKey, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun replaceUrl(id: String, url: String, urlKey: String, now: Long)

    @Query("UPDATE bookmark SET sourceUrl = :url, sourceKey = :key WHERE id = :id AND sourceUrl IS NULL")
    suspend fun setSourceIfNone(id: String, url: String, key: String)

    @Query("DELETE FROM bookmark WHERE id = :id")
    suspend fun purge(id: String)

    /**
     * ポストのブックマークを、中のURLのブックマークに変える。
     * @return そのURLがすでに保存済みなら、メモとフォルダをそちらにまとめて、そのIDを返す
     */
    @Transaction
    suspend fun followLink(id: String, url: String, urlKey: String, note: String, now: Long): String? {
        val post = bookmark(id) ?: return null
        val existing = findByUrlKey(urlKey)
        if (existing == null) {
            replaceUrl(id, url, urlKey, now)
            // 前のページの本文なので、新しいURLのものとしては見せない
            deleteArticle(id, now)
            addNote(id, note, now)
            return null
        }
        addNote(existing.id, post.memo, now)
        addNote(existing.id, note, now)
        if (post.folderId != null) move(listOf(existing.id), post.folderId, now)
        setSourceIfNone(existing.id, post.url, post.urlKey)
        // 行を消すと、同期したほかの端末で生き返るので、消した印を付ける
        setDeleted(listOf(id), now, now)
        return existing.id
    }

    @Transaction
    suspend fun editMemo(id: String, before: String, after: String, now: Long) {
        val memo = bookmark(id)?.memo ?: return
        setMemo(id, applyEdit(memo, before, after), now)
    }

    @Query("UPDATE bookmark SET metaPending = :pending WHERE id = :id")
    suspend fun setMetaPending(id: String, pending: Boolean)

    @Query("UPDATE bookmark SET imageRatio = :ratio WHERE id = :id")
    suspend fun setImageRatio(id: String, ratio: Float)

    @Query("UPDATE bookmark SET title = :title, titleEdited = 1, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun setTitle(id: String, title: String, now: Long)

    @Query("UPDATE bookmark SET memo = :memo, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun setMemo(id: String, memo: String, now: Long)

    @Query("UPDATE bookmark SET folderId = :folderId, updatedAt = MAX(:now, updatedAt + 1) WHERE id IN (:ids)")
    suspend fun move(ids: List<String>, folderId: String?, now: Long)

    @Query("UPDATE bookmark SET deletedAt = :deletedAt, updatedAt = MAX(:now, updatedAt + 1) WHERE id IN (:ids)")
    suspend fun setDeleted(ids: List<String>, deletedAt: Long?, now: Long)

    @Query(
        """UPDATE bookmark SET url = '', urlKey = '', title = '', description = '', siteName = '',
            imageUrl = NULL, imageRatio = NULL, iconUrl = NULL, siteColor = NULL, memo = '',
            sourceUrl = NULL, sourceKey = NULL, metaPending = 0
            WHERE deletedAt < :before AND url != ''""",
    )
    suspend fun stripDeleted(before: Long)

    @Query("DELETE FROM bookmark_tag WHERE bookmarkId IN (SELECT id FROM bookmark WHERE deletedAt < :before)")
    suspend fun deleteTagsOfDeleted(before: Long)

    /**
     * 消してしばらくたったものの中身を捨てる。行そのものは残す。
     * 行まで消すと、ほかの端末の古い内容が届いたときに、消したものが生き返ってしまう
     */
    @Transaction
    suspend fun purgeDeleted(before: Long) {
        deleteTagsOfDeleted(before)
        stripDeleted(before)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTag(row: TagRow)

    @Query("DELETE FROM bookmark_tag WHERE bookmarkId = :id AND tag = :tag")
    suspend fun deleteTag(id: String, tag: String)

    @Query("UPDATE bookmark SET updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun touch(id: String, now: Long)

    @Transaction
    suspend fun addTag(id: String, tag: String, now: Long) {
        insertTag(TagRow(id, tag))
        touch(id, now)
    }

    @Transaction
    suspend fun removeTag(id: String, tag: String, now: Long) {
        deleteTag(id, tag)
        touch(id, now)
    }

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM folder")
    suspend fun nextFolderPosition(): Int

    @Insert
    suspend fun insertFolder(row: FolderRow)

    @Query("UPDATE folder SET name = :name, colorIndex = :colorIndex, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun updateFolder(id: String, name: String, colorIndex: Int, now: Long)

    @Query("UPDATE folder SET parentId = :parentId, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun setFolderParent(id: String, parentId: String?, now: Long)

    @Query("SELECT parentId FROM folder WHERE id = :id")
    suspend fun parentOf(id: String): String?

    @Query("UPDATE bookmark SET folderId = :to, updatedAt = MAX(:now, updatedAt + 1) WHERE folderId = :id")
    suspend fun moveBookmarksOut(id: String, to: String?, now: Long)

    @Query("UPDATE folder SET parentId = :to, updatedAt = MAX(:now, updatedAt + 1) WHERE parentId = :id AND deletedAt IS NULL")
    suspend fun moveFoldersOut(id: String, to: String?, now: Long)

    @Query("UPDATE folder SET deletedAt = :now, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun markFolderDeleted(id: String, now: Long)

    /** フォルダを消しても中身は消さず、1つ外側に出す。いちばん外側のフォルダなら、ブックマークは未整理に戻る */
    @Transaction
    suspend fun deleteFolder(id: String, now: Long) {
        val parent = parentOf(id)
        moveBookmarksOut(id, parent, now)
        moveFoldersOut(id, parent, now)
        markFolderDeleted(id, now)
    }
}

@Database(entities = [BookmarkRow::class, TagRow::class, FolderRow::class, ArticleRow::class], version = 5)
@ConstructedBy(ShioriDatabaseConstructor::class)
abstract class ShioriDatabase : RoomDatabase() {
    abstract fun dao(): ShioriDao
}

@Suppress("KotlinNoActualForExpect")
expect object ShioriDatabaseConstructor : RoomDatabaseConstructor<ShioriDatabase> {
    override fun initialize(): ShioriDatabase
}

/** サイトの色を足す。画像がなかったページは、本文の画像と色を探すためにもう一度読みに行く */
private object AddSiteColor : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE bookmark ADD COLUMN siteColor INTEGER")
        connection.execSQL("UPDATE bookmark SET metaPending = 1 WHERE imageUrl IS NULL")
    }
}

private object AddSource : Migration(2, 3) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE bookmark ADD COLUMN sourceUrl TEXT")
        connection.execSQL("ALTER TABLE bookmark ADD COLUMN sourceKey TEXT")
    }
}

private object AddArticle : Migration(3, 4) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            """CREATE TABLE IF NOT EXISTS `article` (`bookmarkId` TEXT NOT NULL, `html` TEXT NOT NULL,
                `savedAt` INTEGER NOT NULL, `position` INTEGER NOT NULL, `offset` INTEGER NOT NULL, PRIMARY KEY(`bookmarkId`),
                FOREIGN KEY(`bookmarkId`) REFERENCES `bookmark`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )""",
        )
    }
}

private object AddFolderParent : Migration(4, 5) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE folder ADD COLUMN parentId TEXT")
    }
}

fun RoomDatabase.Builder<ShioriDatabase>.buildShiori(queryContext: CoroutineDispatcher): ShioriDatabase =
    setDriver(BundledSQLiteDriver())
        .addMigrations(AddSiteColor, AddSource, AddArticle, AddFolderParent)
        .setQueryCoroutineContext(queryContext)
        .build()
