//! よそのサイトからページや画像を読む。

use regex_lite::Regex;
use reqwest::blocking::{Client, RequestBuilder, Response};
use reqwest::header::{ACCEPT, ACCEPT_LANGUAGE, CONTENT_TYPE, LOCATION, REFERER, USER_AGENT};
use reqwest::{StatusCode, Url, redirect};
use scraper::{Html, Selector};
use std::io::Read;
use std::sync::LazyLock;
use std::thread;
use std::time::Duration;

/// ブラウザと同じ名乗り方に、自分の名前を足したもの。ブラウザ以外を断ったり別の内容を返したりするサイトでも読め、
/// 相手にはShioriだと分かる
const BROWSER: &str =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36 Shiori/1.0";

/// 自分の名前。ブラウザのふりをすると断るところや、短縮URLの行き先をスクリプトで渡そうとするところに使う
const OWN_NAME: &str = "Shiori/1.0";

const MAX_META_REFRESH: usize = 2;

#[derive(Debug)]
pub enum Page {
    Html {
        html: String,
        url: Url,
    },
    Image(String),
    /// ページがない、HTMLではないなど。やり直しても変わらない
    Missing,
    /// つながらない、混んでいるなど。あとでやり直す
    Offline,
}

#[derive(Clone)]
pub struct Web {
    client: Client,
    /// 転送されても追いかけない
    direct: Client,
}

impl Web {
    pub fn new() -> reqwest::Result<Self> {
        let builder = || {
            Client::builder()
                .user_agent(BROWSER)
                .connect_timeout(Duration::from_secs(15))
                .timeout(Duration::from_secs(40))
        };
        let direct = builder().user_agent(OWN_NAME).redirect(redirect::Policy::none());
        Ok(Self { client: builder().build()?, direct: direct.build()? })
    }

    /// ページを読み込む。別のページへ転送するだけのHTMLなら、転送先まで追う
    pub fn page(&self, url: &str, max_bytes: u64) -> Page {
        let Ok(mut next) = Url::parse(url) else { return Page::Missing };
        let mut left = MAX_META_REFRESH;
        loop {
            let page = self.load(next, max_bytes);
            let target = match &page {
                Page::Html { html, url } if left > 0 => refresh_target(html, url),
                _ => None,
            };
            let Some(target) = target else { return page };
            next = target;
            left -= 1;
        }
    }

    fn load(&self, url: Url, max_bytes: u64) -> Page {
        let request = self
            .client
            .get(url)
            .header(ACCEPT, "text/html,application/xhtml+xml,*/*;q=0.8")
            .header(ACCEPT_LANGUAGE, "ja,en;q=0.8");
        let response = match send(request) {
            Ok(response) => response,
            Err(e) if e.is_builder() => return Page::Missing,
            Err(_) => return Page::Offline,
        };
        let status = response.status();
        if status.is_server_error() || status == StatusCode::TOO_MANY_REQUESTS {
            return Page::Offline;
        }
        if !status.is_success() {
            return Page::Missing;
        }
        let kind = content_type(&response);
        let url = response.url().clone();
        if kind.starts_with("image/") {
            return Page::Image(url.into());
        }
        if !kind.is_empty() && !kind.contains("html") {
            return Page::Missing;
        }
        let mut bytes = Vec::new();
        match response.take(max_bytes).read_to_end(&mut bytes) {
            Ok(_) => Page::Html { html: decode(&bytes, &kind), url },
            Err(_) => Page::Offline,
        }
    }

    /// 画像などの中身と、その種類。`limit` より長ければ、そこまでを返す
    pub fn download(&self, url: &str, referer: Option<&str>, limit: u64) -> Option<(Vec<u8>, String)> {
        let mut request = self.client.get(url);
        if let Some(referer) = referer {
            request = request.header(REFERER, referer);
        }
        let response = send(request).ok()?.error_for_status().ok()?;
        let kind = content_type(&response);
        let mut bytes = Vec::new();
        response.take(limit).read_to_end(&mut bytes).ok()?;
        Some((bytes, kind))
    }

