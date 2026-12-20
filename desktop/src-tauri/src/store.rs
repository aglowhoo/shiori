//! 手元のデータベース。
//!
//! IDはUUID、削除は印を付けるだけにしてある。書き換えるときの updatedAt は、今の時刻と「前の updatedAt + 1」の
//! 大きいほうにする。どちらも、ほかの端末と同期したときに食い違わないようにするため（`sync-spec`）。

use crate::meta::Meta;
use crate::rows::{ArticleTime, BookmarkRow, FolderRow, SyncedBookmark};
use crate::rules::{apply_edit, merge_note, tweet_id, url_key};
use rusqlite::{Connection, OptionalExtension, Result, Transaction, params};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::Path;
use uuid::Uuid;

const DAY: i64 = 24 * 60 * 60 * 1000;

const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS bookmark (
    id TEXT NOT NULL PRIMARY KEY,
    url TEXT NOT NULL,
    urlKey TEXT NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    titleEdited INTEGER NOT NULL DEFAULT 0,
    description TEXT NOT NULL DEFAULT '',
    siteName TEXT NOT NULL DEFAULT '',
    imageUrl TEXT,
    imageRatio REAL,
    iconUrl TEXT,
    siteColor INTEGER,
    memo TEXT NOT NULL DEFAULT '',
    sourceUrl TEXT,
    sourceKey TEXT,
    folderId TEXT,
    metaPending INTEGER NOT NULL DEFAULT 1,
    createdAt INTEGER NOT NULL,
    updatedAt INTEGER NOT NULL,
    deletedAt INTEGER
);
CREATE INDEX IF NOT EXISTS index_bookmark_urlKey ON bookmark (urlKey);
CREATE INDEX IF NOT EXISTS index_bookmark_folderId ON bookmark (folderId);
CREATE TABLE IF NOT EXISTS bookmark_tag (
    bookmarkId TEXT NOT NULL REFERENCES bookmark (id) ON DELETE CASCADE,
    tag TEXT NOT NULL,
    PRIMARY KEY (bookmarkId, tag)
);
CREATE TABLE IF NOT EXISTS folder (
    id TEXT NOT NULL PRIMARY KEY,
    name TEXT NOT NULL,
    colorIndex INTEGER NOT NULL,
    position INTEGER NOT NULL,
    updatedAt INTEGER NOT NULL,
    deletedAt INTEGER,
    parentId TEXT
);
CREATE TABLE IF NOT EXISTS article (
    bookmarkId TEXT NOT NULL PRIMARY KEY REFERENCES bookmark (id) ON DELETE CASCADE,
    html TEXT NOT NULL,
    savedAt INTEGER NOT NULL,
    position INTEGER NOT NULL DEFAULT 0,
    offset INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS setting (
    name TEXT NOT NULL PRIMARY KEY,
    value TEXT NOT NULL
);
";

/// 画面に出すブックマーク
#[derive(Serialize, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Bookmark {
    id: String,
    url: String,
    title: String,
    description: String,
    site_name: String,
    image_url: Option<String>,
    /// 画像の横÷縦
    image_ratio: Option<f64>,
    icon_url: Option<String>,
    site_color: Option<i32>,
    memo: String,
    source_url: Option<String>,
    folder_id: Option<String>,
    tags: Vec<String>,
    created_at: i64,
    /// ページの情報をまだ取れていない
    is_loading: bool,
    has_article: bool,
    /// Xのポストそのもの
    is_post: bool,
}

#[derive(Serialize, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Folder {
    id: String,
    name: String,
    color_index: i64,
    parent_id: Option<String>,
}

#[derive(Serialize, Debug)]
pub struct Library {
    bookmarks: Vec<Bookmark>,
    folders: Vec<Folder>,
}

#[derive(Serialize, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Added {
    pub id: String,
    pub already_saved: bool,
}

/// ブックマークと、その入れ先。まとめて移したものを元に戻すときは、1つずつ入れ先が違う
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Placement {
    id: String,
    folder_id: Option<String>,
}

/// ページの情報を取るために知りたいこと
pub struct PageRow {
    pub url: String,
    pub image_url: Option<String>,
    pub pending: bool,
}

/// 保存した本文と、前に読んでいたところ
#[derive(Serialize, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Reading {
    html: String,
    saved_at: i64,
    position: i64,
    offset: i64,
}

pub struct Store {
    db: Connection,
}

impl Store {
    pub fn open(path: &Path) -> Result<Self> {
        Self::prepare(Connection::open(path)?)
    }

    fn prepare(db: Connection) -> Result<Self> {
        db.pragma_update(None, "journal_mode", "WAL")?;
        db.pragma_update(None, "foreign_keys", true)?;
        db.execute_batch(SCHEMA)?;
        Ok(Self { db })
    }

