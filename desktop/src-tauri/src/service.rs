//! いつ同期するかを決める。アプリを開いたとき、前に出したとき、何か変えて少したったとき、
//! 「今すぐ同期」を押したとき、開いている間は数分おき。

use crate::articles::Pictures;
use crate::fetcher::Fetcher;
use crate::google::Google;
use crate::now;
use crate::store::Store;
use crate::sync::{Answer, Engine, Failure, Problem, lock};
use serde::Serialize;
use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError, Sender};
use std::thread;
use std::time::{Duration, Instant};
use tauri::{AppHandle, Emitter, Manager};
use tauri_plugin_opener::OpenerExt;

/// 続けて変えている間は待ち、手が止まってから送る
const QUIET: Duration = Duration::from_secs(4);
const INTERVAL: Duration = Duration::from_secs(5 * 60);
/// 閉じたあと、送り終えるのを待つ長さ
const LAST_CHANCE: Duration = Duration::from_secs(15);

const ACCOUNT: &str = "account";
const LAST_SYNC: &str = "lastSync";

#[derive(Clone, Copy, Debug, Default, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Status {
    #[default]
    Idle,
    Running,
    SigningIn,
    Failed,
}

#[derive(Clone, Debug, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncState {
    account: Option<String>,
    last_sync: Option<i64>,
    status: Status,
    problem: Option<Problem>,
    /// 原因を調べるための文
    detail: Option<String>,
}

impl SyncState {
    fn fail(&mut self, failure: Failure) {
        eprintln!("同期: {failure:?}");
        self.status = Status::Failed;
        self.problem = Some(failure.problem);
        self.detail = Some(failure.detail);
    }

    fn set(&mut self, status: Status) {
        self.status = status;
        self.problem = None;
        self.detail = None;
    }
}

enum Request {
    Now,
    Changed,
}

pub struct Service {
    app: AppHandle,
    google: Google,
    device: String,
    state: Mutex<SyncState>,
    requests: Sender<Request>,
    /// まだ送っていない変更がある
    unsent: AtomicBool,
    /// 終わった同期の数
    runs: AtomicU64,
    /// ログインを始めるかやめるたびに増える。ログインの途中で変わっていたら、やめたとみなす
    attempt: AtomicU64,
}

/// 使えるようにして、開いている間の同期を始める
pub fn start(app: &AppHandle, pictures: Pictures) -> Answer<()> {
    let (requests, receiver) = mpsc::channel();
    let db = app.state::<Mutex<Store>>();
    let store = lock(&db);
    let device = match store.setting("device")? {
        Some(device) => device,
        None => {
            let device = uuid::Uuid::new_v4().to_string();
            store.set_setting("device", Some(&device))?;
            device
        }
    };
    let state = SyncState {
        account: store.setting(ACCOUNT)?,
        last_sync: store.setting(LAST_SYNC)?.and_then(|at| at.parse().ok()),
        ..Default::default()
    };
    drop(store);
    app.manage(Service {
        app: app.clone(),
        google: Google::new()?,
        device,
        state: Mutex::new(state),
        requests,
        unsent: AtomicBool::new(false),
        runs: AtomicU64::new(0),
        attempt: AtomicU64::new(0),
    });
    let app = app.clone();
    thread::spawn(move || app.state::<Service>().work(&receiver, &pictures));
    Ok(())
}

impl Service {
    pub fn state(&self) -> SyncState {
        lock(&self.state).clone()
    }

    /// 状態を変えて、画面に知らせる
    fn update(&self, change: impl FnOnce(&mut SyncState)) {
        let state = {
            let mut state = lock(&self.state);
            change(&mut state);
            state.clone()
        };
        let _ = self.app.emit("sync", state);
    }

    pub fn request(&self) {
        let _ = self.requests.send(Request::Now);
    }

    /// 手元で何か変えたとき
    pub fn changed(&self) {
        self.unsent.store(true, Ordering::SeqCst);
        let _ = self.requests.send(Request::Changed);
    }

    /// アプリが前に出たとき。少し前に同期したばかりなら何もしない
    pub fn on_focus(&self) {
        if now() - self.state().last_sync.unwrap_or(0) > 60_000 {
            self.request();
        }
    }

    fn work(&self, requests: &Receiver<Request>, pictures: &Pictures) {
        let mut engine = Engine::default();
        self.run_once(&mut engine, pictures);
        loop {
            match requests.recv_timeout(INTERVAL) {
                Ok(Request::Changed) => while let Ok(Request::Changed) = requests.recv_timeout(QUIET) {},
                Ok(Request::Now) | Err(RecvTimeoutError::Timeout) => {}
                Err(RecvTimeoutError::Disconnected) => return,
            }
            while requests.try_recv().is_ok() {}
            self.run_once(&mut engine, pictures);
        }
    }

