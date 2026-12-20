//! 追加したブックマークの、ページの情報を裏で取る。ポストなら、中のURLのブックマークに変える。

use crate::meta::{self, Fetched, Meta};
use crate::posts::{self, Post, PostLink};
use crate::service::Service;
use crate::store::Store;
use crate::sync::lock;
use crate::web::Web;
use crate::{now, rules};
use serde::Serialize;
use std::collections::HashSet;
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::{Arc, Mutex};
use std::thread;
use tauri::{AppHandle, Emitter, Manager};

const WORKERS: usize = 4;

enum Job {
    Fetch(String),
    /// 保存済みのポストをもう一度追加したとき。前に選ばなかったURLを選び直せるようにする
    Offer {
        id: String,
        url: String,
    },
}

/// ポストにURLが複数あり、ほかのものもブックマークできる
#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct Choice<'a> {
    id: &'a str,
    post_url: &'a str,
    links: &'a [PostLink],
}

/// ポストの中のURLがすでに保存済みで、そちらにまとめた
#[derive(Clone, Serialize)]
struct Merged<'a> {
    from: &'a str,
    to: &'a str,
}

pub struct Fetcher {
    jobs: Sender<Job>,
    /// 頼まれて、まだ終わっていないもの
    active: Mutex<HashSet<String>>,
}

pub fn start(app: &AppHandle, web: &Web) {
    let (jobs, receiver) = mpsc::channel();
    app.manage(Fetcher { jobs, active: Mutex::default() });
    let receiver = Arc::new(Mutex::new(receiver));
    for _ in 0..WORKERS {
        let (app, web, receiver) = (app.clone(), web.clone(), receiver.clone());
        thread::spawn(move || work(&app, &web, &receiver));
    }
}

impl Fetcher {
    pub fn fetch(&self, id: String) {
        if lock(&self.active).insert(id.clone()) {
            let _ = self.jobs.send(Job::Fetch(id));
        }
    }

    pub fn offer(&self, id: String, url: String) {
        let _ = self.jobs.send(Job::Offer { id, url });
    }

    /// つながらなくて取れなかったものと、ほかの端末から情報のないまま届いたものを取る
    pub fn resume(&self, app: &AppHandle) {
        let pending = lock(&app.state::<Mutex<Store>>()).pending_ids();
        pending.unwrap_or_default().into_iter().for_each(|id| self.fetch(id));
    }
}

fn work(app: &AppHandle, web: &Web, jobs: &Mutex<Receiver<Job>>) {
    loop {
        let job = lock(jobs).recv();
        match job {
            Ok(Job::Fetch(id)) => {
                match fetch(app, web, &id) {
                    Ok(true) => {
                        let _ = app.emit("library", ());
                        app.state::<Service>().changed();
                    }
                    Ok(false) => {}
                    Err(e) => eprintln!("ページの情報: {e}"),
                }
                lock(&app.state::<Fetcher>().active).remove(&id);
            }
            Ok(Job::Offer { id, url }) => {
                if let Some(post) = posts::read(web, &url) {
                    offer(app, &id, &url, &post);
                }
            }
            Err(_) => return,
        }
    }
}

fn offer(app: &AppHandle, id: &str, post_url: &str, post: &Post) {
    if post.links.len() > 1 {
        let _ = app.emit("choice", Choice { id, post_url, links: &post.links });
    }
}

/// @returns 何か変えたか。つながらなかっただけなら false（true だと、同期のたびに取り直し続けてしまう）。
/// データベースは、通信している間は放しておく
fn fetch(app: &AppHandle, web: &Web, id: &str) -> rusqlite::Result<bool> {
    let db = app.state::<Mutex<Store>>();
    let Some(saved) = lock(&db).page(id)?.filter(|p| p.pending) else { return Ok(false) };
    let post = posts::read(web, &saved.url);
    let mut url = saved.url.clone();
    let is_post = post.is_some();
    let mut own = None;
    if let Some(post) = post {
        if let Some(link) = post.links.first() {
            if let Some(to) = lock(&db).follow_link(id, &link.url, &link.note, now())? {
                let _ = app.emit("merged", Merged { from: id, to: &to });
                offer(app, &to, &saved.url, &post);
                return Ok(true);
            }
            url = link.url.clone();
        } else {
            lock(&db).add_note(id, &post.note, now())?;
            own = Some(Meta { title: post.title.clone(), site_name: "X".into(), ..Default::default() });
        }
        offer(app, id, &saved.url, &post);
        // 題名より先に、メモや新しいURLを見せる
        let _ = app.emit("library", ());
    }
    let fetched = complete(own, meta::fetch(web, &url), saved.image_url);
    let store = lock(&db);
    // 待っている間に、ほかの端末で別のページに変わっていたら入れない
    if store.page(id)?.is_none_or(|p| p.url != url) {
        return Ok(true);
    }
    match fetched {
        Fetched::Found(mut meta) => {
            if meta.site_name.trim().is_empty() {
                meta.site_name = rules::host_of(&url);
            }
            store.set_meta(id, &meta, now())?;
        }
        Fetched::Unavailable => store.set_meta_pending(id, false)?,
        Fetched::Offline => return Ok(is_post),
    }
    Ok(true)
}

/// ポストのページが読めなくても、中身が取れていれば保存を完成させる。`own` はポストから分かった情報
fn complete(own: Option<Meta>, fetched: Fetched, old_image: Option<String>) -> Fetched {
    let Some(own) = own else { return fetched };
    match fetched {
        // Xのページは、題名が「X」だけの空の枠を返すことがある。前に取れた画像は残す
        Fetched::Found(page) if page.title.trim().is_empty() || page.title == "X" => Fetched::Found(Meta {
            image_url: page.image_url.or(old_image),
            icon_url: page.icon_url,
            site_color: page.site_color,
            ..own
        }),
        Fetched::Found(page) => Fetched::Found(page),
        Fetched::Unavailable | Fetched::Offline => Fetched::Found(Meta { image_url: old_image, ..own }),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn empty_page_of_x_does_not_replace_the_post() {
        let own = || Some(Meta { title: "名前（@who）".into(), site_name: "X".into(), ..Default::default() });
        let page = |title: &str| Meta { title: title.into(), icon_url: Some("icon".into()), ..Default::default() };
        let done = |own, fetched| match complete(own, fetched, Some("前の画像".into())) {
            Fetched::Found(meta) => meta,
            other => panic!("{other:?}"),
        };
        let meta = done(own(), Fetched::Found(page("X")));
        assert_eq!((meta.title.as_str(), meta.site_name.as_str()), ("名前（@who）", "X"));
        assert_eq!((meta.icon_url.as_deref(), meta.image_url.as_deref()), (Some("icon"), Some("前の画像")));
        assert_eq!(done(own(), Fetched::Offline).title, "名前（@who）");
        assert_eq!(done(own(), Fetched::Found(page("ページの題名"))).title, "ページの題名");
        assert_eq!(done(None, Fetched::Found(page("X"))).title, "X");
        assert!(matches!(complete(None, Fetched::Offline, None), Fetched::Offline));
    }
}