    pub fn library(&self) -> Result<Library> {
        let mut folders = self
            .db
            .prepare("SELECT id, name, colorIndex, parentId FROM folder WHERE deletedAt IS NULL ORDER BY position, id")?
            .query_map([], |r| {
                Ok(Folder { id: r.get(0)?, name: r.get(1)?, color_index: r.get(2)?, parent_id: r.get(3)? })
            })?
            .collect::<Result<Vec<_>>>()?;
        // 入れ先がまだ届いていないものは、隠れてしまわないように外側へ出して見せる
        let known: HashSet<String> = folders.iter().map(|f| f.id.clone()).collect();
        let visible = |id: Option<String>| id.filter(|id| known.contains(id));
        for folder in &mut folders {
            folder.parent_id = visible(folder.parent_id.take());
        }

        let mut tags = all_tags(&self.db)?;
        let articles = self.article_ids()?;
        let bookmarks = self
            .db
            .prepare(
                "SELECT id, url, title, description, siteName, imageUrl, iconUrl, siteColor, memo, sourceUrl, folderId, createdAt,
                    metaPending, imageRatio
                 FROM bookmark WHERE deletedAt IS NULL ORDER BY createdAt DESC, id",
            )?
            .query_map([], |r| {
                let id: String = r.get(0)?;
                let url: String = r.get(1)?;
                Ok(Bookmark {
                    tags: tags.remove(&id).unwrap_or_default(),
                    has_article: articles.contains(&id),
                    id,
                    is_post: tweet_id(&url).is_some(),
                    url,
                    title: r.get(2)?,
                    description: r.get(3)?,
                    site_name: r.get(4)?,
                    image_url: r.get(5)?,
                    icon_url: r.get(6)?,
                    site_color: r.get(7)?,
                    memo: r.get(8)?,
                    source_url: r.get(9)?,
                    folder_id: visible(r.get(10)?),
                    created_at: r.get(11)?,
                    is_loading: r.get(12)?,
                    image_ratio: r.get(13)?,
                })
            })?
            .collect::<Result<Vec<_>>>()?;
        Ok(Library { bookmarks, folders })
    }

    /// 同じページがなければ追加する
    pub fn add(&self, url: &str, folder_id: Option<&str>, now: i64) -> Result<Added> {
        let key = url_key(url);
        if let Some(id) = find(&self.db, &key)? {
            return Ok(Added { id, already_saved: true });
        }
        let id = Uuid::new_v4().to_string();
        self.db.execute(
            "INSERT INTO bookmark (id, url, urlKey, folderId, createdAt, updatedAt) VALUES (?1, ?2, ?3, ?4, ?5, ?5)",
            params![id, url, key, folder_id, now],
        )?;
        Ok(Added { id, already_saved: false })
    }

    pub fn pending_ids(&self) -> Result<Vec<String>> {
        let mut query = self.db.prepare("SELECT id FROM bookmark WHERE metaPending = 1 AND deletedAt IS NULL")?;
        query.query_map([], |r| r.get(0))?.collect()
    }

    /// 消していないブックマークの、今のページ
    pub fn page(&self, id: &str) -> Result<Option<PageRow>> {
        self.db
            .query_row(
                "SELECT url, imageUrl, metaPending FROM bookmark WHERE id = ?1 AND deletedAt IS NULL",
                [id],
                |r| Ok(PageRow { url: r.get(0)?, image_url: r.get(1)?, pending: r.get(2)? }),
            )
            .optional()
    }

    pub fn set_meta_pending(&self, id: &str, pending: bool) -> Result<()> {
        self.db.execute("UPDATE bookmark SET metaPending = ?2 WHERE id = ?1", params![id, pending])?;
        Ok(())
    }

    /// 取れたページの情報を入れる。自分で付けた題名は残す
    pub fn set_meta(&self, id: &str, meta: &Meta, now: i64) -> Result<()> {
        self.db.execute(
            "UPDATE bookmark SET title = CASE WHEN titleEdited = 1 OR ?2 = '' THEN title ELSE ?2 END,
                description = ?3, siteName = ?4, imageUrl = ?5, imageRatio = NULL, iconUrl = ?6, siteColor = ?7,
                metaPending = 0, updatedAt = MAX(?8, updatedAt + 1)
             WHERE id = ?1",
            params![
                id,
                meta.title,
                meta.description,
                meta.site_name,
                meta.image_url,
                meta.icon_url,
                meta.site_color,
                now
            ],
        )?;
        Ok(())
    }

    /// 自動で入る文を、メモの後ろに足す
    pub fn add_note(&self, id: &str, note: &str, now: i64) -> Result<()> {
        add_note(&self.db, id, note, now)
    }

    /// ポストのブックマークを、中のURLのブックマークに変える。
    /// そのURLがすでに保存済みなら、メモとフォルダをそちらにまとめて、そのIDを返す
    pub fn follow_link(&mut self, id: &str, url: &str, note: &str, now: i64) -> Result<Option<String>> {
        let tx = self.db.transaction()?;
        let key = url_key(url);
        let existing = find(&tx, &key)?;
        match &existing {
            None => {
                tx.execute(
                    "UPDATE bookmark SET sourceUrl = url, sourceKey = urlKey, url = ?2, urlKey = ?3,
                        updatedAt = MAX(?4, updatedAt + 1) WHERE id = ?1",
                    params![id, url, key, now],
                )?;
                // 前のページの本文なので、新しいURLのものとしては見せない
                drop_article(&tx, id, now)?;
                add_note(&tx, id, note, now)?;
            }
            Some(existing) => {
                let post = tx.query_row("SELECT * FROM bookmark WHERE id = ?1", [id], BookmarkRow::read)?;
                add_note(&tx, existing, &post.memo, now)?;
                add_note(&tx, existing, note, now)?;
                tx.execute(
                    "UPDATE bookmark SET folderId = COALESCE(?2, folderId), sourceKey = COALESCE(sourceKey, ?4),
                        sourceUrl = COALESCE(sourceUrl, ?3), updatedAt = MAX(?5, updatedAt + 1) WHERE id = ?1",
                    params![existing, post.folder_id, post.url, post.url_key, now],
                )?;
                // 行を消すと、同期したほかの端末で生き返るので、消した印を付ける
                tx.execute(
                    "UPDATE bookmark SET deletedAt = ?2, updatedAt = MAX(?2, updatedAt + 1) WHERE id = ?1",
                    params![id, now],
                )?;
            }
        }
        tx.commit()?;
        Ok(existing)
    }