    fn run_once(&self, engine: &mut Engine, pictures: &Pictures) {
        let state = self.state();
        let Some(account) = state.account.filter(|_| state.status != Status::SigningIn) else { return };
        self.update(|s| s.set(Status::Running));
        self.unsent.store(false, Ordering::SeqCst);

        let db = self.app.state::<Mutex<Store>>();
        let before = lock(&db).total_changes();
        let result = engine.sync(&db, pictures, &self.device, &self.google.files(&account), now());
        if lock(&db).total_changes() != before {
            let _ = self.app.emit("library", ());
        }
        if result.is_ok() {
            self.app.state::<Fetcher>().resume(&self.app);
        }
        if result.is_err() {
            self.unsent.store(true, Ordering::SeqCst);
        }
        self.runs.fetch_add(1, Ordering::SeqCst);

        let at = now();
        self.update(|s| {
            // 同期している間に、ログアウトしたりログインし直したりしていたら、そちらの状態のままにする
            if s.account.as_ref() != Some(&account) || s.status != Status::Running {
                return;
            }
            match result.and_then(|()| Ok(lock(&db).set_setting(LAST_SYNC, Some(&at.to_string()))?)) {
                Ok(()) => {
                    s.set(Status::Idle);
                    s.last_sync = Some(at);
                }
                Err(e) => s.fail(e),
            }
        });
    }

    pub fn has_unsent(&self) -> bool {
        self.state().account.is_some() && (self.unsent.load(Ordering::SeqCst) || self.state().status == Status::Running)
    }

    /// アプリを閉じる前に、まだ送っていない変更を送る。つながらなければ、次に開いたときに送る
    pub fn finish(&self) {
        let running = self.state().status == Status::Running;
        let enough = self.runs.load(Ordering::SeqCst) + if running { 2 } else { 1 };
        let deadline = Instant::now() + LAST_CHANCE;
        self.request();
        while self.has_unsent() && self.runs.load(Ordering::SeqCst) < enough && Instant::now() < deadline {
            thread::sleep(Duration::from_millis(50));
        }
    }

    /// ブラウザでログインしてもらう
    pub fn sign_in(&self) {
        if self.state().status == Status::SigningIn {
            return;
        }
        let attempt = self.attempt.fetch_add(1, Ordering::SeqCst) + 1;
        self.update(|s| s.set(Status::SigningIn));
        let app = self.app.clone();
        thread::spawn(move || app.state::<Service>().wait_for_sign_in(attempt));
    }

    fn wait_for_sign_in(&self, attempt: u64) {
        let cancelled = || self.attempt.load(Ordering::SeqCst) != attempt;
        let old = self.state().account;
        let open = |url: &str| self.app.opener().open_url(url, None::<&str>).map_err(Failure::other);
        let result = self.google.sign_in(old.as_deref(), open, cancelled);
        if cancelled() {
            return;
        }
        let result = result.and_then(|signed_in| {
            let signed_in = signed_in.ok_or_else(|| Failure::other("やめました"))?;
            let account = signed_in.account.clone();
            self.google.remember(signed_in)?;
            let db = self.app.state::<Mutex<Store>>();
            let store = lock(&db);
            store.set_setting(ACCOUNT, Some(&account))?;
            if old.as_ref() != Some(&account) {
                store.set_setting(LAST_SYNC, None)?;
            }
            Ok(account)
        });
        match result {
            Ok(account) => {
                if let Some(old) = old.as_ref().filter(|old| **old != account) {
                    let _ = self.google.forget(old);
                }
                self.update(|s| {
                    s.set(Status::Idle);
                    if s.account.as_ref() != Some(&account) {
                        s.last_sync = None;
                    }
                    s.account = Some(account);
                });
                self.request();
                crate::bring_to_front(&self.app);
            }
            Err(e) => self.update(|s| {
                s.fail(e);
                // ログインし直す途中だったなら、まだ同期できないまま
                if old.is_some() {
                    s.problem = Some(Problem::SignInExpired);
                }
            }),
        }
    }

    pub fn cancel_sign_in(&self) {
        if self.state().status == Status::SigningIn {
            self.attempt.fetch_add(1, Ordering::SeqCst);
            self.update(|s| s.set(Status::Idle));
            // ログインし直す途中だったなら、期限が切れているかを確かめ直す
            self.request();
        }
    }

    /// このパソコンのブックマークはそのまま残す
    pub fn sign_out(&self) -> Answer<()> {
        let Some(account) = self.state().account else { return Ok(()) };
        self.attempt.fetch_add(1, Ordering::SeqCst);
        self.google.forget(&account)?;
        let db = self.app.state::<Mutex<Store>>();
        let store = lock(&db);
        store.set_setting(ACCOUNT, None)?;
        store.set_setting(LAST_SYNC, None)?;
        drop(store);
        self.update(|s| *s = SyncState::default());
        Ok(())
    }
}
