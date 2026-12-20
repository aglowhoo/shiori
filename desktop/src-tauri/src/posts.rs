//! Xのポストを読む。Xが公開している埋め込み用のAPIを使うので、ログインはいらない。
//! 返信先、画像、長いポストの続きは分からない。メモの形はスマホ版（TweetReader.kt）と同じ。

use crate::rules::{host_of, is_inside_x, tweet_id, url_key};
use crate::web::{Web, selector};
use ego_tree::NodeRef;
use reqwest::Url;
use scraper::{ElementRef, Html, Node};
use serde::Serialize;

#[derive(Debug, PartialEq)]
pub struct Post {
    pub title: String,
    /// メモに入れる本文
    pub note: String,
    /// 別々のページを指すURL
    pub links: Vec<PostLink>,
}

/// ポストの中のURL。`note` はこれをブックマークしたときのメモで、本文からこのURLだけを抜いたもの
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct PostLink {
    pub url: String,
    pub note: String,
}

struct Tweet {
    /// 「名前（@ID）」
    author: String,
    text: String,
    links: Vec<String>,
    quoted: Option<Box<Tweet>>,
}

/// 読む相手。テストでは、決まった答えを返すものに替える
pub trait Source {
    fn embed(&self, id: &str) -> Option<serde_json::Value>;
    /// 短縮URLの行き先
    fn destination(&self, short: &str) -> Option<String>;
}

impl Source for Web {
    fn embed(&self, id: &str) -> Option<serde_json::Value> {
        let post = format!("https://x.com/i/status/{id}");
        let query = [("omit_script", "1"), ("dnt", "1"), ("lang", "ja"), ("url", &post)];
        self.json(Url::parse_with_params("https://publish.x.com/oembed", query).ok()?)
    }

    fn destination(&self, short: &str) -> Option<String> {
        Web::destination(self, short)
    }
}

/// ポスト以外のURLや、読めなかったときは None
pub fn read(source: &dyn Source, url: &str) -> Option<Post> {
    let tweet = load(source, &tweet_id(url)?, true)?;
    let mut links: Vec<PostLink> = Vec::new();
    for url in &tweet.links {
        if !links.iter().any(|known| url_key(&known.url) == url_key(url)) {
            links.push(PostLink { url: url.clone(), note: note_without(&tweet, url) });
        }
    }
    Some(Post { title: tweet.author.clone(), note: note(&tweet, &tweet.text), links })
}

fn load(source: &dyn Source, id: &str, with_quoted: bool) -> Option<Tweet> {
    let json = source.embed(id)?;
    let text = |name: &str| json[name].as_str().unwrap_or_default();
    let html = Html::parse_fragment(text("html"));
    let body = html.select(&selector("blockquote > p")).next()?;
    let link = selector("a[href]");
    let href = |a: &ElementRef| a.attr("href").unwrap_or_default().to_owned();
    let anchors: Vec<ElementRef> = body.select(&link).filter(|a| host_of(&href(a)) == "t.co").collect();

    // リンクは短縮URLなので、行き先を1つずつ調べて、代わりに出す文を決める
    let mut shown = vec![String::new(); anchors.len()];
    let (mut links, mut quoted, mut cut) = (Vec::new(), None, false);
    // 引用したポストへのリンクは最後に付くので、後ろから見る
    for (i, anchor) in anchors.iter().enumerate().rev() {
        if anchor.text().next().is_some_and(|t| t.starts_with("pic.")) {
            continue;
        }
        let short = href(anchor).replacen("http://", "https://", 1);
        let Some(url) = source.destination(&short) else {
            shown[i] = short;
            continue;
        };
        let linked = tweet_id(&url);
        if linked.as_deref() == Some(id) {
            // 自分へのリンクは、画像か、長くて切れた本文の続き
            cut |= !url.contains("/photo/") && !url.contains("/video/");
            continue;
        }
        if let Some(linked) = linked.filter(|_| with_quoted && quoted.is_none()) {
            quoted = load(source, &linked, false).map(Box::new);
            if quoted.is_some() {
                continue;
            }
        }
        if !is_inside_x(&url) {
            links.insert(0, url.clone());
        }
        shown[i] = url;
    }

    let mut words = String::new();
    write_text(*body, &anchors, &shown, &mut words);
    let mut words = words.trim().to_owned();
    if cut {
        words = format!("{}…", words.trim_end_matches(['…', ' ']));
    }
    let handle = text("author_url").rsplit('/').next().unwrap_or_default();
    Some(Tweet { author: format!("{}（@{handle}）", text("author_name")), text: words, links, quoted })
}

/// 中の文章を書き出す。`anchors` のリンクは、同じ順の `shown` の文に替える
fn write_text(node: NodeRef<Node>, anchors: &[ElementRef], shown: &[String], out: &mut String) {
    for child in node.children() {
        if let Some(i) = anchors.iter().position(|a| a.id() == child.id()) {
            // リンクの前の改行は、このHTMLでは消えている
            if !shown[i].is_empty() && out.ends_with(|c: char| !c.is_whitespace()) {
                out.push(' ');
            }
            out.push_str(&shown[i]);
            continue;
        }
        match child.value() {
            Node::Text(text) => out.push_str(text),
            Node::Element(e) if e.name() == "br" => out.push('\n'),
            _ => write_text(child, anchors, shown, out),
        }
    }
}

