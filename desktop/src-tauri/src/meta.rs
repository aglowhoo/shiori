//! ページのHTMLから、題名・説明・サムネイルのURLを読み取る。決め方はスマホ版（HtmlMetaFetcher.kt、PageImages.kt）と同じ。

use crate::picture;
use crate::web::{Page, Web, selector};
use regex_lite::Regex;
use reqwest::Url;
use scraper::{ElementRef, Html};
use std::collections::HashSet;
use std::sync::LazyLock;

const MAX_HTML_BYTES: u64 = 2 * 1024 * 1024;
const MAX_ICON_BYTES: u64 = 512 * 1024;
/// 画像の大きさは先頭に書かれているので、全部は読まない
const MAX_PROBE_BYTES: u64 = 128 * 1024;
const MAX_PROBES: usize = 5;

#[derive(Debug, Default, Clone, PartialEq)]
pub struct Meta {
    pub title: String,
    pub description: String,
    pub site_name: String,
    pub image_url: Option<String>,
    pub icon_url: Option<String>,
    /// サイトらしい色（ARGB）。分からなければ None
    pub site_color: Option<i32>,
}

#[derive(Debug)]
pub enum Fetched {
    Found(Meta),
    /// やり直しても変わらない
    Unavailable,
    /// あとでやり直す
    Offline,
}

pub fn fetch(web: &Web, url: &str) -> Fetched {
    match web.page(url, MAX_HTML_BYTES) {
        Page::Html { html, url } => {
            let (meta, candidates) = read(&html, &url);
            Fetched::Found(with_own_cover(web, meta, candidates, &url))
        }
        Page::Image(url) => Fetched::Found(Meta { image_url: Some(url), ..Default::default() }),
        Page::Missing => Fetched::Unavailable,
        Page::Offline => Fetched::Offline,
    }
}

/// サイトが用意した画像がなければ、本文の画像を探す。それもなければ、題名の表紙に使うアイコンの色を調べる
fn with_own_cover(web: &Web, mut meta: Meta, candidates: Vec<Candidate>, page: &Url) -> Meta {
    if meta.image_url.is_some() {
        return meta;
    }
    let mut probes = 0;
    let mut is_large = |url: &str| {
        probes += 1;
        let size = |(bytes, _): (Vec<u8>, String)| picture::size(&bytes);
        probes <= MAX_PROBES && web.download(url, None, MAX_PROBE_BYTES).and_then(size).is_some_and(is_cover_size)
    };
    if let Some(found) = candidates.into_iter().find(|c| c.size.is_some() || is_large(&c.url)) {
        meta.image_url = Some(found.url);
        return meta;
    }
    let icon = meta.icon_url.clone().or_else(|| page.join("/favicon.ico").ok().map(String::from));
    let Some(icon) = icon else { return meta };
    if let Some(pixels) = web.download(&icon, None, MAX_ICON_BYTES).and_then(|(bytes, _)| picture::pixels(&bytes)) {
        meta.icon_url = Some(icon);
        meta.site_color = meta.site_color.or_else(|| dominant_color(&pixels));
    }
    meta
}

/// 本文の中で見つけた画像。大きさがHTMLに書かれていなければ None
#[derive(Debug, PartialEq)]
struct Candidate {
    url: String,
    size: Option<(u32, u32)>,
}

