//! 置き場所にある各端末の内容と、この端末の内容を合わせる。決まりは `sync-spec` の説明書にある。
//!
//! 端末は自分のファイルだけを書き、ほかの端末のファイルは読むだけにする。こうすると、同時に同期しても
//! 書き込みがぶつからない。

use crate::articles::Pictures;
use crate::rows::{ArticleTime, FolderRow, SyncedBookmark, article_order, bookmark_order, folder_order};
use crate::store::Store;
use serde::{Deserialize, Serialize};
use std::cmp::Ordering;
use std::collections::{BTreeMap, HashMap};
use std::sync::{Mutex, MutexGuard, PoisonError};

const FORMAT: i64 = 1;
const DEVICE: &str = "device-";
const ARTICLE: &str = "article-";

/// 同期の置き場所にあるファイル。`version` は中身が変わるたびに変わる
#[derive(Clone, Debug)]
pub struct RemoteFile {
    pub id: String,
    pub name: String,
    pub version: String,
    /// `article-` ファイルの、本文を保存した時刻
    pub saved_at: Option<i64>,
}

/// 同期の置き場所。今はGoogleドライブの、Shioriだけが使う場所
pub trait Remote {
    fn list(&self) -> Answer<Vec<RemoteFile>>;
    fn read(&self, id: &str) -> Answer<Vec<u8>>;
    fn create(&self, name: &str, data: Vec<u8>, saved_at: Option<i64>) -> Answer<RemoteFile>;
    fn update(&self, id: &str, data: Vec<u8>, saved_at: Option<i64>) -> Answer<RemoteFile>;
    fn delete(&self, id: &str) -> Answer<()>;
}

#[derive(Clone, Copy, Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Problem {
    /// つながっていない。つながれば直る
    Offline,
    /// ログインし直してもらう必要がある
    SignInExpired,
    /// 新しい版のShioriで保存されたデータがある
    NewerApp,
    Other,
}

#[derive(Debug)]
pub struct Failure {
    pub problem: Problem,
    /// 原因を調べるための文
    pub detail: String,
}

pub type Answer<T> = Result<T, Failure>;

impl Failure {
    pub fn new(problem: Problem, detail: impl ToString) -> Self {
        Self { problem, detail: detail.to_string() }
    }

    pub fn other(detail: impl ToString) -> Self {
        Self::new(Problem::Other, detail)
    }
}

impl From<rusqlite::Error> for Failure {
    fn from(e: rusqlite::Error) -> Self {
        Self::other(e)
    }
}

impl From<std::io::Error> for Failure {
    fn from(e: std::io::Error) -> Self {
        Self::other(e)
    }
}

impl From<serde_json::Error> for Failure {
    fn from(e: serde_json::Error) -> Self {
        Self::other(e)
    }
}

/// その端末が知っているすべて
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Snapshot {
    format: i64,
    device: String,
    #[serde(default)]
    bookmarks: Vec<SyncedBookmark>,
    #[serde(default)]
    folders: Vec<FolderRow>,
    #[serde(default)]
    articles: Vec<ArticleTime>,
}

#[derive(Deserialize)]
struct Head {
    format: i64,
}

/// 新しい形式では項目の形も違うかもしれないので、先に `format` だけを見る
fn decode(data: &[u8]) -> Answer<Snapshot> {
    let head: Head = serde_json::from_slice(data)?;
    if head.format > FORMAT {
        return Err(Failure::new(Problem::NewerApp, format!("format {}", head.format)));
    }
    Ok(serde_json::from_slice(data)?)
}

/// 前の人が途中で止まっていても、データベースは取引ごとに元へ戻っているので使ってよい
pub fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

/// idごとに、いちばん強いものを選ぶ
fn strongest<'a, T>(
    all: impl Iterator<Item = &'a T>,
    id: impl Fn(&T) -> &str,
    order: impl Fn(&T, &T) -> Ordering,
) -> BTreeMap<String, &'a T> {
    let mut best: BTreeMap<String, &T> = BTreeMap::new();
    for item in all {
        best.entry(id(item).to_owned())
            .and_modify(|kept| {
                if order(item, kept).is_gt() {
                    *kept = item;
                }
            })
            .or_insert(item);
    }
    best
}

