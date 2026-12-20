mod articles;
mod fetcher;
mod google;
mod meta;
mod picture;
mod posts;
mod render;
mod rows;
mod rules;
mod service;
mod store;
mod sync;
mod web;

use articles::Pictures;
use fetcher::Fetcher;
use render::Renderer;
use serde::Serialize;
use service::{Service, SyncState};
use std::path::PathBuf;
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};
use store::{Added, Library, Placement, Reading, Store};
use sync::lock;
use tauri::webview::{PageLoadEvent, WebviewWindowBuilder};
use tauri::{App, AppHandle, Manager, RunEvent, State, UriSchemeContext, WindowEvent, Wry, http};
use tauri_plugin_window_state::StateFlags;
use web::{Page, Web};

/// アプリの窓。ほかに、よそのページを組み立てる窓（`render`）ができることがある
const MAIN: &str = "main";

const MAX_ARTICLE_BYTES: u64 = 8 * 1024 * 1024;

type Answer<T> = Result<T, String>;

fn now() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as i64)
}

/// 手元の内容を変えて、少したったら同期する。失敗は画面に出せる文にする
fn change<T>(app: &AppHandle, work: impl FnOnce(&mut Store) -> rusqlite::Result<T>) -> Answer<T> {
    let result = work(&mut lock(&app.state::<Mutex<Store>>())).map_err(|e| e.to_string())?;
    app.state::<Service>().changed();
    Ok(result)
}

#[tauri::command(async)]
fn library(db: State<Mutex<Store>>) -> Answer<Library> {
    lock(&db).library().map_err(|e| e.to_string())
}

/// URLとして読み取れなければ null を返す
#[tauri::command(async)]
fn add(app: AppHandle, text: &str, folder_id: Option<&str>) -> Answer<Option<Added>> {
    let Some(url) = rules::parse_typed_url(text) else { return Ok(None) };
    let added = change(&app, |s| s.add(&url, folder_id, now()))?;
    let fetcher = app.state::<Fetcher>();
    if !added.already_saved {
        fetcher.fetch(added.id.clone());
    } else if rules::tweet_id(&url).is_some() {
        fetcher.offer(added.id.clone(), url);
    }
    Ok(Some(added))
}

/// ポストの中の、別のURLも追加する
#[tauri::command(async)]
fn add_link(app: AppHandle, post_url: &str, url: &str, note: &str, folder_id: Option<&str>) -> Answer<Added> {
    let added = change(&app, |s| s.add_link(post_url, url, note, folder_id, now()))?;
    if !added.already_saved {
        app.state::<Fetcher>().fetch(added.id.clone());
    }
    Ok(added)
}

/// ページの情報を取り直す
#[tauri::command(async)]
fn refresh_meta(app: AppHandle, id: String) -> Answer<()> {
    lock(&app.state::<Mutex<Store>>()).set_meta_pending(&id, true).map_err(|e| e.to_string())?;
    app.state::<Fetcher>().fetch(id);
    Ok(())
}

#[derive(Serialize)]
#[serde(tag = "status", rename_all = "camelCase")]
enum ArticlePage {
    Found { html: String, url: String },
    Unreadable,
    Offline,
}

/// 通信などで待つ仕事を、ほかの命令を止めないところで進める
async fn wait<T: Send + 'static>(work: impl FnOnce() -> T + Send + 'static) -> Answer<T> {
    tauri::async_runtime::spawn_blocking(work).await.map_err(|e| e.to_string())
}

/// 本文を取り出すために、ページを読み込む
#[tauri::command]
async fn load_page(web: State<'_, Web>, url: String) -> Answer<ArticlePage> {
    let web = web.inner().clone();
    wait(move || match web.page(&url, MAX_ARTICLE_BYTES) {
        Page::Html { html, url } => ArticlePage::Found { html, url: url.into() },
        Page::Image(_) | Page::Missing => ArticlePage::Unreadable,
        Page::Offline => ArticlePage::Offline,
    })
    .await
}

/// スクリプトで中身を組み立てるページを、組み立て終わったHTMLにする
#[tauri::command]
async fn render_page(app: AppHandle, url: String) -> Answer<Option<String>> {
    wait(move || app.state::<Renderer>().render(&app, &url)).await
}

/// 本文の画像を読んでおく。読めたものの大きさを返す
#[tauri::command]
async fn load_pictures(
    web: State<'_, Web>,
    pictures: State<'_, Pictures>,
    id: String,
    urls: Vec<String>,
    referer: String,
) -> Answer<Vec<Option<(u32, u32)>>> {
    let (web, pictures) = (web.inner().clone(), pictures.inner().clone());
    wait(move || pictures.download(&web, &id, &urls, &referer)).await?.map_err(|e| e.to_string())
}