    /// ポストの中の別のURLも追加する。元のポストが同じでも別のページなので、URLだけで見分ける
    pub fn add_link(&self, post: &str, url: &str, note: &str, folder_id: Option<&str>, now: i64) -> Result<Added> {
        let key = url_key(url);
        let existing = self
            .db
            .query_row("SELECT id FROM bookmark WHERE urlKey = ?1 AND deletedAt IS NULL", [&key], |r| r.get(0))
            .optional()?;
        if let Some(id) = existing {
            return Ok(Added { id, already_saved: true });
        }
        let id = Uuid::new_v4().to_string();
        self.db.execute(
            "INSERT INTO bookmark (id, url, urlKey, memo, sourceUrl, sourceKey, folderId, createdAt, updatedAt)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?8)",
            params![id, url, key, note, post, url_key(post), folder_id, now],
        )?;
        Ok(Added { id, already_saved: false })
    }

    pub fn set_title(&self, id: &str, title: &str, now: i64) -> Result<()> {
        self.db.execute(
            "UPDATE bookmark SET title = ?2, titleEdited = 1, updatedAt = MAX(?3, updatedAt + 1) WHERE id = ?1",
            params![id, title.trim(), now],
        )?;
        Ok(())
    }

    pub fn edit_memo(&self, id: &str, before: &str, after: &str, now: i64) -> Result<()> {
        let current: Option<String> =
            self.db.query_row("SELECT memo FROM bookmark WHERE id = ?1", [id], |r| r.get(0)).optional()?;
        if let Some(current) = current {
            self.db.execute(
                "UPDATE bookmark SET memo = ?2, updatedAt = MAX(?3, updatedAt + 1) WHERE id = ?1",
                params![id, apply_edit(&current, before, after), now],
            )?;
        }
        Ok(())
    }

    pub fn add_tag(&mut self, id: &str, tag: &str, now: i64) -> Result<()> {
        self.change_tag("INSERT OR IGNORE INTO bookmark_tag (bookmarkId, tag) VALUES (?1, ?2)", id, tag, now)
    }

    pub fn remove_tag(&mut self, id: &str, tag: &str, now: i64) -> Result<()> {
        self.change_tag("DELETE FROM bookmark_tag WHERE bookmarkId = ?1 AND tag = ?2", id, tag, now)
    }

    fn change_tag(&mut self, sql: &str, id: &str, tag: &str, now: i64) -> Result<()> {
        let tx = self.db.transaction()?;
        if tx.execute(sql, [id, tag])? > 0 {
            tx.execute("UPDATE bookmark SET updatedAt = MAX(?2, updatedAt + 1) WHERE id = ?1", params![id, now])?;
        }
        tx.commit()
    }

    pub fn place(&mut self, placements: &[Placement], now: i64) -> Result<()> {
        let tx = self.db.transaction()?;
        for p in placements {
            tx.execute(
                "UPDATE bookmark SET folderId = ?2, updatedAt = MAX(?3, updatedAt + 1) WHERE id = ?1",
                params![p.id, p.folder_id, now],
            )?;
        }
        tx.commit()
    }

    /// 消した印を付ける。`deleted` が偽なら、印を外して元に戻す
    pub fn set_deleted(&mut self, ids: &[String], deleted: bool, now: i64) -> Result<()> {
        let tx = self.db.transaction()?;
        for id in ids {
            tx.execute(
                "UPDATE bookmark SET deletedAt = ?2, updatedAt = MAX(?3, updatedAt + 1) WHERE id = ?1",
                params![id, deleted.then_some(now), now],
            )?;
        }
        tx.commit()
    }

    pub fn create_folder(&self, name: &str, color: i64, parent_id: Option<&str>, now: i64) -> Result<String> {
        let id = Uuid::new_v4().to_string();
        self.db.execute(
            "INSERT INTO folder (id, name, colorIndex, position, updatedAt, parentId)
             VALUES (?1, ?2, ?3, (SELECT COALESCE(MAX(position), -1) + 1 FROM folder), ?4, ?5)",
            params![id, name.trim(), color, now, parent_id],
        )?;
        Ok(id)
    }

    pub fn update_folder(&self, id: &str, name: &str, color: i64, parent_id: Option<&str>, now: i64) -> Result<()> {
        self.db.execute(
            "UPDATE folder SET name = ?2, colorIndex = ?3, parentId = ?4, updatedAt = MAX(?5, updatedAt + 1) WHERE id = ?1",
            params![id, name.trim(), color, parent_id, now],
        )?;
        Ok(())
    }

