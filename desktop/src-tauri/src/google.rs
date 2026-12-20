//! Googleでのログインと、ドライブの中の、Shioriだけが読み書きできる見えない場所（appDataFolder）。

use crate::sync::{Answer, Failure, Problem, Remote, RemoteFile, lock};
use base64::Engine;
use base64::prelude::BASE64_URL_SAFE_NO_PAD;
use keyring::Entry;
use reqwest::Method;
use reqwest::blocking::{Client, RequestBuilder};
use serde::Deserialize;
use serde::de::DeserializeOwned;
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use std::io::{ErrorKind, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::Mutex;
use std::thread::sleep;
use std::time::{Duration, Instant};
use tauri::Url;
use uuid::Uuid;

/// Google Cloudに登録した、デスクトップ用のクライアント。配るアプリに入れてよいものだが、公開する場所には置かない。
/// ビルドのときに build.rs が取り込む。ファイルなしで作った版では空
const CLIENT: &str = include_str!(concat!(env!("OUT_DIR"), "/google-client.json"));
/// ほかのファイルは見えない許可
const SCOPE: &str = "https://www.googleapis.com/auth/drive.appdata";
const FIELDS: &str = "id,name,version,appProperties";
/// ログインの情報を、Windowsの資格情報マネージャーにしまうときの名前
const KEEPER: &str = if cfg!(debug_assertions) { "Shiori（開発中）" } else { "Shiori" };
const SIGN_IN_LIMIT: Duration = Duration::from_secs(5 * 60);

#[derive(Deserialize)]
struct ClientFile {
    installed: Installed,
}

#[derive(Default, Deserialize)]
struct Installed {
    client_id: String,
    client_secret: String,
    auth_uri: String,
    token_uri: String,
}

#[derive(Deserialize)]
struct Tokens {
    access_token: String,
    expires_in: u64,
    refresh_token: Option<String>,
    #[serde(default)]
    scope: String,
}

/// 短い間だけ使える鍵
struct Access {
    account: String,
    token: String,
    until: Instant,
}

pub struct SignedIn {
    pub account: String,
    tokens: Tokens,
}

pub struct Google {
    http: Client,
    app: Installed,
    drive: String,
    access: Mutex<Option<Access>>,
}

impl Google {
    pub fn new() -> Answer<Self> {
        let mut app = if CLIENT.is_empty() { Installed::default() } else { serde_json::from_str::<ClientFile>(CLIENT)?.installed };
        let mut drive = "https://www.googleapis.com".to_owned();
        // 開発中は、手元の偽のGoogleで試せるようにする
        if let Some(fake) = cfg!(debug_assertions).then(|| std::env::var("SHIORI_GOOGLE").ok()).flatten() {
            if app.client_id.is_empty() {
                app.client_id = "fake".to_owned();
            }
            app.auth_uri = format!("{fake}/auth");
            app.token_uri = format!("{fake}/token");
            drive = fake;
        }
        let http = Client::builder()
            .connect_timeout(Duration::from_secs(20))
            .timeout(Duration::from_secs(120))
            .build()
            .map_err(Failure::other)?;
        Ok(Self { http, app, drive, access: Mutex::new(None) })
    }

    /// ブラウザでログインしてもらい、結果を 127.0.0.1 で受け取る（PKCE）。途中でやめたら None
    pub fn sign_in(
        &self,
        hint: Option<&str>,
        open: impl FnOnce(&str) -> Answer<()>,
        cancelled: impl Fn() -> bool,
    ) -> Answer<Option<SignedIn>> {
        // 試しに変えたデータが、普段使いの端末に届かないようにする
        if cfg!(debug_assertions) && std::env::var_os("SHIORI_GOOGLE").is_none() {
            return Err(Failure::other("開発中の版では、本物のGoogleにログインできません"));
        }
        if self.app.client_id.is_empty() {
            return Err(Failure::other("Googleのクライアントのファイルなしで作った版なので、ログインできません"));
        }
        let listener = TcpListener::bind("127.0.0.1:0")?;
        listener.set_nonblocking(true)?;
        let redirect = format!("http://127.0.0.1:{}", listener.local_addr()?.port());
        let state = Uuid::new_v4().simple().to_string();
        let verifier = format!("{}{}", Uuid::new_v4().simple(), Uuid::new_v4().simple());
        let challenge = BASE64_URL_SAFE_NO_PAD.encode(Sha256::digest(&verifier));

        let mut url = Url::parse(&self.app.auth_uri).map_err(Failure::other)?;
        url.query_pairs_mut()
            .append_pair("client_id", &self.app.client_id)
            .append_pair("redirect_uri", &redirect)
            .append_pair("response_type", "code")
            .append_pair("scope", SCOPE)
            .append_pair("state", &state)
            .append_pair("code_challenge", &challenge)
            .append_pair("code_challenge_method", "S256");
        match hint {
            Some(account) => url.query_pairs_mut().append_pair("login_hint", account),
            None => url.query_pairs_mut().append_pair("prompt", "select_account"),
        };
        open(url.as_str())?;

        let deadline = Instant::now() + SIGN_IN_LIMIT;
        while Instant::now() < deadline {
            if cancelled() {
                return Ok(None);
            }
            let mut browser = match listener.accept() {
                Ok((browser, _)) => browser,
                Err(e) if e.kind() == ErrorKind::WouldBlock => {
                    sleep(Duration::from_millis(100));
                    continue;
                }
                Err(e) => return Err(e.into()),
            };
            // アイコンの取得や、ほかのページからの呼び出しには答えない
            let Some(reply) = read_reply(&mut browser, &redirect, &state) else {
                let _ = answer(&mut browser, "404 Not Found", "");
                continue;
            };
            let result = reply.and_then(|code| self.exchange(&code, &verifier, &redirect));
            let text = match result {
                Ok(_) => "ログインしました。このタブを閉じて、Shioriに戻ってください。",
                Err(_) => "ログインできませんでした。Shioriに戻って、もう一度お試しください。",
            };
            let _ = answer(&mut browser, "200 OK", text);
            return result.map(Some);
        }
        Err(Failure::other("時間内にログインが終わりませんでした"))
    }

    fn exchange(&self, code: &str, verifier: &str, redirect: &str) -> Answer<SignedIn> {
        let tokens = self.request_tokens(&[
            ("grant_type", "authorization_code"),
            ("code", code),
            ("code_verifier", verifier),
            ("redirect_uri", redirect),
        ])?;
        if !tokens.scope.split(' ').any(|s| s == SCOPE) {
            return Err(Failure::other("ドライブを使う許可がありません"));
        }
        let url = format!("{}/drive/v3/about", self.drive);
        let about = self.http.get(url).query(&[("fields", "user(emailAddress)")]).bearer_auth(&tokens.access_token);
        let about: Value = json_of(&send(about)?)?;
        let account =
            about["user"]["emailAddress"].as_str().ok_or_else(|| Failure::other("アカウントが分かりません"))?;
        Ok(SignedIn { account: account.to_owned(), tokens })
    }

    fn request_tokens(&self, fields: &[(&str, &str)]) -> Answer<Tokens> {
        let own = [("client_id", self.app.client_id.as_str()), ("client_secret", self.app.client_secret.as_str())];
        let form: Vec<_> = own.iter().chain(fields).collect();
        json_of(&send(self.http.post(&self.app.token_uri).form(&form))?)
    }

    /// 次に開いたときもログインしたままにする
    pub fn remember(&self, signed_in: SignedIn) -> Answer<()> {
        let SignedIn { account, tokens } = signed_in;
        let refresh =
            tokens.refresh_token.as_deref().ok_or_else(|| Failure::other("ログインを続ける鍵がもらえませんでした"))?;
        Entry::new(KEEPER, &account).and_then(|e| e.set_password(refresh)).map_err(Failure::other)?;
        *lock(&self.access) = Some(Access::new(account, &tokens));
        Ok(())
    }

    /// このパソコンから、ログインの情報を消す
    pub fn forget(&self, account: &str) -> Answer<()> {
        *lock(&self.access) = None;
        match Entry::new(KEEPER, account).and_then(|e| e.delete_credential()) {
            Ok(()) | Err(keyring::Error::NoEntry) => Ok(()),
            Err(e) => Err(Failure::other(e)),
        }
    }

    fn token(&self, account: &str) -> Answer<String> {
        let mut access = lock(&self.access);
        if let Some(known) = access.as_ref().filter(|a| a.account == account && a.until > Instant::now()) {
            return Ok(known.token.clone());
        }
        let refresh = Entry::new(KEEPER, account).and_then(|e| e.get_password()).map_err(|e| match e {
            keyring::Error::NoEntry => Failure::new(Problem::SignInExpired, e),
            e => Failure::other(e),
        })?;
        let tokens =
            self.request_tokens(&[("grant_type", "refresh_token"), ("refresh_token", &refresh)]).map_err(|e| {
                if e.detail.contains("invalid_grant") { Failure { problem: Problem::SignInExpired, ..e } } else { e }
            })?;
        let token = tokens.access_token.clone();
        *access = Some(Access::new(account.to_owned(), &tokens));
        Ok(token)
    }

    pub fn files<'a>(&'a self, account: &'a str) -> DriveFiles<'a> {
        DriveFiles { google: self, account }
    }
}

impl Access {
    /// 期限の少し前に取り直す
    fn new(account: String, tokens: &Tokens) -> Self {
        let until = Instant::now() + Duration::from_secs(tokens.expires_in.saturating_sub(120));
        Self { account, token: tokens.access_token.clone(), until }
    }
}

/// ログインの結果として開かれたページなら、その中身を読む
fn read_reply(browser: &mut TcpStream, redirect: &str, state: &str) -> Option<Answer<String>> {
    browser.set_nonblocking(false).ok()?;
    browser.set_read_timeout(Some(Duration::from_secs(2))).ok()?;
    let mut request = Vec::new();
    let mut buffer = [0; 2048];
    while !request.windows(2).any(|end| end == b"\r\n") && request.len() < 16 * 1024 {
        match browser.read(&mut buffer) {
            Ok(0) | Err(_) => return None,
            Ok(n) => request.extend_from_slice(&buffer[..n]),
        }
    }
    let request = String::from_utf8_lossy(&request);
    let path = request.strip_prefix("GET ")?.split(' ').next()?;
    let url = Url::parse(&format!("{redirect}{path}")).ok()?;
    let find = |name: &str| url.query_pairs().find(|(key, _)| key == name).map(|(_, value)| value.into_owned());
    if find("state")? != state {
        return None;
    }
    Some(match find("code") {
        Some(code) => Ok(code),
        None => Err(Failure::other(find("error")?)),
    })
}

fn answer(browser: &mut TcpStream, status: &str, text: &str) -> std::io::Result<()> {
    let body = format!(
        "<!doctype html><html lang=ja><meta charset=utf-8><meta name=viewport content=\"width=device-width\"><title>Shiori</title>\
         <style>:root{{color-scheme:light dark}}body{{display:grid;place-items:center;min-height:90vh;margin:24px;\
         font:700 18px/1.8 system-ui,sans-serif;color:light-dark(#14213a,#e8eff9);background:light-dark(#e9eff6,#0f182b)}}</style>\
         <p>{text}</p></html>"
    );
    write!(
        browser,
        "HTTP/1.1 {status}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {}\r\n\
         Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n{body}",
        body.len()
    )
}

fn json_of<T: DeserializeOwned>(data: &[u8]) -> Answer<T> {
    Ok(serde_json::from_slice(data)?)
}

fn send(request: RequestBuilder) -> Answer<Vec<u8>> {
    let offline = |e: reqwest::Error| Failure::new(Problem::Offline, e.without_url());
    let response = request.send().map_err(offline)?;
    let status = response.status();
    let body = response.bytes().map_err(offline)?;
    if status.is_success() {
        return Ok(body.into());
    }
    let text: String = String::from_utf8_lossy(&body).chars().take(400).collect();
    let problem = match status.as_u16() {
        401 => Problem::SignInExpired,
        403 if text.to_lowercase().contains("insufficient") => Problem::SignInExpired,
        _ => Problem::Other,
    };
    Err(Failure::new(problem, format!("{status} {text}")))
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct FileList {
    #[serde(default)]
    files: Vec<DriveFile>,
    next_page_token: Option<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct DriveFile {
    id: String,
    name: String,
    version: String,
    #[serde(default)]
    app_properties: Properties,
}

#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct Properties {
    saved_at: Option<String>,
}

impl From<DriveFile> for RemoteFile {
    fn from(f: DriveFile) -> Self {
        let saved_at = f.app_properties.saved_at.and_then(|at| at.parse().ok());
        Self { id: f.id, name: f.name, version: f.version, saved_at }
    }
}

pub struct DriveFiles<'a> {
    google: &'a Google,
    account: &'a str,
}

impl DriveFiles<'_> {
    /// 鍵が使えなくなっていたら、1度だけ新しい鍵で試し直す
    fn call(&self, method: Method, path: &str, build: impl Fn(RequestBuilder) -> RequestBuilder) -> Answer<Vec<u8>> {
        let attempt = || {
            let token = self.google.token(self.account)?;
            let request = self.google.http.request(method.clone(), format!("{}{path}", self.google.drive));
            send(build(request.bearer_auth(token)))
        };
        match attempt() {
            Err(e) if e.problem == Problem::SignInExpired && e.detail.starts_with("401") => {
                *lock(&self.google.access) = None;
                attempt()
            }
            result => result,
        }
    }

    /// 説明と中身を1度に送る（multipart/related）
    fn upload(
        &self,
        method: Method,
        path: &str,
        mut about: Value,
        data: &[u8],
        saved_at: Option<i64>,
    ) -> Answer<RemoteFile> {
        if let Some(at) = saved_at {
            about["appProperties"] = json!({ "savedAt": at.to_string() });
        }
        let boundary = Uuid::new_v4().simple().to_string();
        let mut body = format!(
            "--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{about}\r\n\
             --{boundary}\r\nContent-Type: application/octet-stream\r\n\r\n"
        )
        .into_bytes();
        body.extend_from_slice(data);
        body.extend_from_slice(format!("\r\n--{boundary}--\r\n").as_bytes());
        let sent = self.call(method, path, |request| {
            request
                .query(&[("uploadType", "multipart"), ("fields", FIELDS)])
                .header("Content-Type", format!("multipart/related; boundary={boundary}"))
                .body(body.clone())
        })?;
        json_of::<DriveFile>(&sent).map(Into::into)
    }
}