fn read(html: &str, url: &Url) -> (Meta, Vec<Candidate>) {
    let doc = Html::parse_document(html);
    let base = doc.select(&selector("base[href]")).next().and_then(|b| url.join(b.attr("href")?).ok());
    let base = base.unwrap_or_else(|| url.clone());

    let mut metas: Vec<(String, &str)> = Vec::new();
    for meta in doc.select(&selector("meta[content]")) {
        let content = meta.attr("content").unwrap_or_default().trim();
        let names = ["property", "name"].into_iter().filter_map(|key| meta.attr(key));
        if !content.is_empty() {
            metas.extend(names.map(|name| (name.to_lowercase(), content)));
        }
    }
    let find = |name: &&str| metas.iter().find(|(key, _)| key == name).map(|(_, content)| *content);
    let text = |names: &[&str]| names.iter().find_map(find).map(str::to_owned);
    let link = |css: &str| {
        let links: Vec<ElementRef> = doc.select(&selector(css)).collect();
        links.iter().filter_map(|l| resolve(&base, l.attr("href")?)).find(|url| !url.ends_with(".svg"))
    };
    let title = || {
        let title = ["head > title", "title"].iter().find_map(|css| doc.select(&selector(css)).next())?;
        Some(title.text().collect::<String>().split_whitespace().collect::<Vec<_>>().join(" "))
    };

    let meta = Meta {
        title: text(&["og:title", "twitter:title"]).or_else(title).unwrap_or_default(),
        description: text(&["og:description", "twitter:description", "description"]).unwrap_or_default(),
        site_name: text(&["og:site_name", "application-name"]).unwrap_or_default(),
        image_url: ["og:image:secure_url", "og:image:url", "og:image", "twitter:image", "twitter:image:src"]
            .iter()
            .filter_map(find)
            .find_map(|image| resolve(&base, image))
            .or_else(|| link("link[rel=image_src]")),
        icon_url: link(r#"link[rel~="apple-touch-icon" i], link[rel~="apple-touch-icon-precomposed" i]"#)
            .or_else(|| link(r#"link[rel~="icon" i]"#)),
        site_color: metas
            .iter()
            .filter(|(key, _)| key == "theme-color" || key == "msapplication-tilecolor")
            .filter_map(|(_, content)| parse_css_color(content))
            .find(|color| is_colorful(*color)),
    };
    (meta, candidates(&doc, &base))
}

fn resolve(base: &Url, link: &str) -> Option<String> {
    let url = base.join(link.trim()).ok()?;
    url.scheme().starts_with("http").then(|| url.into())
}

/// サムネイルに使えそうな本文の画像を、ページに出てくる順に返す
fn candidates(doc: &Html, base: &Url) -> Vec<Candidate> {
    let img = selector("img");
    let parts = selector("article, main, [role=main]");
    let content = doc.select(&parts).find(|part| part.select(&img).next().is_some());
    let mut seen = HashSet::new();
    content
        .unwrap_or_else(|| doc.root_element())
        .select(&img)
        .filter(|img| !is_beside(img) && !is_decoration(img))
        .filter_map(|img| {
            let number = |name| img.attr(name).and_then(|v| v.trim_end_matches("px").parse::<u32>().ok());
            Some(Candidate { url: picture_url(&img, base)?, size: number("width").zip(number("height")) })
        })
        .filter(|c| c.size.is_none_or(is_cover_size) && seen.insert(c.url.clone()))
        .collect()
}

/// メニューや広告の欄にある
fn is_beside(img: &ElementRef) -> bool {
    let mut around = img.ancestors().filter_map(ElementRef::wrap);
    around.any(|e| matches!(e.value().name(), "nav" | "footer" | "aside" | "noscript"))
}

/// 名前から、飾りやアイコンだと分かる
fn is_decoration(img: &ElementRef) -> bool {
    let is_decorative = |word: &str| {
        matches!(
            word.strip_suffix('s').unwrap_or(word),
            "logo"
                | "icon"
                | "avatar"
                | "sprite"
                | "banner"
                | "ad"
                | "pixel"
                | "spacer"
                | "blank"
                | "emoji"
                | "badge"
                | "button"
                | "btn"
                | "author"
                | "profile"
                | "loading"
                | "placeholder"
        ) || word.starts_with("advert")
    };
    ["class", "id", "src", "data-src", "alt"]
        .into_iter()
        .filter_map(|name| img.attr(name))
        .any(|text| text.to_lowercase().split(|c: char| !c.is_ascii_lowercase()).any(is_decorative))
}

/// あとから読み込む作りのページでは、src に仮の画像が入っている
fn picture_url(img: &ElementRef, base: &Url) -> Option<String> {
    static NOT_PHOTO: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)\.(svg|gif)(\?|$)").unwrap());
    ["data-src", "data-original", "data-lazy-src", "src"]
        .into_iter()
        .filter_map(|name| resolve(base, img.attr(name)?))
        .find(|url| !NOT_PHOTO.is_match(url))
}

/// 小さな飾りや、細長い広告・見出し画像を除く
fn is_cover_size((w, h): (u32, u32)) -> bool {
    w >= 200 && h >= 120 && (0.45..=2.6).contains(&(w as f32 / h as f32))
}

fn argb(r: u32, g: u32, b: u32) -> i32 {
    ((0xFF << 24) | (r.min(255) << 16) | (g.min(255) << 8) | b.min(255)) as i32
}

fn parse_css_color(text: &str) -> Option<i32> {
    static RGB: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"rgba?\(\s*([0-9]{1,3})[\s,]+([0-9]{1,3})[\s,]+([0-9]{1,3})").unwrap());
    let value = text.trim().to_lowercase();
    let hex = value.strip_prefix('#').unwrap_or(&value);
    if !hex.is_empty() && hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        let rgb = match hex.len() {
            3 | 4 => hex[..3].chars().flat_map(|c| [c, c]).collect(),
            6 | 8 => hex[..6].to_owned(),
            _ => return None,
        };
        return Some((0xFF00_0000 | u32::from_str_radix(&rgb, 16).ok()?) as i32);
    }
    let found = RGB.captures(&value)?;
    let part = |i: usize| found[i].parse().unwrap_or(0);
    Some(argb(part(1), part(2), part(3)))
}

fn channels(argb: i32) -> [f32; 3] {
    [16, 8, 0].map(|shift| ((argb >> shift) & 0xFF) as f32)
}