    /// フォルダを消しても中身は消さず、1つ外側に出す
    pub fn delete_folder(&mut self, id: &str, now: i64) -> Result<()> {
        let tx = self.db.transaction()?;
        let parent: Option<String> = tx.query_row("SELECT parentId FROM folder WHERE id = ?1", [id], |r| r.get(0))?;
        tx.execute(
            "UPDATE bookmark SET folderId = ?2, updatedAt = MAX(?3, updatedAt + 1) WHERE folderId = ?1",
            params![id, parent, now],
        )?;
        tx.execute(
            "UPDATE folder SET parentId = ?2, updatedAt = MAX(?3, updatedAt + 1) WHERE parentId = ?1 AND deletedAt IS NULL",
            params![id, parent, now],
        )?;
        tx.execute(
            "UPDATE folder SET deletedAt = ?2, updatedAt = MAX(?2, updatedAt + 1) WHERE id = ?1",
            params![id, now],
        )?;
        tx.commit()
    }

    /// 消したブックマークの本文は場所を取るので、ブックマークの行より先に消す
    pub fn delete_articles_of_deleted(&self) -> Result<()> {
        self.db.execute(
            "DELETE FROM article WHERE bookmarkId IN (SELECT id FROM bookmark WHERE deletedAt IS NOT NULL)",
            [],
        )?;
        Ok(())
    }

    /// 消して30日たったものの中身を捨てる。行まで消すと、ほかの端末の古い内容から生き返るので残す
    pub fn purge_deleted(&mut self, now: i64) -> Result<()> {
        let before = now - 30 * DAY;
        let tx = self.db.transaction()?;
        tx.execute(
            "DELETE FROM bookmark_tag WHERE bookmarkId IN (SELECT id FROM bookmark WHERE deletedAt < ?1)",
            [before],
        )?;
        tx.execute(
            "UPDATE bookmark SET url = '', urlKey = '', title = '', description = '', siteName = '',
                imageUrl = NULL, imageRatio = NULL, iconUrl = NULL, siteColor = NULL, memo = '',
                sourceUrl = NULL, sourceKey = NULL, metaPending = 0
             WHERE deletedAt < ?1 AND url != ''",
            [before],
        )?;
        tx.commit()
    }

    pub fn setting(&self, name: &str) -> Result<Option<String>> {
        self.db.query_row("SELECT value FROM setting WHERE name = ?1", [name], |r| r.get(0)).optional()
    }

    pub fn set_setting(&self, name: &str, value: Option<&str>) -> Result<()> {
        match value {
            Some(value) => self.db.execute(
                "INSERT INTO setting (name, value) VALUES (?1, ?2) ON CONFLICT (name) DO UPDATE SET value = ?2",
                [name, value],
            )?,
            None => self.db.execute("DELETE FROM setting WHERE name = ?1", [name])?,
        };
        Ok(())
    }

    /// 書き換えた行の数。増えていれば、何か変わっている
    pub fn total_changes(&self) -> u64 {
        self.db.total_changes()
    }

    // ここから同期用。消したものも含めて読み書きする

    pub fn all_bookmarks(&self) -> Result<Vec<SyncedBookmark>> {
        let mut tags = all_tags(&self.db)?;
        let rows = bookmark_rows(&self.db)?.into_iter();
        Ok(rows.map(|row| SyncedBookmark { tags: tags.remove(&row.id).unwrap_or_default(), row }).collect())
    }

    pub fn all_folders(&self) -> Result<Vec<FolderRow>> {
        folder_rows(&self.db)
    }

    /// ほかの端末で変わった行を入れ、別々に変えたせいで起きる食い違いを直す
    pub fn receive(&mut self, bookmarks: &[&SyncedBookmark], folders: &[&FolderRow], now: i64) -> Result<()> {
        let tx = self.db.transaction()?;
        put_synced(&tx, bookmarks, folders)?;
        tidy(&tx, now)?;
        tx.commit()
    }

    pub fn article_times(&self) -> Result<Vec<ArticleTime>> {
        self.db
            .prepare("SELECT bookmarkId, savedAt, html = '' FROM article ORDER BY bookmarkId")?
            .query_map([], |r| Ok(ArticleTime { bookmark_id: r.get(0)?, saved_at: r.get(1)?, deleted: r.get(2)? }))?
            .collect()
    }

    pub fn article_ids(&self) -> Result<HashSet<String>> {
        let times = self.article_times()?.into_iter();
        Ok(times.filter(|a| !a.deleted).map(|a| a.bookmark_id).collect())
    }

    pub fn article(&self, id: &str) -> Result<Option<String>> {
        self.db
            .query_row("SELECT html FROM article WHERE bookmarkId = ?1 AND html != ''", [id], |r| r.get(0))
            .optional()
    }

    /// 本文を入れ替える。読んでいた位置は残す。待っている間にブックマークを消していたら入れない
    pub fn put_article(&self, id: &str, html: &str, saved_at: i64) -> Result<()> {
        self.db.execute(
            "INSERT INTO article (bookmarkId, html, savedAt)
             SELECT id, ?2, ?3 FROM bookmark WHERE id = ?1 AND deletedAt IS NULL
             ON CONFLICT (bookmarkId) DO UPDATE SET html = excluded.html, savedAt = excluded.savedAt",
            params![id, html, saved_at],
        )?;
        Ok(())
    }

    /// このパソコンで取り出した本文を入れる。時計が遅れていても、前の内容に負けない時刻を付ける
    pub fn save_article(&self, id: &str, html: &str, now: i64) -> Result<()> {
        let before: Option<i64> =
            self.db.query_row("SELECT savedAt FROM article WHERE bookmarkId = ?1", [id], |r| r.get(0)).optional()?;
        self.put_article(id, html, before.map_or(now, |before| now.max(before + 1)))
    }