/// 読んだファイル。中身が変わっていなければ読み直さない
#[derive(Default)]
pub struct Engine {
    cache: HashMap<String, (String, Snapshot)>,
}

impl Engine {
    /// データベースは、通信している間は放しておく
    pub fn sync(
        &mut self,
        store: &Mutex<Store>,
        pictures: &Pictures,
        device: &str,
        remote: &dyn Remote,
        now: i64,
    ) -> Answer<()> {
        let files = remote.list()?;
        let mut snapshots = Vec::new();
        for file in files.iter().filter(|f| f.name.starts_with(DEVICE)) {
            let known = self.cache.get(&file.id).filter(|(version, _)| *version == file.version);
            snapshots.push(match known {
                Some((_, snapshot)) => snapshot.clone(),
                None => {
                    let snapshot = decode(&remote.read(&file.id)?)?;
                    self.cache.insert(file.id.clone(), (file.version.clone(), snapshot.clone()));
                    snapshot
                }
            });
        }
        merge(&mut lock(store), &snapshots, now)?;
        sync_articles(store, pictures, remote, &snapshots, &files)?;
        self.upload(store, device, remote, &files)
    }

    fn upload(&mut self, store: &Mutex<Store>, device: &str, remote: &dyn Remote, files: &[RemoteFile]) -> Answer<()> {
        let snapshot = {
            let store = lock(store);
            Snapshot {
                format: FORMAT,
                device: device.to_owned(),
                bookmarks: store.all_bookmarks()?,
                folders: store.all_folders()?,
                articles: store.article_times()?,
            }
        };
        let name = format!("{DEVICE}{device}.json");
        let mut mine = files.iter().filter(|f| f.name == name);
        let file = mine.next();
        for extra in mine {
            remote.delete(&extra.id)?;
        }
        // 前に送ったものと同じなら送らない
        if file.and_then(|f| self.cache.get(&f.id)).is_some_and(|(_, sent)| *sent == snapshot) {
            return Ok(());
        }
        let data = serde_json::to_vec(&snapshot)?;
        let sent = match file {
            Some(file) => remote.update(&file.id, data, None)?,
            None => remote.create(&name, data, None)?,
        };
        self.cache.insert(sent.id, (sent.version, snapshot));
        Ok(())
    }
}

/// ほかの端末で新しくなったものを入れ、食い違いを直す
fn merge(store: &mut Store, snapshots: &[Snapshot], now: i64) -> Answer<()> {
    let local = store.all_bookmarks()?;
    let local: HashMap<&str, &SyncedBookmark> = local.iter().map(|b| (b.row.id.as_str(), b)).collect();
    let bookmarks: Vec<&SyncedBookmark> =
        strongest(snapshots.iter().flat_map(|s| &s.bookmarks), |b| &b.row.id, bookmark_order)
            .into_values()
            .filter(|b| local.get(b.row.id.as_str()).is_none_or(|mine| bookmark_order(b, mine).is_gt()))
            .collect();

    let local = store.all_folders()?;
    let local: HashMap<&str, &FolderRow> = local.iter().map(|f| (f.id.as_str(), f)).collect();
    let folders: Vec<&FolderRow> = strongest(snapshots.iter().flat_map(|s| &s.folders), |f| &f.id, folder_order)
        .into_values()
        .filter(|f| local.get(f.id.as_str()).is_none_or(|mine| folder_order(f, mine).is_gt()))
        .collect();

    store.receive(&bookmarks, &folders, now)?;
    Ok(())
}