impl Remote for DriveFiles<'_> {
    fn list(&self) -> Answer<Vec<RemoteFile>> {
        let mut files = Vec::new();
        let mut page: Option<String> = None;
        loop {
            let fields = format!("nextPageToken,files({FIELDS})");
            let data = self.call(Method::GET, "/drive/v3/files", |request| {
                let request =
                    request.query(&[("spaces", "appDataFolder"), ("pageSize", "1000"), ("fields", fields.as_str())]);
                match &page {
                    Some(page) => request.query(&[("pageToken", page)]),
                    None => request,
                }
            })?;
            let list: FileList = json_of(&data)?;
            files.extend(list.files.into_iter().map(RemoteFile::from));
            page = list.next_page_token;
            if page.is_none() {
                return Ok(files);
            }
        }
    }

    fn read(&self, id: &str) -> Answer<Vec<u8>> {
        self.call(Method::GET, &format!("/drive/v3/files/{id}"), |request| request.query(&[("alt", "media")]))
    }

    fn create(&self, name: &str, data: Vec<u8>, saved_at: Option<i64>) -> Answer<RemoteFile> {
        let about = json!({ "name": name, "parents": ["appDataFolder"] });
        self.upload(Method::POST, "/upload/drive/v3/files", about, &data, saved_at)
    }

    fn update(&self, id: &str, data: Vec<u8>, saved_at: Option<i64>) -> Answer<RemoteFile> {
        self.upload(Method::PATCH, &format!("/upload/drive/v3/files/{id}"), json!({}), &data, saved_at)
    }

    fn delete(&self, id: &str) -> Answer<()> {
        match self.call(Method::DELETE, &format!("/drive/v3/files/{id}"), |request| request) {
            // ほかの端末ですでに消えていた
            Err(e) if e.detail.starts_with("404") => Ok(()),
            result => result.map(drop),
        }
    }
}
