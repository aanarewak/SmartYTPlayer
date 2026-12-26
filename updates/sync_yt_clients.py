import json
import re
import sys
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

MODULE_JSON = Path("updates/module_version.json")
YT_HOME_URL = "https://www.youtube.com/?hl=id&gl=ID"
YTDLP_BASE_URL = "https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_base.py"
UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)


def fetch_text(url: str, timeout: int = 25) -> str:
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept-Language": "en-US,en;q=0.9"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read().decode("utf-8", errors="ignore")


def extract_client_block(source: str, client_key: str) -> str:
    m = re.search(rf"['\"]{re.escape(client_key)}['\"]\s*:\s*\{{", source)
    if not m:
        return ""
    start = m.end() - 1
    depth = 0
    in_quote = None
    escaped = False
    in_comment = False
    for i in range(start, len(source)):
        ch = source[i]
        if in_comment:
            if ch == "\n":
                in_comment = False
            continue
        if in_quote:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == in_quote:
                in_quote = None
            continue
        if ch == "#":
            in_comment = True
        elif ch in ("'", '"'):
            in_quote = ch
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return source[start : i + 1]
    return ""


def extract_field(block: str, field: str, value_pattern: str) -> str:
    if not block:
        return ""
    m = re.search(rf"['\"]{re.escape(field)}['\"]\s*:\s*['\"]({value_pattern})['\"]", block)
    return m.group(1).strip() if m else ""


def parse_ver_tuple(ver: str):
    parts = re.findall(r"\d+", ver or "")
    return tuple(int(p) for p in parts) if parts else (0,)


def main() -> int:
    if not MODULE_JSON.exists():
        print(f"[ERR] {MODULE_JSON} tidak ditemukan")
        return 1

    data = json.loads(MODULE_JSON.read_text(encoding="utf-8"))
    cfg = data.setdefault("config", {})
    changes = []

    def apply(key: str, new_val: str, only_if_newer: bool = False):
        if not new_val:
            return
        old_val = str(cfg.get(key, ""))
        if old_val == new_val:
            return
        if only_if_newer and parse_ver_tuple(new_val) <= parse_ver_tuple(old_val):
            print(f"[KEEP] {key}: {old_val} >= {new_val}")
            return
        cfg[key] = new_val
        changes.append(f"{key}: `{old_val}` -> `{new_val}`")
        print(f"[UPD] {key}: {old_val} -> {new_val}")

    # 1. Sumber resmi YouTube (web_version)
    web_ver = ""
    try:
        html = fetch_text(YT_HOME_URL)
        m = re.search(r'"INNERTUBE_CLIENT_VERSION"\s*:\s*"(2\.\d{8}\.\d+\.\d+)"', html)
        if m:
            web_ver = m.group(1)
            apply("web_version", web_ver, only_if_newer=True)
        else:
            print("[WARN] INNERTUBE_CLIENT_VERSION tidak ditemukan di HTML YouTube")
    except Exception as e:
        print(f"[WARN] Gagal fetch YouTube resmi: {e}")

    # 2. Sumber open-source yt-dlp/yt-dlp (parameter client InnerTube)
    try:
        ytdlp_src = fetch_text(YTDLP_BASE_URL)
        if not web_ver:
            web_blk = extract_client_block(ytdlp_src, "web")
            apply("web_version", extract_field(web_blk, "clientVersion", r"2\.\d{8}\.\d+\.\d+"), only_if_newer=True)

        vr_blk = extract_client_block(ytdlp_src, "android_vr")
        apply("android_vr_version", extract_field(vr_blk, "clientVersion", r"\d+\.\d+(?:\.\d+)*"))

        ios_blk = extract_client_block(ytdlp_src, "ios")
        apply("ios_version", extract_field(ios_blk, "clientVersion", r"\d+\.\d+(?:\.\d+)*"))
        apply("ios_os_version", extract_field(ios_blk, "osVersion", r"\d+(?:\.\d+)+[A-Za-z0-9.]*"))

        and_blk = extract_client_block(ytdlp_src, "android")
        apply("android_version", extract_field(and_blk, "clientVersion", r"\d+\.\d+(?:\.\d+)*"))

        vos_blk = extract_client_block(ytdlp_src, "visionos")
        if vos_blk:
            apply("visionos_client_ver", extract_field(vos_blk, "clientVersion", r"\d+(?:\.\d+)+"))
            apply("visionos_os_ver", extract_field(vos_blk, "osVersion", r"\d+(?:\.\d+)*"))
            apply("visionos_device_model", extract_field(vos_blk, "deviceModel", r"[A-Za-z0-9,._-]+"))
        else:
            print("[INFO] Blok visionos tidak ada di _base.py (nilai saat ini dipertahankan)")
    except Exception as e:
        print(f"[WARN] Gagal fetch yt-dlp upstream: {e}")

    if changes:
        data["config_version"] = int(data.get("config_version", 0)) + 1
        data["config_updated_at"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        MODULE_JSON.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
        print(f"[OK] module_version.json naik ke config_version={data['config_version']}")
    else:
        print("[OK] Tidak ada perubahan versi client dari upstream.")

    return 0


if __name__ == "__main__":
    sys.exit(main())