    pub fn reading(&self, id: &str) -> Result<Option<Reading>> {
        self.db
            .query_row(
                "SELECT html, savedAt, position, offset FROM article WHERE bookmarkId = ?1 AND html != ''",
                [id],
                |r| Ok(Reading { html: r.get(0)?, saved_at: r.get(1)?, position: r.get(2)?, offset: r.get(3)? }),
            )
            .optional()
    }

    /// 読み込んで分かった、画像の横÷縦。端末ごとに違ってよいので、更新の時刻は変えず、同期も始めない
    pub fn set_image_ratio(&self, id: &str, image_url: &str, ratio: f64) -> Result<()> {
        self.db.execute(
            "UPDATE bookmark SET imageRatio = ?3 WHERE id = ?1 AND imageUrl = ?2",
            params![id, image_url, ratio],
        )?;
        Ok(())
    }

    /// 読んでいるところ。端末ごとのもので、同期はしない
    pub fn set_position(&self, id: &str, position: i64, offset: i64) -> Result<()> {
        self.db.execute(
            "UPDATE article SET position = ?2, offset = ?3 WHERE bookmarkId = ?1 AND html != ''",
            params![id, position, offset],
        )?;
        Ok(())
    }

    /// 本文を消した印を付ける。`at` は消した時刻。ほかの端末で消したものなら、その時刻
    pub fn drop_article(&self, id: &str, at: i64) -> Result<()> {
        drop_article(&self.db, id, at)
    }
}

fn find(db: &Connection, key: &str) -> Result<Option<String>> {
    db.query_row(
        "SELECT id FROM bookmark WHERE (urlKey = ?1 OR sourceKey = ?1) AND deletedAt IS NULL LIMIT 1",
        [key],
        |r| r.get(0),
    )
    .optional()
}

fn add_note(db: &Connection, id: &str, note: &str, now: i64) -> Result<()> {
    let memo: Option<String> =
        db.query_row("SELECT memo FROM bookmark WHERE id = ?1", [id], |r| r.get(0)).optional()?;
    let Some(memo) = memo else { return Ok(()) };
    let merged = merge_note(&memo, note);
    if merged != memo {
        db.execute(
            "UPDATE bookmark SET memo = ?2, updatedAt = MAX(?3, updatedAt + 1) WHERE id = ?1",
            params![id, merged, now],
        )?;
    }
    Ok(())
}

fn drop_article(db: &Connection, id: &str, at: i64) -> Result<()> {
    db.execute(
        "UPDATE article SET html = '', savedAt = MAX(?2, savedAt + 1), position = 0, offset = 0 WHERE bookmarkId = ?1",
        params![id, at],
    )?;
    Ok(())
}

fn bookmark_rows(db: &Connection) -> Result<Vec<BookmarkRow>> {
    db.prepare("SELECT * FROM bookmark ORDER BY id")?.query_map([], BookmarkRow::read)?.collect()
}

fn folder_rows(db: &Connection) -> Result<Vec<FolderRow>> {
    db.prepare("SELECT * FROM folder ORDER BY id")?.query_map([], FolderRow::read)?.collect()
}

/// ブックマークごとのタグを、付けた順に並べたもの
fn all_tags(db: &Connection) -> Result<HashMap<String, Vec<String>>> {
    let mut tags: HashMap<String, Vec<String>> = HashMap::new();
    let mut query = db.prepare("SELECT bookmarkId, tag FROM bookmark_tag ORDER BY rowid")?;
    let mut rows = query.query([])?;
    while let Some(row) = rows.next()? {
        tags.entry(row.get(0)?).or_default().push(row.get(1)?);
    }
    Ok(tags)
}

/// 行をまるごと入れ替える。ブックマークはタグも入れ替える
fn put_synced(tx: &Transaction, bookmarks: &[&SyncedBookmark], folders: &[&FolderRow]) -> Result<()> {
    for SyncedBookmark { row: r, tags } in bookmarks {
        // 行を消して入れ直すと本文も消えるので、書き換える
        tx.execute(
            "INSERT INTO bookmark (id, url, urlKey, title, titleEdited, description, siteName, imageUrl, imageRatio, iconUrl,
                siteColor, memo, sourceUrl, sourceKey, folderId, metaPending, createdAt, updatedAt, deletedAt)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19)
             ON CONFLICT (id) DO UPDATE SET url = ?2, urlKey = ?3, title = ?4, titleEdited = ?5, description = ?6,
                siteName = ?7, imageUrl = ?8, imageRatio = ?9, iconUrl = ?10, siteColor = ?11, memo = ?12, sourceUrl = ?13,
                sourceKey = ?14, folderId = ?15, metaPending = ?16, createdAt = ?17, updatedAt = ?18, deletedAt = ?19",
            params![
                r.id,
                r.url,
                r.url_key,
                r.title,
                r.title_edited,
                r.description,
                r.site_name,
                r.image_url,
                r.image_ratio,
                r.icon_url,
                r.site_color,
                r.memo,
                r.source_url,
                r.source_key,
                r.folder_id,
                r.meta_pending,
                r.created_at,
                r.updated_at,
                r.deleted_at
            ],
        )?;
        tx.execute("DELETE FROM bookmark_tag WHERE bookmarkId = ?1", [&r.id])?;
        for tag in tags {
            tx.execute("INSERT OR IGNORE INTO bookmark_tag (bookmarkId, tag) VALUES (?1, ?2)", [&r.id, tag])?;
        }
    }
    for f in folders {
        tx.execute(
            "INSERT INTO folder (id, name, colorIndex, position, updatedAt, deletedAt, parentId)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
             ON CONFLICT (id) DO UPDATE SET name = ?2, colorIndex = ?3, position = ?4, updatedAt = ?5, deletedAt = ?6,
                parentId = ?7",
            params![f.id, f.name, f.color_index, f.position, f.updated_at, f.deleted_at, f.parent_id],
        )?;
    }
    Ok(())
}

