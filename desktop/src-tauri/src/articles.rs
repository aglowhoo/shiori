//! 保存した本文の画像と、同期で送る `article-` ファイル（`sync-spec` の7）。本文のHTMLはデータベースに入れる。

use crate::picture;
use crate::web::Web;
use sha2::{Digest, Sha256};
use std::collections::HashSet;
use std::fs::{self, File};
use std::io::{self, Cursor, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::mpsc;
use std::thread;
use zip::write::SimpleFileOptions;
use zip::{ZipArchive, ZipWriter};

const HTML: &str = "article.html";
const MAX_DOWNLOAD: u64 = 30 * 1024 * 1024;
const MAX_PICTURES: usize = 100;
/// これより重い画像は、画面で見るのに足りる大きさに縮める
const HEAVY: usize = 600 * 1024;
const PICTURE_WIDTH: u32 = 1600;
/// 縮められない重い画像（動くGIFなど）は残さない。画面では元のURLから読む
const MAX_KEPT: usize = 8 * 1024 * 1024;
/// 同時に読む画像の数
const DOWNLOADS: usize = 4;

/// ブックマークごとにフォルダを分けて、画像を置く
#[derive(Clone)]
pub struct Pictures {
    root: PathBuf,
    /// 読んでいる途中の画像。全部そろってから、本文と一緒に `root` へ移す
    arriving: PathBuf,
}

impl Pictures {
    /// @param folder アプリのデータを置く場所
    pub fn new(folder: &Path) -> Self {
        Self { root: folder.join("articles"), arriving: folder.join("arriving") }
    }

    /// 前に閉じたとき、途中だったものを片付ける
    pub fn clean(&self) -> io::Result<()> {
        remove_folder(&self.arriving)
    }

    /// 本文の画像を読んでおく。読めたものの大きさを、`urls` と同じ順に返す
    pub fn download(&self, web: &Web, id: &str, urls: &[String], referer: &str) -> io::Result<Vec<Option<(u32, u32)>>> {
        check_id(id)?;
        let folder = self.arriving.join(id);
        remove_folder(&folder)?;
        fs::create_dir_all(&folder)?;
        let mut sizes = vec![None; urls.len()];
        let next = AtomicUsize::new(0);
        let (done, results) = mpsc::channel();
        thread::scope(|scope| {
            for _ in 0..DOWNLOADS {
                let (done, next, folder) = (done.clone(), &next, &folder);
                scope.spawn(move || {
                    loop {
                        let i = next.fetch_add(1, Ordering::Relaxed);
                        let Some(url) = urls.get(i).filter(|_| i < MAX_PICTURES) else { return };
                        let _ = done.send((i, download(web, url, referer, &folder.join(picture_name(url)))));
                    }
                });
            }
        });
        drop(done);
        results.into_iter().for_each(|(i, size)| sizes[i] = size);
        Ok(sizes)
    }

    /// 読んでおいた画像を、前のものと入れ替える
    pub fn accept(&self, id: &str) -> io::Result<()> {
        check_id(id)?;
        let folder = self.root.join(id);
        remove_folder(&folder)?;
        fs::create_dir_all(&self.root)?;
        fs::rename(self.arriving.join(id), folder)
    }

    /// 本文を入れないことになったとき
    pub fn discard(&self, id: &str) -> io::Result<()> {
        check_id(id)?;
        remove_folder(&self.arriving.join(id))
    }

    /// 保存した画像の中身
    pub fn read(&self, id: &str, url: &str) -> io::Result<Vec<u8>> {
        check_id(id)?;
        fs::read(self.root.join(id).join(picture_name(url)))
    }

    /// 本文と画像を1つにまとめる
    pub fn pack(&self, id: &str, html: &str) -> io::Result<Vec<u8>> {
        let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
        zip.start_file(HTML, SimpleFileOptions::default())?;
        zip.write_all(html.as_bytes())?;
        if is_plain_name(id) && self.root.join(id).is_dir() {
            for entry in fs::read_dir(self.root.join(id))? {
                let entry = entry?;
                let name = entry.file_name().to_string_lossy().into_owned();
                if is_picture_name(&name) {
                    zip.start_file(name, SimpleFileOptions::default())?;
                    io::copy(&mut File::open(entry.path())?, &mut zip)?;
                }
            }
        }
        Ok(zip.finish()?.into_inner())
    }

    /// 届いた画像を置いて、本文を返す。全部書き終えてから入れ替え、途中で止まっても前の画像が残るようにする
    pub fn unpack(&self, id: &str, data: &[u8]) -> io::Result<String> {
        check_id(id)?;
        let mut zip = ZipArchive::new(Cursor::new(data))?;
        let mut html = String::new();
        zip.by_name(HTML)?.read_to_string(&mut html)?;

        let part = self.root.join(format!("{id}.part"));
        remove_folder(&part)?;
        fs::create_dir_all(&part)?;
        for i in 0..zip.len() {
            let mut entry = zip.by_index(i)?;
            // 名前で場所を変えられないよう、決まった形の名前だけを受け取る
            let name = entry.name()?.into_owned();
            if is_picture_name(&name) {
                io::copy(&mut entry, &mut File::create(part.join(name))?)?;
            }
        }
        let folder = self.root.join(id);
        remove_folder(&folder)?;
        fs::rename(part, folder)?;
        Ok(html)
    }

    /// 本文のなくなったブックマークの画像を消す
    pub fn keep_only(&self, ids: &HashSet<String>) -> io::Result<()> {
        if !self.root.is_dir() {
            return Ok(());
        }
        for entry in fs::read_dir(&self.root)? {
            let entry = entry?;
            if !ids.contains(entry.file_name().to_string_lossy().as_ref()) {
                remove_folder(&entry.path())?;
            }
        }
        Ok(())
    }
}

fn remove_folder(path: &PathBuf) -> io::Result<()> {
    match fs::remove_dir_all(path) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
        _ => Ok(()),
    }
}