    /// JSONを読む。電波の乱れなどは一度だけやり直す
    pub fn json(&self, url: Url) -> Option<serde_json::Value> {
        for attempt in 0..2 {
            if attempt > 0 {
                thread::sleep(Duration::from_millis(1500));
            }
            let Ok(response) = self.client.get(url.clone()).send() else { continue };
            let status = response.status();
            if status.is_success() {
                return response.json().ok();
            }
            if !status.is_server_error() && status != StatusCode::TOO_MANY_REQUESTS {
                return None;
            }
        }
        None
    }

    /// 短縮URLの行き先
    pub fn destination(&self, short: &str) -> Option<String> {
        let response = self.direct.head(short).send().ok()?;
        let location = response.headers().get(LOCATION)?.to_str().ok()?;
        location.starts_with("http").then(|| location.to_owned())
    }
}

/// Wikipediaのように、ブラウザのふりを断るサイトには、名乗り直してもう一度だけ頼む
fn send(request: RequestBuilder) -> reqwest::Result<Response> {
    let again = request.try_clone();
    let response = request.send()?;
    let refused = matches!(response.status(), StatusCode::FORBIDDEN | StatusCode::TOO_MANY_REQUESTS);
    match again.filter(|_| refused) {
        Some(again) => again.header(USER_AGENT, OWN_NAME).send(),
        None => Ok(response),
    }
}

fn content_type(response: &Response) -> String {
    let value = response.headers().get(CONTENT_TYPE).and_then(|v| v.to_str().ok());
    value.unwrap_or_default().to_lowercase()
}

/// 文字コードの指定がなければ、HTMLの中のmetaタグから判定する
fn decode(bytes: &[u8], content_type: &str) -> String {
    static CHARSET: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"(?i)charset\s*=\s*["']?\s*([a-z0-9_-]+)"#).unwrap());
    let named = |text: &str| encoding_rs::Encoding::for_label(CHARSET.captures(text)?.get(1)?.as_str().as_bytes());
    let head = String::from_utf8_lossy(&bytes[..bytes.len().min(8 * 1024)]);
    let encoding = named(content_type).or_else(|| named(&head)).unwrap_or(encoding_rs::UTF_8);
    // 先頭にBOMがあれば、そちらが優先される
    encoding.decode(bytes).0.into_owned()
}

/// コードに書いてある、決まったセレクター
pub fn selector(css: &str) -> Selector {
    Selector::parse(css).expect("セレクターの書き方が正しくありません")
}

/// 題名のない、別のページへ転送するだけのHTMLなら、その転送先
fn refresh_target(html: &str, url: &Url) -> Option<Url> {
    static TARGET: LazyLock<Regex> = LazyLock::new(|| Regex::new(r#"(?i)url\s*=\s*['"]?([^'"]+)"#).unwrap());
    // 転送するだけのHTMLは短い
    if html.len() > 64 * 1024 {
        return None;
    }
    let doc = Html::parse_document(html);
    let has_title = doc.select(&selector("title")).any(|t| t.text().any(|t| !t.trim().is_empty()));
    if has_title || doc.select(&selector(r#"meta[property="og:title" i]"#)).next().is_some() {
        return None;
    }
    let refresh = doc.select(&selector(r#"meta[http-equiv="refresh" i]"#)).next()?.attr("content")?;
    let target = url.join(TARGET.captures(refresh)?.get(1)?.as_str().trim()).ok()?;
    target.scheme().starts_with("http").then_some(target)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn finds_the_character_set() {
        let html = r#"<html><head><meta charset="Shift_JIS"><title>日本語の題名</title></head></html>"#;
        assert_eq!(decode(&encoding_rs::SHIFT_JIS.encode(html).0, "text/html"), html);
        assert_eq!(decode(&encoding_rs::EUC_JP.encode("日本語").0, "text/html; charset=euc-jp"), "日本語");
        assert_eq!(decode("日本語".as_bytes(), ""), "日本語");
    }

    #[test]
    fn follows_only_pages_that_just_redirect() {
        let refresh = r#"<meta http-equiv="Refresh" content="1; url=/docs/start.html"/>"#;
        let url = Url::parse("https://example.com/docs/old.html").unwrap();
        assert_eq!(refresh_target(refresh, &url).unwrap().as_str(), "https://example.com/docs/start.html");
        // 定期的に再読み込みするだけの普通のページは追いかけない
        assert!(refresh_target(&format!("<title>速報</title>{refresh}"), &url).is_none());
    }
}