/// 2台で別々に変えたせいで起きる食い違いを直す（`sync-spec` の6）。どの端末でも同じ結果になるように決める
fn tidy(tx: &Transaction, now: i64) -> Result<()> {
    let folders: HashMap<String, FolderRow> = folder_rows(tx)?.into_iter().map(|f| (f.id.clone(), f)).collect();

    // 同じページを2台で別々に保存していたら、先に保存したほうにまとめる
    let mut pages: BTreeMap<String, Vec<BookmarkRow>> = BTreeMap::new();
    for row in bookmark_rows(tx)? {
        if row.deleted_at.is_none() && !row.url_key.is_empty() {
            pages.entry(row.url_key.clone()).or_default().push(row);
        }
    }
    let mut tags = all_tags(tx)?;
    for mut same in pages.into_values().filter(|same| same.len() > 1) {
        same.sort_by(|a, b| (a.created_at, &a.id).cmp(&(b.created_at, &b.id)));
        let mut same = same.into_iter();
        if let Some(keep) = same.next() {
            absorb(tx, keep, same, &mut tags, now)?;
        }
    }

    // 消えたフォルダの中身は、外側の残っているフォルダへ出す。まだ届いていないフォルダなら、届くのを待つ
    let is_gone =
        |id: &Option<String>| id.as_ref().and_then(|id| folders.get(id)).is_some_and(|f| f.deleted_at.is_some());
    let outer = |id: &Option<String>| {
        let mut current = id.clone();
        for _ in 0..=folders.len() {
            match current.as_ref().and_then(|id| folders.get(id)) {
                Some(folder) if folder.deleted_at.is_some() => current = folder.parent_id.clone(),
                _ => return current,
            }
        }
        None
    };
    for row in bookmark_rows(tx)?.iter().filter(|b| b.deleted_at.is_none() && is_gone(&b.folder_id)) {
        tx.execute(
            "UPDATE bookmark SET folderId = ?2, updatedAt = MAX(?3, updatedAt + 1) WHERE id = ?1",
            params![row.id, outer(&row.folder_id), now],
        )?;
    }
    for folder in folders.values().filter(|f| f.deleted_at.is_none() && is_gone(&f.parent_id)) {
        tx.execute(
            "UPDATE folder SET parentId = ?2, updatedAt = MAX(?3, updatedAt + 1) WHERE id = ?1",
            params![folder.id, outer(&folder.parent_id), now],
        )?;
    }

    // 親子が輪になっていたら、輪の中でいちばん新しく動かしたフォルダを外へ出す。
    // どの端末でも同じフォルダを外すので、時刻は変えない。比べるのは、上で外へ出す前の時刻
    let parents: HashMap<String, Option<String>> =
        folder_rows(tx)?.into_iter().filter(|f| f.deleted_at.is_none()).map(|f| (f.id, f.parent_id)).collect();
    for start in parents.keys() {
        let mut path: Vec<&String> = Vec::new();
        let mut current = Some(start);
        while let Some(id) = current {
            if let Some(from) = path.iter().position(|seen| *seen == id) {
                let newest = path[from..].iter().max_by_key(|id| (folders.get(**id).map_or(0, |f| f.updated_at), **id));
                if let Some(newest) = newest {
                    tx.execute("UPDATE folder SET parentId = NULL WHERE id = ?1", [newest])?;
                }
                break;
            }
            path.push(id);
            current = parents.get(id).and_then(Option::as_ref);
        }
    }
    Ok(())
}

/// 同じページが2つ以上あるとき、`others` のメモとタグを `keep` に移して消す
fn absorb(
    tx: &Transaction,
    keep: BookmarkRow,
    others: impl Iterator<Item = BookmarkRow>,
    tags: &mut HashMap<String, Vec<String>>,
    now: i64,
) -> Result<()> {
    let BookmarkRow { id, mut memo, mut folder_id, .. } = keep;
    for other in others {
        memo = merge_note(&memo, &other.memo);
        folder_id = folder_id.or(other.folder_id);
        for tag in tags.remove(&other.id).unwrap_or_default() {
            tx.execute("INSERT OR IGNORE INTO bookmark_tag (bookmarkId, tag) VALUES (?1, ?2)", [&id, &tag])?;
        }
        tx.execute(
            "UPDATE bookmark SET deletedAt = ?2, updatedAt = MAX(?2, updatedAt + 1) WHERE id = ?1",
            params![other.id, now],
        )?;
    }
    tx.execute(
        "UPDATE bookmark SET memo = ?2, folderId = ?3, updatedAt = MAX(?4, updatedAt + 1) WHERE id = ?1",
        params![id, memo, folder_id, now],
    )?;
    Ok(())
}

#[cfg(test)]
impl Store {
    pub fn in_memory() -> Self {
        Self::prepare(Connection::open_in_memory().unwrap()).unwrap()
    }

