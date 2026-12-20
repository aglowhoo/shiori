//! スマホ版と同じでなければならない決まり。説明書と例は `sync-spec` にある。

use regex_lite::Regex;
use std::sync::LazyLock;

static URL: LazyLock<Regex> = LazyLock::new(|| Regex::new(r#"(?i)https?://[^\s<>"「」『』（）【】、。]+"#).unwrap());
static BARE_DOMAIN: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)^[a-z0-9-]+(\.[a-z0-9-]+)*\.[a-z]{2,}([/?#:]\S*)?$").unwrap());

const TRACKING: [&str; 7] = ["fbclid", "gclid", "yclid", "igshid", "igsh", "mc_cid", "mc_eid"];
const X_HOSTS: [&str; 4] = ["x.com", "twitter.com", "mobile.twitter.com", "mobile.x.com"];

fn after_scheme(url: &str) -> &str {
    url.split_once("://").map_or(url, |(_, rest)| rest)
}

pub fn host_of(url: &str) -> String {
    let host = after_scheme(url).split(['/', '?', '#']).next().unwrap_or_default();
    let host = host.split_once('@').map_or(host, |(_, rest)| rest);
    host.strip_prefix("www.").unwrap_or(host).to_lowercase()
}

/// 同じページかどうかを見分けるためのキー
pub fn url_key(url: &str) -> String {
    let host = host_of(url);
    let is_x = X_HOSTS.contains(&host.as_str());
    let rest = after_scheme(url);
    let rest = rest.find(['/', '?', '#']).map_or("", |i| &rest[i..]);
    let (page, fragment) = rest.split_once('#').unwrap_or((rest, ""));
    let (path, query) = page.split_once('?').unwrap_or((page, ""));
    let query: Vec<&str> = query
        .split('&')
        .filter(|param| {
            let name = param.split('=').next().unwrap_or_default().to_lowercase();
            !name.is_empty()
                && !name.starts_with("utm_")
                && !TRACKING.contains(&name.as_str())
                && !(is_x && (name == "s" || name == "t"))
        })
        .collect();

    let mut key = if is_x { "x.com".to_owned() } else { host };
    key += path.trim_end_matches('/');
    if !query.is_empty() {
        key += "?";
        key += &query.join("&");
    }
    if fragment.starts_with(['/', '!']) {
        key += "#";
        key += fragment;
    }
    key
}

/// ポストのURLなら、その番号
pub fn tweet_id(url: &str) -> Option<String> {
    static POST: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"/status(?:es)?/([0-9]+)").unwrap());
    if !X_HOSTS.contains(&host_of(url).as_str()) {
        return None;
    }
    POST.captures(url).map(|found| found[1].to_owned())
}

/// Xの中のページ（ほかのポストや画像など）か
pub fn is_inside_x(url: &str) -> bool {
    let host = host_of(url);
    X_HOSTS.contains(&host.as_str()) || host == "pic.twitter.com" || host == "pic.x.com"
}

/// 入力された文からURLを取り出す。「example.com」のように `https://` を省いた入力も受け付ける
pub fn parse_typed_url(input: &str) -> Option<String> {
    let text = input.trim();
    if let Some(found) = URL.find(text) {
        let url = trim_trailing_punctuation(found.as_str());
        if !host_of(url).is_empty() {
            return Some(url.to_owned());
        }
    }
    BARE_DOMAIN.is_match(text).then(|| format!("https://{text}"))
}

fn trim_trailing_punctuation(mut url: &str) -> &str {
    while let Some(last) = url.chars().last() {
        let unbalanced = last == ')' && url.matches(')').count() > url.matches('(').count();
        if !unbalanced && !".,;:!?'".contains(last) {
            break;
        }
        url = &url[..url.len() - last.len_utf8()];
    }
    url
}

const GAP: &str = "\n\n";

/// 自動で入る文や、まとめるときのほかのメモを、今のメモの後ろに足す。1行目がすでにあれば、二重に入らないよう何もしない
pub fn merge_note(memo: &str, note: &str) -> String {
    let first = note.split(['\r', '\n']).next().unwrap_or_default();
    if note.trim().is_empty() || memo.contains(first) {
        memo.to_owned()
    } else if memo.trim().is_empty() {
        note.to_owned()
    } else {
        format!("{memo}{GAP}{note}")
    }
}

/// 入力欄の内容を保存する。`before` は入力欄が知っていた、書き換える前のメモ。
/// 実際のメモに続きがあれば、入力中に届いた自動の文なので残す
pub fn apply_edit(current: &str, before: &str, after: &str) -> String {
    let arrived = if before.is_empty() {
        current
    } else {
        current.strip_prefix(before).and_then(|rest| rest.strip_prefix(GAP)).unwrap_or_default()
    };
    match (arrived, after) {
        ("", _) => after.to_owned(),
        (_, "") => arrived.to_owned(),
        _ => format!("{after}{GAP}{arrived}"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::spec;

    #[test]
    fn url_keys() {
        for case in spec("url-key.json").as_array().unwrap() {
            let url = case["url"].as_str().unwrap();
            assert_eq!(url_key(url), case["key"].as_str().unwrap(), "{url}");
        }
    }

    #[test]
    fn notes() {
        for case in spec("note.json").as_array().unwrap() {
            let text = |name: &str| case[name].as_str().unwrap();
            assert_eq!(merge_note(text("memo"), text("note")), text("result"), "{}", text("name"));
        }
    }

    #[test]
    fn typed_urls() {
        let parse = |text| parse_typed_url(text).unwrap_or_default();
        assert_eq!(parse("面白い記事 https://example.com/a?b=1 です"), "https://example.com/a?b=1");
        assert_eq!(parse("「https://example.com/a」を読んだ"), "https://example.com/a");
        assert_eq!(parse("(https://example.com/a)."), "https://example.com/a");
        assert_eq!(parse("https://ja.wikipedia.org/wiki/A_(B)"), "https://ja.wikipedia.org/wiki/A_(B)");
        assert_eq!(parse(" example.com/x "), "https://example.com/x");
        assert_eq!(parse("ただの文章"), "");
        assert_eq!(parse("https:///"), "");
        assert_eq!(parse("javascript:alert(1)"), "");
    }

    #[test]
    fn post_urls() {
        assert_eq!(tweet_id("https://x.com/jack/status/20?s=20").as_deref(), Some("20"));
        assert_eq!(tweet_id("https://mobile.twitter.com/i/web/status/20").as_deref(), Some("20"));
        assert_eq!(tweet_id("https://www.twitter.com/jack/statuses/20/photo/1").as_deref(), Some("20"));
        assert_eq!(tweet_id("https://x.com/jack"), None);
        assert_eq!(tweet_id("https://example.com/jack/status/20"), None);
    }

    #[test]
    fn text_that_arrived_while_typing_is_kept() {
        assert_eq!(apply_edit("前", "前", "後"), "後");
        assert_eq!(apply_edit("前\n\n本文", "前", "後"), "後\n\n本文");
        assert_eq!(apply_edit("本文", "", "後"), "後\n\n本文");
        assert_eq!(apply_edit("前\n\n本文", "前", ""), "本文");
    }
}
