//! スクリプトで中身を組み立てるページを、画面に出さないWebViewで組み立てる。
//!
//! 開くのはよそのページなので、アプリの機能を呼ぶ権限（`capabilities`）は、この窓には与えない。
//! Cookieなども残さず、ほかのページの記録とも混ぜない。

use crate::MAIN;
use crate::sync::lock;
use reqwest::Url;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::mpsc;
use std::thread;
use std::time::{Duration, Instant};
use tauri::webview::{NewWindowResponse, PageLoadEvent, WebviewWindowBuilder};
use tauri::{AppHandle, Manager, WebviewUrl, WebviewWindow};

const LOAD: Duration = Duration::from_secs(20);
const SETTLE: Duration = Duration::from_millis(700);
const MAX_CHECKS: u32 = 10;
const ANSWER: Duration = Duration::from_secs(8);

/// 見えないところで音が鳴ったり、確認の窓が出て止まったりしないようにする
const QUIET: &str = "
    HTMLMediaElement.prototype.play = () => Promise.reject(new DOMException('', 'NotAllowedError'));
    window.alert = window.print = () => {};
    window.confirm = () => false;
    window.prompt = () => null;
";

/// WebViewは重いので、1枚ずつ使う
#[derive(Default)]
pub struct Renderer {
    turn: Mutex<()>,
    count: AtomicU64,
}

/// 使い終わったら必ず閉じる
struct Closing(WebviewWindow);

impl Drop for Closing {
    fn drop(&mut self) {
        let _ = self.0.destroy();
    }
}

impl Renderer {
    /// 組み立て終わったページのHTML。イベントを処理するスレッドから呼ぶと止まる
    pub fn render(&self, app: &AppHandle, url: &str) -> Option<String> {
        let url = Url::parse(url).ok().filter(is_web)?;
        let _turn = lock(&self.turn);
        // アプリの窓を閉じたあとに作ると、アプリが終わらなくなる
        app.get_webview_window(MAIN)?;
        let (loaded, wait) = mpsc::channel();
        let label = format!("page-{}", self.count.fetch_add(1, Ordering::Relaxed));
        let window = WebviewWindowBuilder::new(app, label, WebviewUrl::External(url))
            .visible(false)
            .focused(false)
            .skip_taskbar(true)
            // 画面の大きさがないと、見えるところだけを組み立てるページが空のままになる
            .inner_size(1200.0, 4000.0)
            .incognito(true)
            .initialization_script_for_all_frames(QUIET)
            .on_navigation(is_web)
            .on_new_window(|_, _| NewWindowResponse::Deny)
            .on_download(|_, _| false)
            .on_page_load(move |_, payload| {
                if payload.event() == PageLoadEvent::Finished {
                    let _ = loaded.send(());
                }
            })
            .build();
        let window = Closing(window.inspect_err(|e| eprintln!("ページの組み立て: {e}")).ok()?);
        // 読み込みが終わらないページでも、そこまでに出た内容を使う
        let _ = wait.recv_timeout(LOAD);
        wait_until_settled(&window.0);
        evaluate(&window.0, "document.documentElement.outerHTML")
    }
}

fn is_web(url: &Url) -> bool {
    matches!(url.scheme(), "http" | "https") || url.as_str() == "about:blank"
}

/// 読み込みが終わってからも中身が増えることがあるので、文章の量が変わらなくなるまで待つ
fn wait_until_settled(window: &WebviewWindow) {
    let mut before = 0;
    let deadline = Instant::now() + LOAD;
    for _ in 0..MAX_CHECKS {
        thread::sleep(SETTLE);
        let length: usize = evaluate(window, "document.body ? document.body.innerText.length : 0").unwrap_or(0);
        if (length > 0 && length == before) || Instant::now() > deadline {
            return;
        }
        before = length;
    }
}

fn evaluate<T: serde::de::DeserializeOwned>(window: &WebviewWindow, script: &str) -> Option<T> {
    let (answer, wait) = mpsc::channel();
    window.eval_with_callback(script, move |json| drop(answer.send(json))).ok()?;
    serde_json::from_str(&wait.recv_timeout(ANSWER).ok()?).ok()
}
