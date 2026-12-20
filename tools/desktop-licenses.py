"""デスクトップ版に入るライブラリのライセンス文を集めて、desktop/src/licenses.txt に書く。設定の「ライセンス」で開く。

ライブラリを足したり版を上げたりしたら、desktop/ の npm install と cargo build のあとで実行する:
    python tools/desktop-licenses.py
同じ文のライセンスはまとめ、どのライブラリのものかを上に並べる。
"""

import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DESKTOP = ROOT / "desktop"
OUT = DESKTOP / "src" / "licenses.txt"
TARGET = "x86_64-pc-windows-msvc"
# 画面側に入る（vite がまとめる）もの。svelte の実行部分は clsx と esm-env を使う
WEB = ["svelte", "clsx", "esm-env", "@mozilla/readability", "@tauri-apps/api",
       "@tauri-apps/plugin-clipboard-manager", "@tauri-apps/plugin-opener"]
SHARED_TEXT = {"MPL-2.0", "BSL-1.0", "Apache-2.0"}
NAMES = re.compile(r"^(licen[cs]e|copying|notice|unlicense)", re.I)


def license_files(folder: Path, expression: str) -> list[Path]:
    """ライセンスの文。いくつかから選べるときは MIT（なければ最初のもの）の文を使う"""
    found = sorted(p for p in folder.iterdir() if p.is_file() and NAMES.match(p.name))
    if len(found) <= 1:
        return found
    choices = [c.strip("() ") for c in re.split(r"\bOR\b|/", expression)] if " AND " not in expression else []
    if choices and "MIT" in [c.split()[0] for c in choices]:
        mit = [p for p in found if "mit" in p.name.lower()]
        notices = [p for p in found if "notice" in p.name.lower()]
        if mit:
            return mit + notices
    return found


def crates() -> list[tuple[str, str, str, list[Path], str]]:
    meta = json.loads(subprocess.run(
        ["cargo", "metadata", "--format-version", "1", "--filter-platform", TARGET],
        cwd=DESKTOP / "src-tauri", capture_output=True, check=True).stdout)
    packages = {p["id"]: p for p in meta["packages"]}
    nodes = {n["id"]: n for n in meta["resolve"]["nodes"]}
    root = meta["resolve"]["root"]
    # アプリに入るものだけ。ビルドの道具（build）と試験用（dev）は外す
    seen, todo = set(), [root]
    while todo:
        for dep in nodes[todo.pop()]["deps"]:
            if any(k["kind"] is None for k in dep["dep_kinds"]) and dep["pkg"] not in seen:
                seen.add(dep["pkg"])
                todo.append(dep["pkg"])
    out = []
    for pid in seen:
        p = packages[pid]
        folder = Path(p["manifest_path"]).parent
        expression = p.get("license") or ""
        files = [folder / p["license_file"]] if p.get("license_file") else license_files(folder, expression)
        out.append((p["name"], p["version"], expression or "（ファイルを参照）", files, p.get("repository") or ""))
    return out


def web() -> list[tuple[str, str, str, list[Path], str]]:
    out = []
    for name in WEB:
        folder = DESKTOP / "node_modules" / name
        p = json.loads((folder / "package.json").read_text(encoding="utf-8"))
        repo = p.get("repository")
        repo = repo.get("url", "") if isinstance(repo, dict) else (repo or "")
        out.append((p["name"], p["version"], p.get("license", ""), license_files(folder, p.get("license", "")), repo))
    return out


def main() -> None:
    groups: dict[str, list[str]] = {}
    missing = []
    for name, version, expression, files, repo in sorted(crates() + web(), key=lambda x: (x[0].lower(), x[1])):
        label = f"{name} {version}（{expression}）"
        if not files:
            missing.append(label + (f" {repo}" if repo else ""))
            continue
        text = "\n\n".join(f.read_text(encoding="utf-8", errors="replace").replace("\r\n", "\n").strip() for f in files)
        groups.setdefault(text, []).append(label)

    # 文に著作権者の名前が入らないライセンスなら、同じライセンスのほかのライブラリの文を使う
    for label in list(missing):
        expression = label[label.index("（") + 1:label.index("）")]
        if expression in SHARED_TEXT:
            same = next((g for g in groups.values() if all(l.endswith(f"（{expression}）") for l in g)), None)
            if same is not None:
                same.append(label.split(" http")[0])
                missing.remove(label)

    lines = ["Shiori デスクトップ版が使っているライブラリと、そのライセンス", ""]
    for text, labels in sorted(groups.items(), key=lambda g: (-len(g[1]), g[1][0])):
        lines += ["=" * 60, *labels, "-" * 60, text, ""]
    if missing:
        lines += ["=" * 60, "次のものは、ライセンスの文を同梱していません。名前のライセンスに従います。", *missing, ""]
    OUT.parent.mkdir(exist_ok=True)
    OUT.write_text("\n".join(lines), encoding="utf-8", newline="\n")
    print(f"{OUT.relative_to(ROOT)}: {sum(map(len, groups.values()))} 件、文 {len(groups)} 種類、文なし {len(missing)} 件、"
          f"{OUT.stat().st_size // 1024} KB", file=sys.stderr)


if __name__ == "__main__":
    main()