/// 保存した本文を送り、届いた本文を入れる。ブックマークの変更とは別に、本文ごとにいちばん新しい操作に合わせる
fn sync_articles(
    store: &Mutex<Store>,
    pictures: &Pictures,
    remote: &dyn Remote,
    snapshots: &[Snapshot],
    files: &[RemoteFile],
) -> Answer<()> {
    // 2台が同時に送ると同じ名前のファイルができるので、新しいものだけ残す
    let mut by_bookmark: BTreeMap<&str, &RemoteFile> = BTreeMap::new();
    for file in files {
        let Some(id) = file.name.strip_prefix(ARTICLE) else { continue };
        let extra = match by_bookmark.get(id) {
            Some(kept) if kept.saved_at >= file.saved_at => Some(file),
            _ => by_bookmark.insert(id, file),
        };
        if let Some(extra) = extra {
            remote.delete(&extra.id)?;
        }
    }

    let (deleted, have) = {
        let store = lock(store);
        let rows = store.all_bookmarks()?.into_iter().map(|b| (b.row.id, b.row.deleted_at.is_some()));
        (rows.collect::<HashMap<String, bool>>(), store.article_times()?)
    };
    let newest = strongest(snapshots.iter().flat_map(|s| &s.articles).chain(&have), |a| &a.bookmark_id, article_order);
    let have: HashMap<&str, &ArticleTime> = have.iter().map(|a| (a.bookmark_id.as_str(), a)).collect();

    // ブックマークを消したものは、置き場所からも消す
    for (id, file) in &by_bookmark {
        if deleted.get(*id) == Some(&true) {
            remote.delete(&file.id)?;
        }
    }
    let mut changed = false;
    for (id, want) in newest {
        if deleted.get(&id) != Some(&false) {
            continue;
        }
        let mine = have.get(id.as_str());
        let file = by_bookmark.get(id.as_str());
        if want.deleted {
            if mine.is_some_and(|m| !m.deleted) {
                lock(store).drop_article(&id, want.saved_at)?;
                changed = true;
            }
            if let Some(file) = file {
                remote.delete(&file.id)?;
            }
        } else if mine == Some(&want) {
            if file.and_then(|f| f.saved_at) != Some(want.saved_at) {
                let Some(html) = lock(store).article(&id)? else { continue };
                let data = pictures.pack(&id, &html)?;
                match file {
                    Some(file) => remote.update(&file.id, data, Some(want.saved_at))?,
                    None => remote.create(&format!("{ARTICLE}{id}"), data, Some(want.saved_at))?,
                };
            }
        } else if let Some(file) = file.filter(|f| f.saved_at == Some(want.saved_at)) {
            let html = pictures.unpack(&id, &remote.read(&file.id)?)?;
            lock(store).put_article(&id, &html, want.saved_at)?;
            changed = true;
        }
        // どれでもなければ、ほかの端末が送り終えるまで、手元のものをそのまま置いておく
    }
    if changed {
        pictures.keep_only(&lock(store).article_ids()?)?;
    }
    Ok(())
}

#[cfg(test)]
pub mod tests {
    use super::*;
    use crate::spec;
    use serde_json::{Value, json};
    use std::cell::{Cell, RefCell};

    #[derive(Deserialize, Default)]
    #[serde(default)]
    struct State {
        bookmarks: Vec<SyncedBookmark>,
        folders: Vec<FolderRow>,
        articles: Vec<ArticleTime>,
        error: Option<String>,
    }