/// 読んでおいた画像と一緒に、本文を入れる。待っている間に消したり、別のページに変わったりしていたら入れない
#[tauri::command(async)]
fn save_article(app: AppHandle, pictures: State<Pictures>, id: &str, url: &str, html: &str) -> Answer<bool> {
    let db = app.state::<Mutex<Store>>();
    let saved = {
        let store = lock(&db);
        let same = store.page(id).map_err(|e| e.to_string())?.is_some_and(|page| page.url == url);
        if same {
            pictures.accept(id).map_err(|e| e.to_string())?;
            store.save_article(id, html, now()).map_err(|e| e.to_string())?;
        }
        same
    };
    if saved {
        app.state::<Service>().changed();
    } else {
        pictures.discard(id).map_err(|e| e.to_string())?;
    }
    Ok(saved)
}

#[tauri::command(async)]
fn article(db: State<Mutex<Store>>, id: &str) -> Answer<Option<Reading>> {
    lock(&db).reading(id).map_err(|e| e.to_string())
}

#[tauri::command(async)]
fn set_image_ratio(db: State<Mutex<Store>>, id: &str, image_url: &str, ratio: f64) -> Answer<()> {
    lock(&db).set_image_ratio(id, image_url, ratio).map_err(|e| e.to_string())
}

#[tauri::command(async)]
fn set_position(db: State<Mutex<Store>>, id: &str, position: i64, offset: i64) -> Answer<()> {
    lock(&db).set_position(id, position, offset).map_err(|e| e.to_string())
}

#[tauri::command(async)]
fn delete_article(app: AppHandle, pictures: State<Pictures>, id: &str) -> Answer<()> {
    change(&app, |s| s.drop_article(id, now()))?;
    let db = app.state::<Mutex<Store>>();
    let store = lock(&db);
    pictures.keep_only(&store.article_ids().map_err(|e| e.to_string())?).map_err(|e| e.to_string())
}

#[tauri::command(async)]
fn set_title(app: AppHandle, id: &str, title: &str) -> Answer<()> {
    change(&app, |s| s.set_title(id, title, now()))
}

#[tauri::command(async)]
fn edit_memo(app: AppHandle, id: &str, before: &str, after: &str) -> Answer<()> {
    change(&app, |s| s.edit_memo(id, before, after, now()))
}

#[tauri::command(async)]
fn add_tag(app: AppHandle, id: &str, tag: &str) -> Answer<()> {
    change(&app, |s| s.add_tag(id, tag, now()))
}

#[tauri::command(async)]
fn remove_tag(app: AppHandle, id: &str, tag: &str) -> Answer<()> {
    change(&app, |s| s.remove_tag(id, tag, now()))
}

#[tauri::command(async)]
fn place(app: AppHandle, placements: Vec<Placement>) -> Answer<()> {
    change(&app, |s| s.place(&placements, now()))
}

#[tauri::command(async)]
fn set_deleted(app: AppHandle, ids: Vec<String>, deleted: bool) -> Answer<()> {
    change(&app, |s| s.set_deleted(&ids, deleted, now()))
}

#[tauri::command(async)]
fn create_folder(app: AppHandle, name: &str, color_index: i64, parent_id: Option<&str>) -> Answer<String> {
    change(&app, |s| s.create_folder(name, color_index, parent_id, now()))
}

#[tauri::command(async)]
fn update_folder(app: AppHandle, id: &str, name: &str, color_index: i64, parent_id: Option<&str>) -> Answer<()> {
    change(&app, |s| s.update_folder(id, name, color_index, parent_id, now()))
}

#[tauri::command(async)]
fn delete_folder(app: AppHandle, id: &str) -> Answer<()> {
    change(&app, |s| s.delete_folder(id, now()))
}

#[tauri::command(async)]
fn sync_state(service: State<Service>) -> SyncState {
    service.state()
}

#[tauri::command(async)]
fn sync_now(service: State<Service>) {
    service.request();
}

#[tauri::command(async)]
fn sign_in(service: State<Service>) {
    service.sign_in();
}

#[tauri::command(async)]
fn cancel_sign_in(service: State<Service>) {
    service.cancel_sign_in();
}

#[tauri::command(async)]
fn sign_out(service: State<Service>) -> Answer<()> {
    service.sign_out().map_err(|e| e.detail)
}

/// 開発中は、普段のデータを触らないよう `desktop/dev-data`（か SHIORI_DATA の場所）を使う
fn data_folder(app: &App) -> tauri::Result<PathBuf> {
    if cfg!(debug_assertions) {
        let place = std::env::var_os("SHIORI_DATA").map(PathBuf::from);
        Ok(place.unwrap_or_else(|| PathBuf::from(concat!(env!("CARGO_MANIFEST_DIR"), "/../dev-data"))))
    } else {
        Ok(app.path().data_dir()?.join("Shiori"))
    }
}

