// リリース版で、後ろに黒い画面を出さない
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

fn main() {
    shiori_lib::run()
}