    #[derive(Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct Case {
        name: String,
        #[serde(default = "thousand")]
        now: i64,
        devices: Vec<State>,
        #[serde(default)]
        idle: Vec<Value>,
        #[serde(default)]
        article_files: Vec<ArticleTime>,
        expect: State,
    }

    fn thousand() -> i64 {
        1000
    }

    #[derive(Default)]
    struct MemoryDrive {
        files: RefCell<Vec<(RemoteFile, Vec<u8>)>>,
        writes: Cell<usize>,
    }

    impl MemoryDrive {
        fn count(&self) -> String {
            self.writes.set(self.writes.get() + 1);
            self.writes.get().to_string()
        }
    }

    impl Remote for MemoryDrive {
        fn list(&self) -> Answer<Vec<RemoteFile>> {
            Ok(self.files.borrow().iter().map(|(f, _)| f.clone()).collect())
        }

        fn read(&self, id: &str) -> Answer<Vec<u8>> {
            Ok(self.files.borrow().iter().find(|(f, _)| f.id == id).unwrap().1.clone())
        }

        fn create(&self, name: &str, data: Vec<u8>, saved_at: Option<i64>) -> Answer<RemoteFile> {
            let n = self.count();
            let file = RemoteFile { id: format!("id{n}"), name: name.to_owned(), version: n, saved_at };
            self.files.borrow_mut().push((file.clone(), data));
            Ok(file)
        }

        fn update(&self, id: &str, data: Vec<u8>, saved_at: Option<i64>) -> Answer<RemoteFile> {
            let mut files = self.files.borrow_mut();
            let entry = files.iter_mut().find(|(f, _)| f.id == id).unwrap();
            entry.0.version = self.count();
            entry.0.saved_at = saved_at.or(entry.0.saved_at);
            entry.1 = data;
            Ok(entry.0.clone())
        }

        fn delete(&self, id: &str) -> Answer<()> {
            self.count();
            self.files.borrow_mut().retain(|(f, _)| f.id != id);
            Ok(())
        }
    }

    fn permutations(items: &[usize]) -> Vec<Vec<usize>> {
        if items.len() <= 1 {
            return vec![items.to_vec()];
        }
        let mut all = Vec::new();
        for (i, first) in items.iter().enumerate() {
            let mut rest = items.to_vec();
            rest.remove(i);
            all.extend(permutations(&rest).into_iter().map(|p| [&[*first], p.as_slice()].concat()));
        }
        all
    }

    fn fill(store: &mut Store, state: &State) {
        let bookmarks: Vec<_> = state.bookmarks.iter().collect();
        let folders: Vec<_> = state.folders.iter().collect();
        store.put_synced(&bookmarks, &folders).unwrap();
        for a in &state.articles {
            store.put_article(&a.bookmark_id, if a.deleted { "" } else { "本文" }, a.saved_at).unwrap();
        }
    }

    /// 端末ごとに違ってよいものは比べない
    fn shared(mut bookmarks: Vec<SyncedBookmark>) -> Vec<SyncedBookmark> {
        for b in &mut bookmarks {
            b.row.image_ratio = None;
            b.row.meta_pending = true;
        }
        bookmarks.sort_by(|a, b| a.row.id.cmp(&b.row.id));
        bookmarks
    }

    /// 小数が少しでも変わると、開くたびに同じ内容を送り直してしまう
    #[test]
    fn nothing_is_sent_again_after_a_restart() {
        let drive = MemoryDrive::default();
        let mut store = Store::in_memory();
        let rows: Vec<SyncedBookmark> = (1..200)
            .map(|i| {
                let row = json!({ "id": format!("{i:03}"), "url": "u", "urlKey": format!("{i}"), "createdAt": i,
                    "updatedAt": i, "siteColor": -i, "titleEdited": i % 2 == 0, "metaPending": i % 3 == 0 });
                let mut b: SyncedBookmark = serde_json::from_value(json!({ "row": row, "tags": ["b", "a"] })).unwrap();
                b.row.image_ratio = Some(f64::from(i as f32 / 97.0));
                b
            })
            .collect();
        store.put_synced(&rows.iter().collect::<Vec<_>>(), &[]).unwrap();
        let store = Mutex::new(store);
        let pictures = Pictures::new(&std::env::temp_dir().join("shiori-test-none"));
        for _ in 0..3 {
            Engine::default().sync(&store, &pictures, "a", &drive, 1000).unwrap();
        }
        assert_eq!(drive.writes.get(), 1);
    }

    /// スマホ版（Kotlin）と共通の例を試す。どの端末から同期しても、ファイルがどの順に並んでいても、同じ結果になる
    #[test]
    fn devices_agree() {
        let root = std::env::temp_dir().join(format!("shiori-test-{}", uuid::Uuid::new_v4()));
        let cases: Vec<Case> = serde_json::from_value(spec("sync.json")).unwrap();
        assert!(cases.len() >= 39);
        for case in &cases {
            let devices: Vec<usize> = (0..case.devices.len()).collect();
            for order in permutations(&devices) {
                for reversed in [false, true] {
                    run(case, &order, reversed, &root);
                }
            }
        }
        std::fs::remove_dir_all(root).unwrap();
    }

    fn run(case: &Case, order: &[usize], reversed: bool, root: &std::path::Path) {
        let label = format!("{} 順番{order:?}", case.name);
        let drive = MemoryDrive::default();
        let mut idle: Vec<&Value> = case.idle.iter().collect();
        if reversed {
            idle.reverse();
        }
        for (i, file) in idle.into_iter().enumerate() {
            let mut full = json!({ "format": 1, "device": format!("idle{i}") });
            full.as_object_mut().unwrap().extend(file.as_object().unwrap().clone());
            drive.create(&format!("device-idle{i}.json"), serde_json::to_vec(&full).unwrap(), None).unwrap();
        }
        let pictures = |i: usize| Pictures::new(&root.join(uuid::Uuid::new_v4().to_string()).join(i.to_string()));
        for file in &case.article_files {
            let data = pictures(0).pack(&file.bookmark_id, "本文").unwrap();
            drive.create(&format!("article-{}", file.bookmark_id), data, Some(file.saved_at)).unwrap();
        }

        let mut devices: Vec<(usize, Mutex<Store>, Pictures, Engine)> = order
            .iter()
            .map(|&i| {
                let mut store = Store::in_memory();
                fill(&mut store, &case.devices[i]);
                (i, Mutex::new(store), pictures(i), Engine::default())
            })
            .collect();
        std::fs::create_dir_all(root).unwrap();

        if case.expect.error.is_some() {
            let writes = drive.writes.get();
            for (i, store, pictures, engine) in &mut devices {
                let before = lock(store).all_bookmarks().unwrap();
                let failure = engine.sync(store, pictures, &i.to_string(), &drive, case.now).unwrap_err();
                assert_eq!(failure.problem, Problem::NewerApp, "{label}");
                assert_eq!(lock(store).all_bookmarks().unwrap(), before, "{label}");
            }
            assert_eq!(drive.writes.get(), writes, "{label}");
            return;
        }
        for round in 1.. {
            let before = drive.writes.get();
            for (i, store, pictures, engine) in &mut devices {
                engine.sync(store, pictures, &i.to_string(), &drive, case.now).unwrap();
            }
            if drive.writes.get() == before {
                break;
            }
            assert!(round < 8, "{label}: いつまでも送り合っている");
        }
        for (_, store, ..) in &devices {
            check(case, &lock(store), &drive, &label);
        }
    }

    fn check(case: &Case, store: &Store, drive: &MemoryDrive, label: &str) {
        let rows = store.all_bookmarks().unwrap();
        let folders = store.all_folders().unwrap();
        assert_eq!(shared(case.expect.bookmarks.clone()), shared(rows.clone()), "{label}");
        let mut expected = case.expect.folders.clone();
        expected.sort_by(|a, b| a.id.cmp(&b.id));
        assert_eq!(expected, folders, "{label}");

        let live = |id: &str| rows.iter().any(|b| b.row.id == id && b.row.deleted_at.is_none());
        let articles: Vec<_> =
            store.article_times().unwrap().into_iter().filter(|a| !a.deleted && live(&a.bookmark_id)).collect();
        assert_eq!(case.expect.articles, articles, "{label}");
        for article in &articles {
            assert_eq!(store.article(&article.bookmark_id).unwrap().as_deref(), Some("本文"), "{label}");
        }

        let files = drive.files.borrow();
        let mut kept: Vec<_> = files
            .iter()
            .filter_map(|(f, _)| f.name.strip_prefix(ARTICLE).map(|id| (id.to_owned(), f.saved_at.unwrap())))
            .collect();
        kept.sort();
        let wanted: Vec<_> = case.expect.articles.iter().map(|a| (a.bookmark_id.clone(), a.saved_at)).collect();
        assert_eq!(wanted, kept, "{label}");

        // 置き場所に手元より強い行が残っていると、同期のたびに書き換えが起きて止まらない
        for (_, data) in files.iter().filter(|(f, _)| f.name.starts_with(DEVICE)) {
            let snapshot = decode(data).unwrap();
            for theirs in &snapshot.bookmarks {
                let mine = rows.iter().find(|b| b.row.id == theirs.row.id).unwrap();
                assert!(bookmark_order(theirs, mine).is_le(), "{label}: {}", theirs.row.id);
            }
            for theirs in &snapshot.folders {
                let mine = folders.iter().find(|f| f.id == theirs.id).unwrap();
                assert!(folder_order(theirs, mine).is_le(), "{label}: {}", theirs.id);
            }
        }
    }
}