/// 本文と一緒に保存した画像を、アプリの窓にだけ渡す。`http://picture.localhost/<ブックマークのID>?<画像のURL>`
fn serve_picture(context: UriSchemeContext<Wry>, request: http::Request<Vec<u8>>) -> http::Response<Vec<u8>> {
    let id = request.uri().path().trim_start_matches('/');
    let url = reqwest::Url::parse(&request.uri().to_string())
        .ok()
        .and_then(|uri| uri.query_pairs().find(|(name, _)| name == "url").map(|(_, url)| url.into_owned()));
    let found = url
        .filter(|_| context.webview_label() == MAIN)
        .and_then(|url| context.app_handle().state::<Pictures>().read(id, &url).ok());
    let status = if found.is_some() { http::StatusCode::OK } else { http::StatusCode::NOT_FOUND };
    let mut response = http::Response::new(found.unwrap_or_default());
    *response.status_mut() = status;
    // 取り直すと、同じURLの画像が変わることがある
    response.headers_mut().insert(http::header::CACHE_CONTROL, http::HeaderValue::from_static("no-cache"));
    response
}

fn bring_to_front(app: &AppHandle) {
    if let Some(window) = app.get_webview_window(MAIN) {
        let _ = window.unminimize();
        let _ = window.set_focus();
        return;
    }
    // 閉じたあと、残りを送っている間にもう一度開かれた
    let app = app.clone();
    std::thread::spawn(move || {
        if let Some(config) = app.config().app.windows.first() {
            let _ = WebviewWindowBuilder::from_config(&app, config).and_then(|window| window.build());
        }
    });
}

/// まだ送っていない変更があれば、ウィンドウを閉じたあとで送ってから終わる
fn on_event(app: &AppHandle, event: RunEvent) {
    match event {
        RunEvent::WindowEvent { label, event: WindowEvent::Focused(true), .. } if label == MAIN => {
            app.state::<Service>().on_focus();
            app.state::<Fetcher>().resume(app);
        }
        // 見えない窓が残っていると、アプリが終わらない
        RunEvent::WindowEvent { label, event: WindowEvent::Destroyed, .. } if label == MAIN => {
            for window in app.webview_windows().into_values().filter(|w| w.label() != MAIN) {
                let _ = window.destroy();
            }
        }
        RunEvent::ExitRequested { code: None, api, .. } if app.state::<Service>().has_unsent() => {
            api.prevent_exit();
            let app = app.clone();
            std::thread::spawn(move || {
                app.state::<Service>().finish();
                if app.webview_windows().is_empty() {
                    app.exit(0);
                }
            });
        }
        _ => {}
    }
}

pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _, _| bring_to_front(app)))
        .plugin(
            tauri_plugin_window_state::Builder::new()
                .with_state_flags(StateFlags::all() - StateFlags::VISIBLE)
                .with_filter(|label| label == MAIN)
                .build(),
        )
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_clipboard_manager::init())
        .register_uri_scheme_protocol("picture", serve_picture)
        .setup(|app| {
            let folder = data_folder(app)?;
            std::fs::create_dir_all(&folder)?;
            let mut store = Store::open(&folder.join("shiori.db"))?;
            store.delete_articles_of_deleted()?;
            store.purge_deleted(now())?;
            let pictures = Pictures::new(&folder);
            pictures.clean()?;
            pictures.keep_only(&store.article_ids()?)?;
            let web = Web::new()?;
            app.manage(Mutex::new(store));
            app.manage(pictures.clone());
            app.manage(Renderer::default());
            fetcher::start(app.handle(), &web);
            app.manage(web);
            service::start(app.handle(), pictures).map_err(|e| e.detail)?;
            app.state::<Fetcher>().resume(app.handle());
            Ok(())
        })
        // 画面ができるまで、白い窓を見せない
        .on_page_load(|webview, payload| {
            if payload.event() == PageLoadEvent::Finished && webview.label() == MAIN {
                let _ = webview.window().show();
            }
        })
        .invoke_handler(tauri::generate_handler![
            library,
            add,
            add_link,
            refresh_meta,
            load_page,
            render_page,
            load_pictures,
            save_article,
            article,
            set_image_ratio,
            set_position,
            delete_article,
            set_title,
            edit_memo,
            add_tag,
            remove_tag,
            place,
            set_deleted,
            create_folder,
            update_folder,
            delete_folder,
            sync_state,
            sync_now,
            sign_in,
            cancel_sign_in,
            sign_out
        ])
        .build(tauri::generate_context!())
        .expect("Shioriを起動できませんでした")
        .run(on_event);
}

/// スマホ版と共通の例を読む
#[cfg(test)]
fn spec(name: &str) -> serde_json::Value {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../sync-spec").join(name);
    serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap()
}
