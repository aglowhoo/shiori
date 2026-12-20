//! 同期でやり取りする行と、2つの端末で違う内容になったときにどちらを残すか（`sync-spec` の2と5）。

use rusqlite::{Result, Row};
use serde::{Deserialize, Serialize};
use std::cmp::Ordering;

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct BookmarkRow {
    pub id: String,
    pub url: String,
    pub url_key: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub title_edited: bool,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub site_name: String,
    pub image_url: Option<String>,
    pub image_ratio: Option<f64>,
    pub icon_url: Option<String>,
    pub site_color: Option<i32>,
    #[serde(default)]
    pub memo: String,
    pub source_url: Option<String>,
    pub source_key: Option<String>,
    pub folder_id: Option<String>,
    #[serde(default = "yes")]
    pub meta_pending: bool,
    pub created_at: i64,
    pub updated_at: i64,
    pub deleted_at: Option<i64>,
}

fn yes() -> bool {
    true
}

/// ブックマークの行とタグ。どちらが新しいかは、まとめて決める
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct SyncedBookmark {
    pub row: BookmarkRow,
    #[serde(default)]
    pub tags: Vec<String>,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct FolderRow {
    pub id: String,
    pub name: String,
    pub color_index: i64,
    pub position: i64,
    pub updated_at: i64,
    pub deleted_at: Option<i64>,
    pub parent_id: Option<String>,
}

/// 本文を保存した時刻。`deleted` なら消した時刻
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct ArticleTime {
    pub bookmark_id: String,
    pub saved_at: i64,
    #[serde(default)]
    pub deleted: bool,
}

impl BookmarkRow {
    /// `SELECT *` の行を読む
    pub fn read(r: &Row) -> Result<Self> {
        Ok(Self {
            id: r.get("id")?,
            url: r.get("url")?,
            url_key: r.get("urlKey")?,
            title: r.get("title")?,
            title_edited: r.get("titleEdited")?,
            description: r.get("description")?,
            site_name: r.get("siteName")?,
            image_url: r.get("imageUrl")?,
            image_ratio: r.get("imageRatio")?,
            icon_url: r.get("iconUrl")?,
            site_color: r.get("siteColor")?,
            memo: r.get("memo")?,
            source_url: r.get("sourceUrl")?,
            source_key: r.get("sourceKey")?,
            folder_id: r.get("folderId")?,
            meta_pending: r.get("metaPending")?,
            created_at: r.get("createdAt")?,
            updated_at: r.get("updatedAt")?,
            deleted_at: r.get("deletedAt")?,
        })
    }
}

impl FolderRow {
    /// `SELECT *` の行を読む
    pub fn read(r: &Row) -> Result<Self> {
        Ok(Self {
            id: r.get("id")?,
            name: r.get("name")?,
            color_index: r.get("colorIndex")?,
            position: r.get("position")?,
            updated_at: r.get("updatedAt")?,
            deleted_at: r.get("deletedAt")?,
            parent_id: r.get("parentId")?,
        })
    }
}

/// 大きいほうを残す。画像の縦横比と metaPending は、端末ごとに違ってよいので比べない
pub fn bookmark_order(a: &SyncedBookmark, b: &SyncedBookmark) -> Ordering {
    let key = |x: &SyncedBookmark| (x.row.updated_at, x.row.deleted_at.is_none(), x.row.url.is_empty());
    key(a).cmp(&key(b)).then_with(|| compare_texts(&bookmark_texts(a), &bookmark_texts(b)))
}

/// 大きいほうを残す
pub fn folder_order(a: &FolderRow, b: &FolderRow) -> Ordering {
    let key = |x: &FolderRow| (x.updated_at, x.deleted_at.is_none(), x.parent_id.is_none());
    key(a).cmp(&key(b)).then_with(|| compare_texts(&folder_texts(a), &folder_texts(b)))
}

/// 時刻が同じなら、消したほうより保存したほうを残す
pub fn article_order(a: &ArticleTime, b: &ArticleTime) -> Ordering {
    (a.saved_at, !a.deleted).cmp(&(b.saved_at, !b.deleted))
}

fn bookmark_texts(b: &SyncedBookmark) -> Vec<String> {
    let r = &b.row;
    let mut texts = vec![
        r.url.clone(),
        r.memo.clone(),
        r.title.clone(),
        text(&r.folder_id),
        text(&r.source_url),
        text(&r.source_key),
        r.description.clone(),
        r.site_name.clone(),
        text(&r.image_url),
        text(&r.icon_url),
        text(&r.site_color),
        r.title_edited.to_string(),
        r.created_at.to_string(),
        text(&r.deleted_at),
    ];
    texts.extend(b.tags.iter().cloned());
    texts
}

fn folder_texts(f: &FolderRow) -> Vec<String> {
    vec![f.name.clone(), text(&f.parent_id), f.color_index.to_string(), f.position.to_string(), text(&f.deleted_at)]
}

fn text(value: &Option<impl ToString>) -> String {
    value.as_ref().map(ToString::to_string).unwrap_or_default()
}

/// 前から順に比べ、先に尽きたほうを小さいとみなす。文字の順は、KotlinやJavaScriptと同じUTF-16
fn compare_texts(a: &[String], b: &[String]) -> Ordering {
    a.iter()
        .zip(b)
        .map(|(a, b)| a.encode_utf16().cmp(b.encode_utf16()))
        .find(|order| order.is_ne())
        .unwrap_or_else(|| a.len().cmp(&b.len()))
}