/// フォルダの名前に使うIDは届いたものなので、ほかの場所を指せない形だけを使う
fn is_plain_name(id: &str) -> bool {
    !id.is_empty() && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-')
}

fn check_id(id: &str) -> io::Result<()> {
    if is_plain_name(id) { Ok(()) } else { Err(io::Error::other("ブックマークのIDが正しくありません")) }
}

/// 取れない画像があっても、本文の保存は続ける
fn download(web: &Web, url: &str, referer: &str, to: &Path) -> Option<(u32, u32)> {
    let (mut bytes, kind) = web.download(url, Some(referer), MAX_DOWNLOAD + 1)?;
    let mut size = picture::size(&bytes);
    if bytes.len() as u64 > MAX_DOWNLOAD || (size.is_none() && !kind.starts_with("image/")) {
        return None;
    }
    if bytes.len() > HEAVY
        && let Some(small) = picture::shrink(&bytes, PICTURE_WIDTH).filter(|small| small.len() < bytes.len())
    {
        bytes = small;
        size = picture::size(&bytes);
    }
    if bytes.len() > MAX_KEPT {
        return None;
    }
    fs::write(to, bytes).ok()?;
    size
}

/// 画像のファイル名。スマホ版と同じ決め方
fn picture_name(url: &str) -> String {
    Sha256::digest(url).iter().take(16).map(|b| format!("{b:02x}")).collect()
}

/// URLから作った、32桁の16進数の名前
fn is_picture_name(name: &str) -> bool {
    name.len() == 32 && name.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'))
}

#[cfg(test)]
mod tests {
    use super::*;

    const PICTURE: &str = "0123456789abcdef0123456789abcdef";

    fn temporary() -> (Pictures, PathBuf) {
        let folder = std::env::temp_dir().join(format!("shiori-test-{}", uuid::Uuid::new_v4()));
        (Pictures::new(&folder), folder.join("articles"))
    }

    #[test]
    fn article_travels_with_its_pictures() {
        let (from, a) = temporary();
        let (to, b) = temporary();
        fs::create_dir_all(a.join("x")).unwrap();
        fs::write(a.join("x").join(PICTURE), b"picture").unwrap();
        fs::write(a.join("x").join("note.txt"), b"other").unwrap();
        // 前に届いた、もう本文にない画像は残さない
        fs::create_dir_all(b.join("x")).unwrap();
        fs::write(b.join("x").join(PICTURE.replace('0', "1")), b"old").unwrap();

        let data = from.pack("x", "<p>本文</p>").unwrap();
        assert_eq!(to.unpack("x", &data).unwrap(), "<p>本文</p>");
        let names: Vec<_> = fs::read_dir(b.join("x")).unwrap().map(|e| e.unwrap().file_name()).collect();
        assert_eq!(names, [PICTURE]);
        assert_eq!(fs::read(b.join("x").join(PICTURE)).unwrap(), b"picture");

        to.keep_only(&HashSet::new()).unwrap();
        assert!(!b.join("x").exists());
        fs::remove_dir_all(a.parent().unwrap()).unwrap();
        fs::remove_dir_all(b.parent().unwrap()).unwrap();
    }

    #[test]
    fn other_places_cannot_be_written() {
        let (pictures, root) = temporary();
        let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
        for name in [HTML, "../evil", "C:evil", "0123456789ABCDEF0123456789ABCDEF"] {
            zip.start_file(name, SimpleFileOptions::default()).unwrap();
            zip.write_all(b"x").unwrap();
        }
        let data = zip.finish().unwrap().into_inner();
        pictures.unpack("x", &data).unwrap();
        assert_eq!(fs::read_dir(&root).unwrap().count(), 1);
        assert_eq!(fs::read_dir(root.join("x")).unwrap().count(), 0);
        assert!(pictures.unpack("../x", &data).is_err());
        assert!(pictures.unpack("", &data).is_err());
        fs::remove_dir_all(root.parent().unwrap()).unwrap();
    }

    #[test]
    fn names_match_the_phone() {
        // Kotlinの ArticleStore.nameOf と同じ値
        assert_eq!(picture_name("https://example.com/a.png"), "494a30704d4f32ac0b81739d18a66d36");
        assert!(is_picture_name(&picture_name("")));
    }

    #[test]
    fn new_pictures_replace_the_old_ones_at_once() {
        let (pictures, root) = temporary();
        let url = "https://example.com/a.png";
        fs::create_dir_all(root.join("x")).unwrap();
        fs::write(root.join("x").join("old"), b"old").unwrap();
        fs::create_dir_all(pictures.arriving.join("x")).unwrap();
        fs::write(pictures.arriving.join("x").join(picture_name(url)), b"new").unwrap();
        pictures.accept("x").unwrap();
        assert_eq!(pictures.read("x", url).unwrap(), b"new");
        assert!(!root.join("x").join("old").exists());
        assert!(!pictures.arriving.join("x").exists());
        assert!(pictures.read("..", url).is_err());
        assert!(pictures.accept("../x").is_err());
        fs::remove_dir_all(root.parent().unwrap()).unwrap();
    }
}