fn note(tweet: &Tweet, text: &str) -> String {
    let words =
        |author: &str, text: &str| if text.is_empty() { author.to_owned() } else { format!("{author}\n{text}") };
    let mut note = words(&tweet.author, text);
    if let Some(quoted) = &tweet.quoted {
        note += "\n\n引用\n";
        note += &words(&quoted.author, &quoted.text);
    }
    note
}

fn note_without(tweet: &Tweet, url: &str) -> String {
    let text = cut_url(&tweet.text, url);
    // リンクだけのポストなら、メモに書くことはない
    if text.is_empty() && tweet.quoted.is_none() { String::new() } else { note(tweet, &text) }
}

/// URLを抜いたあとに残る、空の行や行末の空白も片付ける
fn cut_url(text: &str, url: &str) -> String {
    let Some((before, after)) = text.split_once(url) else { return text.to_owned() };
    let after = if before.ends_with(' ') { after.strip_prefix(' ').unwrap_or(after) } else { after };
    let joined = format!("{before}{after}");
    let lines: Vec<&str> = joined.split('\n').map(|line| line.trim_end_matches([' ', '\t'])).collect();
    let mut text = lines.join("\n");
    while text.contains("\n\n\n") {
        text = text.replace("\n\n\n", "\n\n");
    }
    text.trim().to_owned()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    use std::collections::HashMap;

    #[derive(Default)]
    struct Fake {
        embeds: HashMap<&'static str, String>,
        short: HashMap<&'static str, &'static str>,
    }

    impl Source for Fake {
        fn embed(&self, id: &str) -> Option<serde_json::Value> {
            let text = self.embeds.get(id)?;
            let html = format!(
                r#"<blockquote class="twitter-tweet"><p lang="ja" dir="ltr">{text}</p>&mdash; 名前 (@who)
                <a href="https://x.com/who/status/1">2026年12月6日</a></blockquote>"#
            );
            Some(json!({ "author_name": "名前", "author_url": "https://x.com/who", "html": html }))
        }

        fn destination(&self, short: &str) -> Option<String> {
            self.short.get(short.strip_prefix("https://t.co/")?).map(|url| url.to_string())
        }
    }

    fn link(short: &str) -> String {
        format!(r#"<a href="https://t.co/{short}">https://t.co/{short}</a>"#)
    }

    fn post(fake: &Fake, id: &str) -> Post {
        read(fake, &format!("https://x.com/a/status/{id}?s=20")).unwrap()
    }

    #[test]
    fn takes_each_link_out_of_the_text() {
        let mut fake = Fake::default();
        fake.short.extend([("a", "https://example.com/1"), ("b", "https://example.org/2")]);
        let text = format!(
            r#"読んだ &amp; 良かった <a href="https://x.com/hashtag/本?src=hash">#本</a><br><br>1つ目{}<br>2つ目 {}
            <a href="http://t.co/pic">pic.twitter.com/pic</a>"#,
            link("a"),
            link("b")
        );
        fake.embeds.insert("1", text);
        let found = post(&fake, "1");
        assert_eq!(found.title, "名前（@who）");
        let expect = [
            ("https://example.com/1", "名前（@who）\n読んだ & 良かった #本\n\n1つ目\n2つ目 https://example.org/2"),
            ("https://example.org/2", "名前（@who）\n読んだ & 良かった #本\n\n1つ目 https://example.com/1\n2つ目"),
        ];
        let links: Vec<_> = found.links.iter().map(|l| (l.url.as_str(), l.note.as_str())).collect();
        assert_eq!(links, expect);
        // リンクだけのポストは、メモに書くことがない
        fake.embeds.insert("2", link("a"));
        assert_eq!(post(&fake, "2").links[0].note, "");
    }

    #[test]
    fn reads_quoted_and_long_posts() {
        let mut fake = Fake::default();
        fake.short.extend([
            ("q", "https://twitter.com/b/status/9"),
            ("self", "https://twitter.com/i/web/status/1"),
            ("photo", "https://twitter.com/i/web/status/1/photo/1"),
            ("gone", "https://x.com/b/status/404"),
            ("deep", "https://x.com/c/status/7"),
        ]);
        fake.embeds.insert("7", "引用元の引用元".into());
        fake.embeds.insert("9", format!("引用元 {}", link("deep")));
        fake.embeds.insert("1", format!("長い文の途中… {} {}", link("self"), link("q")));
        assert_eq!(
            post(&fake, "1").note,
            "名前（@who）\n長い文の途中…\n\n引用\n名前（@who）\n引用元 https://x.com/c/status/7"
        );
        fake.embeds.insert("1", format!("写真 {}", link("photo")));
        assert_eq!(post(&fake, "1").note, "名前（@who）\n写真");
        // 引用元が読めないときや、行き先が分からないときは、リンクを残す
        fake.embeds.insert("2", format!("これ {}", link("gone")));
        assert_eq!(post(&fake, "2").note, "名前（@who）\nこれ https://x.com/b/status/404");
        fake.embeds.insert("3", format!("これ {}", link("unknown")));
        assert_eq!(post(&fake, "3").note, "名前（@who）\nこれ https://t.co/unknown");
        assert!(post(&fake, "3").links.is_empty());
        assert!(read(&fake, "https://x.com/a/status/404").is_none());
        assert!(read(&fake, "https://example.com/a/status/1").is_none());
    }
}
