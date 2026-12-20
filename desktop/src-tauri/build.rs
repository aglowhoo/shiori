use std::path::Path;

/// Google Cloudに登録した、デスクトップ用のクライアント。公開する場所には置かないので、ないこともある
const CLIENT: &str = "../../tools/drive-check/client_desktop.json";

fn main() {
    // ないときは空にする。その版は、Googleにログインできない
    let client = std::fs::read_to_string(CLIENT).unwrap_or_default();
    let out = Path::new(&std::env::var("OUT_DIR").unwrap()).join("google-client.json");
    std::fs::write(out, client).unwrap();
    println!("cargo:rerun-if-changed={CLIENT}");
    tauri_build::build()
}