    /// 片付けをせずに、行だけを入れる
    pub fn put_synced(&mut self, bookmarks: &[&SyncedBookmark], folders: &[&FolderRow]) -> Result<()> {
        let tx = self.db.transaction()?;
        put_synced(&tx, bookmarks, folders)?;
        tx.commit()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::spec;
    use rusqlite::types::Value as Cell;
    use serde_json::{Map, Value, json};

    fn store() -> Store {
        Store::in_memory()
    }

    fn insert(store: &Store, table: &str, row: &Map<String, Value>) {
        let names: Vec<&str> = row.keys().map(String::as_str).collect();
        let values = row.values().map(|v| match v {
            Value::String(s) => Cell::Text(s.clone()),
            Value::Bool(b) => Cell::Integer(*b as i64),
            Value::Number(n) => n.as_i64().map_or_else(|| Cell::Real(n.as_f64().unwrap()), Cell::Integer),
            _ => Cell::Null,
        });
        let marks = vec!["?"; names.len()].join(", ");
        let sql = format!("INSERT INTO {table} ({}) VALUES ({marks})", names.join(", "));
        store.db.execute(&sql, rusqlite::params_from_iter(values)).unwrap();
    }

    fn fill(store: &Store, state: &Value) {
        for b in state["bookmarks"].as_array().unwrap() {
            insert(store, "bookmark", b["row"].as_object().unwrap());
            for tag in b["tags"].as_array().into_iter().flatten() {
                insert(store, "bookmark_tag", json!({ "bookmarkId": b["row"]["id"], "tag": tag }).as_object().unwrap());
            }
        }
    }

    /// すべての列を文字にしたもの。2つのデータベースが同じかを比べる
    fn dump(store: &Store, table: &str) -> Vec<String> {
        let mut query = store.db.prepare(&format!("SELECT * FROM {table} ORDER BY 1, 2")).unwrap();
        let columns = query.column_count();
        query
            .query_map([], |r| (0..columns).map(|i| r.get::<_, Cell>(i)).collect::<Result<Vec<_>>>())
            .unwrap()
            .map(|row| format!("{:?}", row.unwrap()))
            .collect()
    }

    fn updated_at(store: &Store, table: &str, id: &str) -> i64 {
        store.db.query_row(&format!("SELECT updatedAt FROM {table} WHERE id = ?1"), [id], |r| r.get(0)).unwrap()
    }

    #[test]
    fn purge_follows_the_spec() {
        let case = spec("purge.json");
        let (mut actual, expected) = (store(), store());
        fill(&actual, &case["before"]);
        fill(&expected, &case["after"]);
        actual.purge_deleted(case["now"].as_i64().unwrap()).unwrap();
        for table in ["bookmark", "bookmark_tag"] {
            assert_eq!(dump(&actual, table), dump(&expected, table));
        }
    }

    #[test]
    fn same_page_is_added_once() {
        let mut store = store();
        let first = store.add("https://example.com/a", None, 1).unwrap();
        let again = store.add("http://www.example.com/a/?utm_source=x", None, 2).unwrap();
        assert!(again.already_saved);
        assert_eq!(first.id, again.id);
        store.set_deleted(&[first.id], true, 3).unwrap();
        assert!(!store.add("https://example.com/a", None, 4).unwrap().already_saved);
    }

    /// 時計の進んだ端末から届いた行を変えても、前の内容に負けない時刻を付ける
    #[test]
    fn every_edit_moves_the_time_forward() {
        let mut store = store();
        let id = store.add("https://example.com/a", None, 1000).unwrap().id;
        let folder = store.create_folder("前", 0, None, 1000).unwrap();
        let mut last = 1000;
        let mut check = |store: &Store, what: &str| {
            let now = updated_at(store, "bookmark", &id);
            assert!(now > last, "{what}");
            last = now;
        };
        let place = |folder_id| [Placement { id: id.clone(), folder_id }];
        store.set_title(&id, "題名", 5).unwrap();
        check(&store, "題名");
        store.edit_memo(&id, "", "メモ", 5).unwrap();
        check(&store, "メモ");
        store.add_tag(&id, "タグ", 5).unwrap();
        check(&store, "タグを付ける");
        store.remove_tag(&id, "タグ", 5).unwrap();
        check(&store, "タグを外す");
        store.place(&place(Some(folder.clone())), 5).unwrap();
        check(&store, "移す");
        store.set_deleted(std::slice::from_ref(&id), true, 5).unwrap();
        check(&store, "消す");
        store.set_deleted(std::slice::from_ref(&id), false, 5).unwrap();
        check(&store, "戻す");
        store.set_meta(&id, &Meta { title: "取れた題名".into(), ..Default::default() }, 5).unwrap();
        check(&store, "ページの情報");
        store.add_note(&id, "自動の文", 5).unwrap();
        check(&store, "自動の文");
        store.follow_link(&id, "https://example.com/b", "", 5).unwrap();
        check(&store, "中のURLに変える");
        store.update_folder(&folder, "後", 1, None, 5).unwrap();
        assert_eq!(updated_at(&store, "folder", &folder), 1001);
        store.delete_folder(&folder, 5).unwrap();
        assert_eq!(updated_at(&store, "folder", &folder), 1002);
        check(&store, "フォルダが消えて外へ出る");
        store.place(&place(None), 9000).unwrap();
        assert_eq!(updated_at(&store, "bookmark", &id), 9000);
    }

    #[test]
    fn deleting_a_folder_moves_its_contents_out() {
        let mut store = store();
        let outer = store.create_folder("外", 0, None, 1).unwrap();
        let middle = store.create_folder("中", 0, Some(&outer), 1).unwrap();
        let inner = store.create_folder("内", 0, Some(&middle), 1).unwrap();
        store.add("https://example.com/a", Some(&middle), 1).unwrap();
        store.delete_folder(&middle, 2).unwrap();
        let library = store.library().unwrap();
        assert_eq!(library.bookmarks[0].folder_id.as_ref(), Some(&outer));
        assert_eq!(library.folders.iter().find(|f| f.id == inner).unwrap().parent_id.as_ref(), Some(&outer));
        assert_eq!(library.folders.len(), 2);
    }

    fn one(store: &Store, id: &str) -> Bookmark {
        store.library().unwrap().bookmarks.into_iter().find(|b| b.id == id).unwrap()
    }

    #[test]
    fn page_info_keeps_the_title_i_wrote() {
        let store = store();
        let id = store.add("https://example.com/a", None, 1).unwrap().id;
        assert_eq!(store.pending_ids().unwrap(), std::slice::from_ref(&id));
        let meta = |title: &str| Meta { title: title.into(), site_name: "サイト".into(), ..Default::default() };
        store.set_meta(&id, &meta("取れた題名"), 2).unwrap();
        assert!(store.pending_ids().unwrap().is_empty());
        store.set_meta(&id, &meta(""), 3).unwrap();
        assert_eq!(one(&store, &id).title, "取れた題名");
        store.set_title(&id, "自分の題名", 4).unwrap();
        store.set_meta(&id, &meta("取り直した題名"), 5).unwrap();
        assert_eq!((one(&store, &id).title.as_str(), one(&store, &id).site_name.as_str()), ("自分の題名", "サイト"));
    }

    #[test]
    fn link_in_a_post_is_saved_instead() {
        let mut store = store();
        let post = "https://x.com/a/status/1";
        let id = store.add(post, None, 1).unwrap().id;
        store.edit_memo(&id, "", "あとで", 2).unwrap();
        assert_eq!(store.follow_link(&id, "https://example.com/post", "A（@a）\n読んだ", 3).unwrap(), None);
        let saved = one(&store, &id);
        assert_eq!((saved.url.as_str(), saved.source_url.as_deref()), ("https://example.com/post", Some(post)));
        assert_eq!(saved.memo, "あとで\n\nA（@a）\n読んだ");
        // 同じポストも、中の記事も、保存済みと分かる
        assert_eq!(store.add("https://twitter.com/a/status/1?s=20", None, 4).unwrap().id, id);
        assert_eq!(store.add("https://example.com/post", None, 4).unwrap().id, id);
        // 同じポストの、別のURL
        let other = store.add_link(post, "https://example.org/2", "メモ", None, 5).unwrap();
        assert!(!other.already_saved);
        assert_eq!(one(&store, &other.id).source_url.as_deref(), Some(post));
        assert!(store.add_link(post, "https://example.org/2", "メモ", None, 6).unwrap().already_saved);
    }

    #[test]
    fn link_already_saved_is_merged() {
        let mut store = store();
        let folder = store.create_folder("F", 0, None, 1).unwrap();
        let old = store.add("https://example.com/post", None, 1).unwrap().id;
        store.edit_memo(&old, "", "前のメモ", 2).unwrap();
        let shared = store.add("https://x.com/a/status/1", Some(&folder), 3).unwrap().id;
        let to = store.follow_link(&shared, "https://example.com/post", "A（@a）\n読んだ", 4).unwrap();
        assert_eq!(to.as_ref(), Some(&old));
        assert_eq!(store.library().unwrap().bookmarks.len(), 1);
        let saved = one(&store, &old);
        assert_eq!(saved.memo, "前のメモ\n\nA（@a）\n読んだ");
        assert_eq!(saved.folder_id.as_ref(), Some(&folder));
        assert_eq!(saved.source_url.as_deref(), Some("https://x.com/a/status/1"));
    }

    #[test]
    fn articles_are_saved_and_dropped() {
        let mut store = store();
        let id = store.add("https://example.com/a", None, 1).unwrap().id;
        store.save_article(&id, "<p>本文</p>", 100).unwrap();
        store.set_position(&id, 3, 40).unwrap();
        assert!(one(&store, &id).has_article);
        // 時計が遅れていても、取り直したほうが新しい。読んでいたところは残す
        store.save_article(&id, "<p>新しい本文</p>", 50).unwrap();
        let reading = Reading { html: "<p>新しい本文</p>".into(), saved_at: 101, position: 3, offset: 40 };
        assert_eq!(store.reading(&id).unwrap(), Some(reading));
        store.drop_article(&id, 60).unwrap();
        assert_eq!(store.reading(&id).unwrap(), None);
        assert!(!one(&store, &id).has_article);
        store.set_deleted(std::slice::from_ref(&id), true, 200).unwrap();
        store.save_article(&id, "<p>消したあと</p>", 300).unwrap();
        assert_eq!(store.reading(&id).unwrap(), None);
    }

    #[test]
    fn contents_of_an_unknown_folder_stay_visible() {
        let store = store();
        store.add("https://example.com/a", Some("まだない"), 1).unwrap();
        store.create_folder("子", 0, Some("まだない"), 1).unwrap();
        let library = store.library().unwrap();
        assert_eq!(library.bookmarks[0].folder_id, None);
        assert_eq!(library.folders[0].parent_id, None);
    }
}