/// 色相(0〜360)・彩度・明度(どちらも0〜1)
fn hsl(argb: i32) -> (f32, f32, f32) {
    let [r, g, b] = channels(argb).map(|c| c / 255.0);
    let (max, min) = (r.max(g).max(b), r.min(g).min(b));
    let (d, l) = (max - min, (max + min) / 2.0);
    if d == 0.0 {
        return (0.0, 0.0, l);
    }
    let hue = if max == r {
        (g - b) / d
    } else if max == g {
        (b - r) / d + 2.0
    } else {
        (r - g) / d + 4.0
    };
    ((hue * 60.0 + 360.0) % 360.0, d / (1.0 - (2.0 * l - 1.0).abs()), l)
}

/// 白・黒・灰色ではなく、そのサイトらしさが出る色か
fn is_colorful(argb: i32) -> bool {
    let (_, saturation, lightness) = hsl(argb);
    saturation >= 0.15 && (0.1..=0.88).contains(&lightness)
}

/// アイコンでいちばん目立つ色
fn dominant_color(pixels: &[i32]) -> Option<i32> {
    const HUES: usize = 18;
    let mut weight = [0f32; HUES];
    let mut sum = [[0f32; 3]; HUES];
    let (mut visible, mut colorful) = (0, 0);
    for &pixel in pixels.iter().filter(|p| (**p as u32) >> 24 >= 128) {
        visible += 1;
        if !is_colorful(pixel) {
            continue;
        }
        colorful += 1;
        let (hue, saturation, _) = hsl(pixel);
        let bin = ((hue / 360.0 * HUES as f32) as usize).min(HUES - 1);
        weight[bin] += saturation;
        for (sum, channel) in sum[bin].iter_mut().zip(channels(pixel)) {
            *sum += saturation * channel;
        }
    }
    if colorful == 0 || (colorful as f32) < visible as f32 * 0.04 {
        return None;
    }
    let top = (0..HUES).max_by(|a, b| weight[*a].total_cmp(&weight[*b]))?;
    let [r, g, b] = sum[top].map(|s| (s / weight[top]).round() as u32);
    Some(argb(r, g, b))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn page(html: &str) -> (Meta, Vec<Candidate>) {
        read(html, &Url::parse("https://example.com/post/1").unwrap())
    }

    #[test]
    fn reads_open_graph() {
        let (meta, _) = page(
            r#"<html><head><title>t</title>
            <meta property="og:title" content="見出し &amp; 題"><meta property="OG:image" content="/img/a.png">
            <meta name="description" content=" 説明 "><link rel="shortcut icon" href="/favicon.ico">
            <link rel="icon" href="/icon.svg"></head></html>"#,
        );
        assert_eq!(meta.title, "見出し & 題");
        assert_eq!(meta.description, "説明");
        assert_eq!(meta.image_url.unwrap(), "https://example.com/img/a.png");
        assert_eq!(meta.icon_url.unwrap(), "https://example.com/favicon.ico");
    }

    #[test]
    fn falls_back_to_plain_tags() {
        let (meta, _) =
            page("<base href='/b/'><title>\n 題名 \n の続き</title><link rel='apple-touch-icon' href='i.png'>");
        assert_eq!(meta.title, "題名 の続き");
        assert_eq!(meta.image_url, None);
        assert_eq!(meta.icon_url.unwrap(), "https://example.com/b/i.png");
    }

    #[test]
    fn skips_decorations_and_ads() {
        let (_, found) = page(
            r#"<nav><img src="/menu.png" width="400" height="300"></nav>
            <article><img src="/logo.png"><img src="/img/ads/1.png" width="300" height="250">
            <img src="/thin.png" width="728" height="90"><img src="data:image/gif;base64,AA" data-src="/photo.jpg">
            <img src="/uploads/second.jpg" width="800" height="600"></article><aside><img src="/other.jpg"></aside>"#,
        );
        let urls: Vec<_> = found.iter().map(|c| c.url.as_str()).collect();
        assert_eq!(urls, ["https://example.com/photo.jpg", "https://example.com/uploads/second.jpg"]);
    }

    #[test]
    fn ignores_colorless_theme_color() {
        let theme = |content: &str| page(&format!(r#"<meta name="theme-color" content="{content}">"#)).0.site_color;
        assert_eq!(theme("#41C9B4"), Some(0xFF41C9B4u32 as i32));
        assert_eq!(theme("#fff"), None);
        assert_eq!(theme("var(--x)"), None);
        assert_eq!(parse_css_color("#369"), Some(0xFF336699u32 as i32));
        assert_eq!(parse_css_color("rgb(10, 20, 30)"), Some(0xFF0A141Eu32 as i32));
    }

    #[test]
    fn dominant_color_ignores_white_and_transparent() {
        let blue = 0xFF2060C0u32 as i32;
        let pixels: Vec<i32> =
            (0..100).map(|i| [-1, 0x00FF0000, blue][usize::from(i >= 70) + usize::from(i >= 90)]).collect();
        assert_eq!(dominant_color(&pixels), Some(blue));
        let gray: Vec<i32> = (0..100).map(|i| if i % 2 == 0 { -1 } else { 0xFF000000u32 as i32 }).collect();
        assert_eq!(dominant_color(&gray), None);
    }
}
