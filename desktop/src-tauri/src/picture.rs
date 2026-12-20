//! 画像の中身を読む。

use image::codecs::jpeg::JpegEncoder;
use image::codecs::webp::WebPEncoder;
use image::imageops::FilterType;
use image::metadata::Orientation;
use image::{DynamicImage, ImageDecoder, ImageReader};
use std::io::Cursor;

const JPEG_QUALITY: u8 = 85;

fn decoder(bytes: &[u8]) -> Option<impl ImageDecoder + '_> {
    ImageReader::new(Cursor::new(bytes)).with_guessed_format().ok()?.into_decoder().ok()
}

/// 幅と高さ。写真は、カメラの向きを直したあとの大きさ。先頭の一部だけでも分かる形式が多い
pub fn size(bytes: &[u8]) -> Option<(u32, u32)> {
    let readable = || {
        let mut decoder = decoder(bytes)?;
        let (w, h) = decoder.dimensions();
        use Orientation::{Rotate90, Rotate90FlipH, Rotate270, Rotate270FlipH};
        let turned = matches!(decoder.orientation(), Ok(Rotate90 | Rotate270 | Rotate90FlipH | Rotate270FlipH));
        Some(if turned { (h, w) } else { (w, h) })
    };
    // 中身までは読めない形式（AVIFなど）でも、大きさだけは分かる
    let only_size = || imagesize::blob_size(bytes).ok().map(|s| (s.width as u32, s.height as u32));
    readable().or_else(only_size).filter(|(w, h)| *w > 0 && *h > 0)
}

/// 小さく縮めた絵の画素（ARGB）
pub fn pixels(bytes: &[u8]) -> Option<Vec<i32>> {
    let picture = image::load_from_memory(bytes).ok()?;
    let small = if picture.width().max(picture.height()) > 48 { picture.thumbnail(48, 48) } else { picture }.to_rgba8();
    Some(small.pixels().map(|p| i32::from_be_bytes([p[3], p[0], p[1], p[2]])).collect())
}

/// 幅を `max_width` 以下に縮めて、軽い形式で保存し直す。できなければ None
pub fn shrink(bytes: &[u8], max_width: u32) -> Option<Vec<u8>> {
    if is_animated(bytes) {
        return None;
    }
    let mut decoder = decoder(bytes)?;
    let orientation = decoder.orientation().ok()?;
    let mut picture = DynamicImage::from_decoder(decoder).ok()?;
    picture.apply_orientation(orientation);
    if picture.width() > max_width {
        let height = (u64::from(picture.height()) * u64::from(max_width) / u64::from(picture.width())).max(1);
        picture = picture.resize_exact(max_width, height as u32, FilterType::CatmullRom);
    }
    let mut out = Vec::new();
    if picture.color().has_alpha() && picture.to_rgba8().pixels().any(|p| p[3] < 255) {
        picture.to_rgba8().write_with_encoder(WebPEncoder::new_lossless(&mut out)).ok()?;
    } else {
        picture.to_rgb8().write_with_encoder(JpegEncoder::new_with_quality(&mut out, JPEG_QUALITY)).ok()?;
    }
    Some(out)
}

/// 縮めると止まってしまう、動く画像
fn is_animated(bytes: &[u8]) -> bool {
    let head = &bytes[..bytes.len().min(256)];
    let has = |mark: &[u8]| head.windows(mark.len()).any(|w| w == mark);
    bytes.starts_with(b"GIF")
        || (bytes.starts_with(b"RIFF") && has(b"ANIM"))
        || (bytes.starts_with(b"\x89PNG") && has(b"acTL"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::{ImageFormat, Rgba, RgbaImage};

    fn encoded(width: u32, height: u32, color: [u8; 4], format: ImageFormat) -> Vec<u8> {
        let picture = DynamicImage::from(RgbaImage::from_pixel(width, height, Rgba(color)));
        let picture = if format == ImageFormat::Jpeg { picture.to_rgb8().into() } else { picture };
        let mut out = Cursor::new(Vec::new());
        picture.write_to(&mut out, format).unwrap();
        out.into_inner()
    }

    #[test]
    fn knows_the_size_from_the_beginning() {
        for format in [ImageFormat::Png, ImageFormat::Jpeg, ImageFormat::WebP, ImageFormat::Gif] {
            assert_eq!(size(&encoded(640, 400, [200, 0, 0, 255], format)), Some((640, 400)), "{format:?}");
        }
        let jpeg = encoded(2000, 1000, [1, 2, 3, 255], ImageFormat::Jpeg);
        assert_eq!(size(&jpeg[..700]), Some((2000, 1000)));
        assert_eq!(size(b"<html>"), None);
    }

    #[test]
    fn reads_pixels() {
        let pixels = pixels(&encoded(32, 32, [0x1D, 0x9B, 0xF0, 255], ImageFormat::Png)).unwrap();
        assert!(pixels.iter().all(|p| *p == 0xFF1D9BF0u32 as i32));
    }

    #[test]
    fn shrinks_but_keeps_transparency_and_motion() {
        let small = shrink(&encoded(3200, 1000, [9, 9, 9, 255], ImageFormat::Png), 1600).unwrap();
        assert_eq!((size(&small), image::guess_format(&small).unwrap()), (Some((1600, 500)), ImageFormat::Jpeg));
        let clear = shrink(&encoded(1700, 100, [9, 9, 9, 100], ImageFormat::Png), 1600).unwrap();
        assert_eq!(image::load_from_memory(&clear).unwrap().to_rgba8().get_pixel(5, 5)[3], 100);
        assert!(shrink(&encoded(10, 10, [0, 0, 0, 255], ImageFormat::Gif), 1600).is_none());
    }
}
