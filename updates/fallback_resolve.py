#!/usr/bin/env python3
import json
import re
import subprocess
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, urlparse

VIDEO_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
PORT = 8787

def pick_streams(info):
    is_live = bool(info.get("is_live"))
    duration = int(info.get("duration") or 0)
    is_short = (not is_live) and (0 < duration <= 62)

    hls_url = info.get("manifest_url") or ""
    if hls_url and ".m3u8" not in hls_url.lower():
        hls_url = ""

    formats = info.get("formats") or []
    best_muxed = (0, "")
    best_video = (-1, "")
    best_audio = (-1, "")

    for f in formats:
        url = f.get("url") or ""
        if not url:
            continue
        ext = (f.get("ext") or "").lower()
        vcodec = f.get("vcodec") or "none"
        acodec = f.get("acodec") or "none"
        height = int(f.get("height") or 0)
        tbr = float(f.get("tbr") or f.get("abr") or 0)

        if is_live and not hls_url and "m3u8" in (f.get("protocol") or "").lower():
            hls_url = url

        if vcodec != "none" and acodec != "none":
            score = height * 100 + (50 if ext == "mp4" else 0)
            if height <= 1080 and score > best_muxed[0]:
                best_muxed = (score, url)
        elif vcodec != "none" and acodec == "none":
            if height > 1080:
                continue
            codec_bonus = 500000 if ("avc1" in vcodec.lower() and ext == "mp4") else (100000 if ext == "mp4" else 0)
            score = codec_bonus + height * 100 + int(tbr)
            if score > best_video[0]:
                best_video = (score, url)
        elif vcodec == "none" and acodec != "none":
            codec_bonus = 100000 if ("mp4a" in acodec.lower() or ext == "m4a") else 0
            score = codec_bonus + int(tbr)
            if score > best_audio[0]:
                best_audio = (score, url)

    video_url = best_video[1]
    audio_url = best_audio[1]
    muxed_url = best_muxed[1]

    if is_live and hls_url:
        return hls_url, "", "", muxed_url, is_live, is_short
    if video_url and audio_url:
        return "", video_url, audio_url, muxed_url, is_live, is_short
    return hls_url, muxed_url, "", "", is_live, is_short

class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path not in ("/resolve", "/"):
            self._send_json(404, {"error": "not found"})
            return

        params = parse_qs(parsed.query)
        vid = (params.get("id") or [""])[0].strip()
        if not VIDEO_ID_RE.match(vid):
            self._send_json(400, {"error": "invalid video id"})
            return

        try:
            proc = subprocess.run(
                ["yt-dlp", "--no-warnings", "--no-playlist", "-J", f"https://www.youtube.com/watch?v={vid}"],
                capture_output=True,
                text=True,
                timeout=30,
                check=True,
            )
            info = json.loads(proc.stdout)
            hls_url, video_url, audio_url, muxed_url, is_live, is_short = pick_streams(info)
            payload = {
                "title": info.get("title") or "SmartYT Lite",
                "author": info.get("uploader") or info.get("channel") or "",
                "hls_url": hls_url,
                "video_url": video_url,
                "audio_url": audio_url,
                "muxed_url": muxed_url,
                "is_live": is_live,
                "is_short": is_short,
            }
            self._send_json(200, payload)
        except Exception as exc:
            self._send_json(502, {"error": str(exc)})

    def _send_json(self, code, data):
        body = json.dumps(data).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        return

if __name__ == "__main__":
    print(f"SmartYT fallback API aktif di http://0.0.0.0:{PORT}/resolve?id=VIDEO_ID")
    HTTPServer(("0.0.0.0", PORT), Handler).serve_forever()