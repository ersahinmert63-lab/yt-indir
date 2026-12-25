#!/usr/bin/env python3
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import unquote, urlparse

IS_MAC = sys.platform == "darwin"
IS_WIN = sys.platform == "win32"
IS_FROZEN = getattr(sys, "frozen", False)

BASE_DIR = Path(__file__).resolve().parent
STATIC_DIR = (Path(getattr(sys, "_MEIPASS", BASE_DIR)) / "static") if IS_FROZEN else (BASE_DIR / "static")


def _default_data_dir():
    env_dir = os.environ.get("YT_INDIR_DATA_DIR", "").strip()
    if env_dir:
        d = Path(env_dir)
    elif IS_FROZEN:
        if IS_MAC:
            d = Path.home() / "Library" / "Application Support" / "YT Indir"
        elif IS_WIN:
            base = os.environ.get("APPDATA") or str(Path.home() / "AppData" / "Roaming")
            d = Path(base) / "YT Indir"
        else:
            d = Path.home() / ".local" / "share" / "yt-indir"
    else:
        return BASE_DIR
    try:
        d.mkdir(parents=True, exist_ok=True)
    except OSError:
        return BASE_DIR
    return d


DATA_DIR = _default_data_dir()
HISTORY_FILE = DATA_DIR / "history.json"


def _candidate_bin_dirs():
    dirs = []
    env_bin = os.environ.get("YT_INDIR_BIN_DIR", "").strip()
    if env_bin:
        dirs.append(Path(env_bin))
    if IS_FROZEN:
        meipass = getattr(sys, "_MEIPASS", None)
        if meipass:
            dirs.append(Path(meipass) / "bin")
        dirs.append(Path(sys.executable).resolve().parent / "bin")
    dirs.append(BASE_DIR / "bin")
    return [d for d in dirs if d.is_dir()]


BIN_DIRS = _candidate_bin_dirs()


def _find_bin(name, fallbacks=()):
    exe_name = f"{name}.exe" if IS_WIN and not name.lower().endswith(".exe") else name
    for d in BIN_DIRS:
        candidate = d / exe_name
        if candidate.is_file():
            return str(candidate)
    found = shutil.which(exe_name) or shutil.which(name)
    if found:
        return found
    for fb in fallbacks:
        expanded = os.path.expanduser(fb)
        if os.path.isfile(expanded):
            return expanded
    return exe_name


YTDLP = _find_bin(
    "yt-dlp",
    fallbacks=("~/.local/bin/yt-dlp", "/opt/homebrew/bin/yt-dlp", "/usr/local/bin/yt-dlp"),
)
FFMPEG = _find_bin(
    "ffmpeg",
    fallbacks=("/opt/homebrew/bin/ffmpeg", "/usr/local/bin/ffmpeg"),
)
FFPROBE = _find_bin(
    "ffprobe",
    fallbacks=("/opt/homebrew/bin/ffprobe", "/usr/local/bin/ffprobe"),
)
ADB = _find_bin(
    "adb",
    fallbacks=("~/Library/Android/sdk/platform-tools/adb", "/opt/homebrew/bin/adb"),
)
DOWNLOAD_DIR = Path.home() / "Downloads"
PORT = 8765

_path_parts = [str(d) for d in BIN_DIRS]
if not IS_WIN:
    _path_parts += [os.path.expanduser("~/.local/bin"), "/opt/homebrew/bin", "/usr/local/bin"]
_path_parts.append(os.environ.get("PATH", ""))

ENV = {
    **os.environ,
    "PATH": os.pathsep.join(p for p in _path_parts if p),
    "HOME": str(Path.home()),
    "PYTHONUTF8": "1",
}


def _subproc_kwargs():
    if IS_WIN:
        return {"creationflags": getattr(subprocess, "CREATE_NO_WINDOW", 0)}
    return {}

JOBS = {}
JOB_LOCK = threading.Lock()
JOB_ID = [0]
HISTORY_LOCK = threading.Lock()
MAX_HISTORY = 60

FORMATS = {
    "mp4": {
        "label": "MP4 Video · Mac & Telefon Uyumlu (Önerilen)",
        "desc": "H.264 + AAC · Mac QuickTime, Finder ve tüm telefonlarda doğrudan açılır",
        "is_audio": False,
        "mac_native": True,
        "compat": "Mac QuickTime · iPhone · Android",
        "embed_thumb": True,
        "args": [
            "-f",
            "bv*[height<={q}][vcodec^=avc1]+ba[acodec^=mp4a]/bv*[height<={q}][vcodec^=hvc1]+ba[acodec^=mp4a]/bv*[height<={q}][vcodec^=hev1]+ba[acodec^=mp4a]/bv*[height<={q}]+ba/b[height<={q}]/b",
            "-S",
            "vcodec:h264,acodec:aac,ext:mp4:m4a",
            "--merge-output-format",
            "mp4",
        ],
    },
    "mkv": {
        "label": "MKV Video (Mac'te VLC / IINA gerekir)",
        "desc": "Çoklu akış ve altyazı kapsayıcı · Mac QuickTime açmaz, VLC veya IINA gerekir",
        "is_audio": False,
        "mac_native": False,
        "compat": "VLC / IINA (QuickTime açmaz)",
        "embed_thumb": True,
        "args": ["-f", "bv*[height<={q}]+ba/b[height<={q}]/b", "--merge-output-format", "mkv"],
    },
    "webm": {
        "label": "WEBM Video (VLC / Tarayıcı)",
        "desc": "VP9/AV1 hafif web videosu · Mac QuickTime açmaz, VLC/IINA veya tarayıcı gerekir",
        "is_audio": False,
        "mac_native": False,
        "compat": "VLC / Tarayıcı (QuickTime açmaz)",
        "embed_thumb": False,
        "args": ["-f", "bv*[height<={q}]+ba/b[height<={q}]/b", "--merge-output-format", "webm"],
    },
    "mp3": {
        "label": "MP3 Ses · Mac & Her Cihaz Uyumlu",
        "desc": "Evrensel ses formatı · VBR V0 (~245 kbps), Mac ve her cihazda açılır",
        "is_audio": True,
        "mac_native": True,
        "compat": "Mac QuickTime · Müzik · Tüm cihazlar",
        "embed_thumb": True,
        "args": ["-x", "--audio-format", "mp3", "--audio-quality", "0"],
    },
    "m4a": {
        "label": "M4A Ses · Mac & Apple Uyumlu (Önerilen)",
        "desc": "Verimli AAC ses · Mac, iPhone ve Android için doğal yüksek kalite",
        "is_audio": True,
        "mac_native": True,
        "compat": "Mac QuickTime · Apple Müzik · Android",
        "embed_thumb": True,
        "args": ["-x", "--audio-format", "m4a", "--audio-quality", "0"],
    },
    "opus": {
        "label": "OPUS Ses (Mac'te VLC / IINA gerekir)",
        "desc": "En küçük boyutta yüksek ses kalitesi (~130 kbps) · Mac QuickTime açmaz",
        "is_audio": True,
        "mac_native": False,
        "compat": "VLC / IINA (QuickTime açmaz)",
        "embed_thumb": True,
        "args": ["-x", "--audio-format", "opus", "--audio-quality", "0"],
    },
    "wav": {
        "label": "WAV Ses · Mac Uyumlu (Kayıpsız)",
        "desc": "Sıkıştırmasız PCM ses · Mac'te doğrudan açılır, dosya boyutu büyüktür",
        "is_audio": True,
        "mac_native": True,
        "compat": "Mac QuickTime · Kurgu / Stüdyo",
        "embed_thumb": False,
        "args": ["-x", "--audio-format", "wav"],
    },
}

QUALITIES = {
    "best": "En iyi / 4K",
    "2160": "4K (2160p)",
    "1080": "1080p",
    "720": "720p",
    "480": "480p",
    "360": "360p",
}

SUB_LANGS = {
    "off": "",
    "tr": "tr",
    "tr_en": "tr,en",
}

SPONSORBLOCK_REMOVE = "sponsor,selfpromo,interaction,preview,filler"
SPONSORBLOCK_MARK = "intro,outro"
MEDIA_EXTS = (".mp4", ".mp3", ".mkv", ".webm", ".m4a", ".opus", ".wav", ".srt", ".vtt")

PLATFORM_MAP = {
    "youtube.com": "YouTube",
    "youtu.be": "YouTube",
    "youtube-nocookie.com": "YouTube",
    "instagram.com": "Instagram",
    "x.com": "X",
    "twitter.com": "X",
    "t.co": "X",
    "tiktok.com": "TikTok",
    "facebook.com": "Facebook",
    "fb.watch": "Facebook",
    "reddit.com": "Reddit",
    "vimeo.com": "Vimeo",
    "twitch.tv": "Twitch",
    "dailymotion.com": "Dailymotion",
}

MIME_MAP = {
    ".html": "text/html; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".js": "application/javascript; charset=utf-8",
    ".svg": "image/svg+xml",
    ".png": "image/png",
}

CLIP_TIME_RE = re.compile(r"^\d{1,3}(?::[0-5]?\d){0,2}$")


def platform_folder(url):
    host = urlparse(url).netloc.lower()
    if host.startswith("www."):
        host = host[4:]
    for domain, name in PLATFORM_MAP.items():
        if host == domain or host.endswith("." + domain):
            return name
    return "Diger"


def is_valid_url(url):
    if not isinstance(url, str):
        return False
    u = url.strip()
    if not u.startswith(("http://", "https://")):
        return False
    parsed = urlparse(u)
    return bool(parsed.netloc)


def sanitize_clip_time(val):
    if not isinstance(val, str):
        return ""
    s = val.strip()
    if not s:
        return ""
    if not CLIP_TIME_RE.match(s):
        return ""
    return s


def format_duration(seconds):
    if seconds is None:
        return ""
    try:
        total = int(float(seconds))
    except (TypeError, ValueError):
        return ""
    if total < 0:
        return ""
    h, rem = divmod(total, 3600)
    m, s = divmod(rem, 60)
    if h > 0:
        return f"{h}:{m:02d}:{s:02d}"
    return f"{m:02d}:{s:02d}"


def load_history():
    with HISTORY_LOCK:
        if not HISTORY_FILE.exists():
            return []
        try:
            data = json.loads(HISTORY_FILE.read_text(encoding="utf-8"))
            return data if isinstance(data, list) else []
        except Exception:
            return []


def save_history(items):
    with HISTORY_LOCK:
        try:
            HISTORY_FILE.write_text(
                json.dumps(items[:MAX_HISTORY], ensure_ascii=False, indent=2),
                encoding="utf-8",
            )
        except Exception:
            pass


def append_history(job):
    size = 0
    paths = list(job.get("paths") or [])
    fp = job.get("filepath") or (paths[0] if paths else "")
    for p in paths or ([fp] if fp else []):
        try:
            if p and os.path.exists(p):
                size += os.path.getsize(p)
        except OSError:
            pass
    entry = {
        "id": job["id"],
        "url": job["url"],
        "title": job.get("title") or job["url"],
        "thumbnail": job.get("thumbnail") or "",
        "platform": job.get("platform") or "Diger",
        "fmt": job["fmt"],
        "quality": job["quality"],
        "filepath": fp,
        "paths": paths,
        "finished_at": int(time.time()),
        "size": size,
    }
    items = load_history()
    items.insert(0, entry)
    save_history(items[:MAX_HISTORY])


def is_safe_download_path(path_str):
    if not path_str or not isinstance(path_str, str):
        return None
    try:
        dl_root = DOWNLOAD_DIR.resolve()
        target = Path(path_str).resolve()
        target.relative_to(dl_root)
        return target
    except (ValueError, OSError):
        return None


def formats_payload():
    return [
        {
            "id": k,
            "label": v["label"],
            "desc": v["desc"],
            "is_audio": v["is_audio"],
            "mac_native": v["mac_native"],
            "compat": v["compat"],
        }
        for k, v in FORMATS.items()
    ]


def ensure_mac_compatible_mp4(filepath, job=None):
    """QuickTime/Finder ile açılabilmesi için .mp4 dosyasını H.264/HEVC(hvc1)+AAC'e garanti eder."""
    if not filepath or not str(filepath).lower().endswith(".mp4") or not os.path.isfile(filepath):
        return False
    try:
        probe = subprocess.run(
            [
                FFPROBE,
                "-v", "error",
                "-show_entries", "stream=codec_type,codec_name,codec_tag_string,pix_fmt",
                "-of", "json",
                filepath,
            ],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=15,
            env=ENV,
            **_subproc_kwargs(),
        )
        if probe.returncode != 0:
            return False
        streams = json.loads(probe.stdout or "{}").get("streams") or []
    except Exception:
        return False

    v_stream = next((s for s in streams if s.get("codec_type") == "video"), None)
    a_stream = next((s for s in streams if s.get("codec_type") == "audio"), None)

    v_codec = (v_stream or {}).get("codec_name", "").lower()
    v_tag = (v_stream or {}).get("codec_tag_string", "").lower()
    v_pix = (v_stream or {}).get("pix_fmt", "").lower()
    a_codec = (a_stream or {}).get("codec_name", "").lower()

    v_ok_h264 = v_codec == "h264" and v_pix in ("yuv420p", "yuvj420p", "")
    v_ok_hevc_native = v_codec == "hevc" and v_tag == "hvc1"
    v_needs_hevc_tag = v_codec == "hevc" and v_tag != "hvc1"
    v_needs_transcode = bool(v_stream) and not (v_ok_h264 or v_ok_hevc_native or v_needs_hevc_tag)
    a_ok = (not a_stream) or (a_codec in ("aac", "mp3", "alac"))

    if not v_needs_transcode and not v_needs_hevc_tag and a_ok:
        return True

    if job is not None:
        job["state"] = "converting"
        tail = job.setdefault("log_tail", [])
        tail.append(f"[mac-uyum] {v_codec or '?'}/{a_codec or '?'} -> QuickTime/Finder uyumlu MP4 dönüştürülüyor...")
        del tail[:-12]

    tmp = str(Path(filepath).with_suffix(".macfix.mp4"))
    a_args = ["-c:a", "copy"] if a_ok else ["-c:a", "aac", "-b:a", "192k"]

    if v_needs_transcode:
        if IS_MAC:
            v_attempts = [
                ["-c:v", "h264_videotoolbox", "-q:v", "65", "-pix_fmt", "yuv420p", "-tag:v", "avc1"],
                ["-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-tag:v", "avc1"],
            ]
        else:
            v_attempts = [
                ["-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-tag:v", "avc1"],
            ]
    elif v_needs_hevc_tag:
        v_attempts = [["-c:v", "copy", "-tag:v", "hvc1"]]
    else:
        v_attempts = [["-c:v", "copy"]]

    success = False
    for v_args in v_attempts:
        try:
            if os.path.exists(tmp):
                os.remove(tmp)
            cmd = [
                FFMPEG, "-y", "-hide_banner", "-loglevel", "error",
                "-i", filepath,
                *v_args,
                *a_args,
                "-movflags", "+faststart",
                "-map_metadata", "0",
                tmp,
            ]
            r = subprocess.run(
                cmd,
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=600,
                env=ENV,
                **_subproc_kwargs(),
            )
            if r.returncode == 0 and os.path.isfile(tmp) and os.path.getsize(tmp) > 0:
                os.replace(tmp, filepath)
                success = True
                break
        except Exception:
            continue

    if not success and os.path.exists(tmp):
        try:
            os.remove(tmp)
        except OSError:
            pass

    if job is not None:
        tail = job.setdefault("log_tail", [])
        if success:
            tail.append("[mac-uyum] Mac uyumlu H.264/AAC MP4 hazır.")
        else:
            tail.append("[mac-uyum] Uyarı: dönüşüm tamamlanamadı, orijinal dosya korundu.")
        del tail[:-12]

    return success


def human_codec(raw):
    if not raw or raw == "none":
        return ""
    s = str(raw).lower()
    if s.startswith("av01"):
        return "AV1"
    if s.startswith("vp9") or s.startswith("vp09"):
        return "VP9"
    if s.startswith("avc1") or s.startswith("h264"):
        return "H.264"
    if s.startswith("hev1") or s.startswith("hvc1") or s.startswith("h265"):
        return "H.265"
    if s.startswith("mp4a") or s.startswith("aac"):
        return "AAC"
    if "opus" in s:
        return "Opus"
    if "vorbis" in s:
        return "Vorbis"
    if "mp3" in s:
        return "MP3"
    return str(raw).split(".")[0].upper()[:10]


def _safe_float(val, default=0.0):
    try:
        v = float(val)
        return v if v > 0 else default
    except (TypeError, ValueError):
        return default


def estimate_stream_bytes(fmt_dict, duration):
    if not isinstance(fmt_dict, dict):
        return 0, False
    fs = fmt_dict.get("filesize")
    if isinstance(fs, (int, float)) and fs > 0:
        return int(fs), True
    fsa = fmt_dict.get("filesize_approx")
    if isinstance(fsa, (int, float)) and fsa > 0:
        return int(fsa), False
    dur = _safe_float(duration, 0.0)
    if dur > 0:
        br = (
            _safe_float(fmt_dict.get("tbr"))
            or _safe_float(fmt_dict.get("vbr"))
            or _safe_float(fmt_dict.get("abr"))
        )
        if br > 0:
            return int(br * 1000.0 / 8.0 * dur), False
    return 0, False


def _format_quality_label(q, height):
    if q == "2160" or (height and height >= 2000):
        return "4K (2160p)"
    if height:
        return f"{int(height)}p"
    return QUALITIES.get(q, q)


def compute_format_estimates(formats, duration):
    dur = _safe_float(duration, 0.0)
    valid_fmts = [f for f in (formats or []) if isinstance(f, dict)]

    audio_only = [
        f for f in valid_fmts
        if f.get("vcodec") in (None, "none") and f.get("acodec") not in (None, "none")
    ]
    video_streams = [
        f for f in valid_fmts
        if f.get("vcodec") not in (None, "none") and f.get("height")
    ]

    def _audio_score(f):
        b, _ = estimate_stream_bytes(f, dur)
        return (
            _safe_float(f.get("abr")) or _safe_float(f.get("tbr")),
            b,
        )

    best_audio = max(audio_only, key=_audio_score, default=None)
    best_a_bytes, best_a_exact = estimate_stream_bytes(best_audio, dur) if best_audio else (0, False)
    best_a_codec = human_codec(best_audio.get("acodec")) if best_audio else ""
    best_a_abr = int(round(_safe_float(best_audio.get("abr") or best_audio.get("tbr")))) if best_audio else 0

    aac_streams = [
        f for f in audio_only
        if str(f.get("acodec") or "").lower().startswith(("mp4a", "aac"))
    ]
    best_aac = max(aac_streams, key=_audio_score, default=None)
    aac_bytes, aac_exact = estimate_stream_bytes(best_aac, dur) if best_aac else (0, False)
    aac_abr = int(round(_safe_float(best_aac.get("abr") or best_aac.get("tbr")))) if best_aac else 0

    opus_streams = [
        f for f in audio_only
        if "opus" in str(f.get("acodec") or "").lower()
    ]
    best_opus = max(opus_streams, key=_audio_score, default=None)
    opus_bytes, opus_exact = estimate_stream_bytes(best_opus, dur) if best_opus else (0, False)
    opus_abr = int(round(_safe_float(best_opus.get("abr") or best_opus.get("tbr")))) if best_opus else 0

    video_estimates = {}
    bucket_limits = [
        ("best", 4320),
        ("2160", 2160),
        ("1080", 1080),
        ("720", 720),
        ("480", 480),
        ("360", 360),
    ]

    for q, limit in bucket_limits:
        cands = []
        for f in video_streams:
            try:
                h = int(f["height"])
            except (TypeError, ValueError):
                continue
            if h <= limit:
                cands.append((h, f))
        if not cands:
            continue

        def _video_score(item):
            h, f = item
            vb, _ = estimate_stream_bytes(f, dur)
            v_raw = str(f.get("vcodec") or "").lower()
            is_h264 = 1 if v_raw.startswith(("avc1", "h264")) else 0
            return (
                h,
                is_h264,
                _safe_float(f.get("fps")),
                _safe_float(f.get("vbr")) or _safe_float(f.get("tbr")),
                vb,
            )

        best_h, best_v = max(cands, key=_video_score)
        v_bytes, v_exact = estimate_stream_bytes(best_v, dur)
        is_video_only = best_v.get("acodec") in (None, "none")

        if is_video_only and best_a_bytes > 0:
            total_bytes = v_bytes + best_a_bytes if v_bytes > 0 else 0
            exact = bool(v_bytes > 0 and v_exact and best_a_exact)
            acodec = best_a_codec
            abr = best_a_abr
        else:
            total_bytes = v_bytes
            exact = bool(v_bytes > 0 and v_exact)
            acodec = human_codec(best_v.get("acodec"))
            abr = int(round(_safe_float(best_v.get("abr")))) if best_v.get("abr") else 0

        width = 0
        try:
            width = int(best_v.get("width") or 0)
        except (TypeError, ValueError):
            width = 0
        fps_val = _safe_float(best_v.get("fps"))
        fps = int(round(fps_val)) if fps_val > 0 else 0
        vbr = int(round(_safe_float(best_v.get("vbr") or best_v.get("tbr"))))

        video_estimates[q] = {
            "bytes": total_bytes,
            "exact": exact,
            "height": best_h,
            "width": width,
            "fps": fps,
            "vcodec": human_codec(best_v.get("vcodec")),
            "acodec": acodec,
            "vbr": vbr,
            "abr": abr,
        }

    audio_estimates = {
        "mp3": {
            "bytes": int(245000 / 8 * dur) if dur > 0 else best_a_bytes,
            "exact": False,
            "codec": "MP3 V0",
            "abr": 245,
        },
        "m4a": {
            "bytes": aac_bytes if aac_bytes > 0 else (int(192000 / 8 * dur) if dur > 0 else 0),
            "exact": bool(aac_bytes > 0 and aac_exact),
            "codec": "AAC",
            "abr": aac_abr if aac_bytes > 0 and aac_abr > 0 else 192,
        },
        "opus": {
            "bytes": opus_bytes if opus_bytes > 0 else (int(128000 / 8 * dur) if dur > 0 else 0),
            "exact": bool(opus_bytes > 0 and opus_exact),
            "codec": "Opus",
            "abr": opus_abr if opus_bytes > 0 and opus_abr > 0 else 128,
        },
        "wav": {
            "bytes": int(192000 * dur) if dur > 0 else 0,
            "exact": False,
            "codec": "PCM 16-bit",
            "abr": 1536,
        },
    }

    available_profiles = []
    seen_heights = set()
    for q in ("2160", "1080", "720", "480", "360"):
        est = video_estimates.get(q)
        if not est or est["height"] in seen_heights:
            continue
        # Sadece hedef kalite bandına gerçekten yakın akışları ayrı satır olarak ekle
        if est["height"] < int(q) - 60:
            continue
        seen_heights.add(est["height"])
        available_profiles.append({
            "quality": q,
            "label": _format_quality_label(q, est["height"]),
            "resolution": f"{est['width']}×{est['height']}" if est["width"] else f"{est['height']}p",
            "fps": est["fps"],
            "vcodec": est["vcodec"],
            "acodec": est["acodec"],
            "vbr": est["vbr"],
            "abr": est["abr"],
            "bytes": est["bytes"],
            "exact": est["exact"],
        })

    best_est = video_estimates.get("best")
    if best_est and best_est["height"] not in seen_heights:
        available_profiles.insert(0, {
            "quality": "best",
            "label": _format_quality_label("best", best_est["height"]),
            "resolution": f"{best_est['width']}×{best_est['height']}" if best_est["width"] else f"{best_est['height']}p",
            "fps": best_est["fps"],
            "vcodec": best_est["vcodec"],
            "acodec": best_est["acodec"],
            "vbr": best_est["vbr"],
            "abr": best_est["abr"],
            "bytes": best_est["bytes"],
            "exact": best_est["exact"],
        })

    return video_estimates, audio_estimates, available_profiles


def qualities_payload():
    return [{"id": k, "label": v} for k, v in QUALITIES.items()]


def new_job(
    url,
    fmt="mp4",
    quality="best",
    playlist=False,
    sponsorblock=False,
    subs="off",
    embed_meta=True,
    clip_start="",
    clip_end="",
    title="",
    thumbnail="",
    duration_str="",
    uploader="",
):
    if fmt not in FORMATS:
        fmt = "mp4"
    if quality not in QUALITIES:
        quality = "best"
    if subs not in SUB_LANGS:
        subs = "off"
    with JOB_LOCK:
        JOB_ID[0] += 1
        jid = str(JOB_ID[0])
        JOBS[jid] = {
            "id": jid,
            "url": url,
            "fmt": fmt,
            "quality": quality,
            "playlist": bool(playlist),
            "sponsorblock": bool(sponsorblock),
            "subs": subs,
            "embed_meta": bool(embed_meta),
            "clip_start": sanitize_clip_time(clip_start),
            "clip_end": sanitize_clip_time(clip_end),
            "platform": platform_folder(url),
            "state": "starting",
            "percent": 0.0,
            "speed": "",
            "eta": "",
            "item": 0,
            "item_total": 0,
            "title": (title or "").strip()[:180],
            "thumbnail": (thumbnail or "").strip(),
            "duration_str": (duration_str or "").strip(),
            "uploader": (uploader or "").strip()[:120],
            "filepath": "",
            "paths": [],
            "error": "",
            "log_tail": [],
            "created_at": int(time.time()),
        }
    return jid


def fetch_video_info(url):
    if not is_valid_url(url):
        return {"ok": False, "error": "Geçerli bir http/https bağlantısı girin."}
    cmd = [
        YTDLP,
        "--dump-single-json",
        "--flat-playlist",
        "--no-warnings",
        "--skip-download",
        url,
    ]
    try:
        r = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=22,
            env=ENV,
            **_subproc_kwargs(),
        )
        if r.returncode != 0 or not r.stdout.strip():
            err_line = next(
                (l.strip() for l in (r.stderr or "").splitlines() if "ERROR" in l),
                (r.stderr or "").strip().splitlines()[-1] if (r.stderr or "").strip() else "Video bilgisi alınamadı.",
            )
            return {"ok": False, "error": err_line[:240]}
        info = json.loads(r.stdout.strip().splitlines()[-1])
        is_pl = info.get("_type") == "playlist" or bool(info.get("entries"))
        entries = info.get("entries") or []
        pl_count = int(info.get("playlist_count") or len(entries)) if is_pl else 0

        thumb = info.get("thumbnail") or ""
        if not thumb and info.get("thumbnails"):
            thumbs = [t for t in info["thumbnails"] if isinstance(t, dict) and t.get("url")]
            if thumbs:
                thumb = thumbs[-1]["url"]
        if not thumb and is_pl and entries:
            first = entries[0] if isinstance(entries[0], dict) else {}
            if first.get("thumbnails"):
                thumbs = [t for t in first["thumbnails"] if isinstance(t, dict) and t.get("url")]
                if thumbs:
                    thumb = thumbs[-1]["url"]
            else:
                thumb = first.get("thumbnail") or ""

        resolutions = []
        video_estimates = {}
        audio_estimates = {}
        available_profiles = []
        duration = info.get("duration")
        playlist_duration_str = ""

        if not is_pl and info.get("formats"):
            heights = set()
            for f in info["formats"]:
                if isinstance(f, dict) and f.get("vcodec") not in (None, "none") and f.get("height"):
                    try:
                        heights.add(int(f["height"]))
                    except (TypeError, ValueError):
                        pass
            for bucket in (2160, 1440, 1080, 720, 480, 360):
                if any(h >= bucket - 40 for h in heights):
                    resolutions.append(str(bucket))
            video_estimates, audio_estimates, available_profiles = compute_format_estimates(
                info["formats"], duration
            )
        elif is_pl and entries:
            total_dur = 0.0
            has_any_dur = False
            for ent in entries:
                if isinstance(ent, dict) and ent.get("duration"):
                    d = _safe_float(ent.get("duration"))
                    if d > 0:
                        total_dur += d
                        has_any_dur = True
            if has_any_dur:
                playlist_duration_str = format_duration(total_dur)

        return {
            "ok": True,
            "url": url,
            "title": (info.get("title") or "").strip(),
            "uploader": (info.get("uploader") or info.get("channel") or "").strip(),
            "duration": duration,
            "duration_str": format_duration(duration),
            "thumbnail": thumb,
            "platform": platform_folder(url),
            "is_playlist": is_pl,
            "playlist_count": pl_count,
            "playlist_duration_str": playlist_duration_str,
            "resolutions": resolutions,
            "video_estimates": video_estimates,
            "audio_estimates": audio_estimates,
            "available_profiles": available_profiles,
        }
    except subprocess.TimeoutExpired:
        return {"ok": False, "error": "Bağlantı zaman aşımına uğradı."}
    except Exception as e:
        return {"ok": False, "error": str(e)[:200]}


def is_playlist_url(url):
    try:
        r = subprocess.run(
            [YTDLP, "--flat-playlist", "--skip-download", "--print", "%(playlist_title)s", url],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=30,
            env=ENV,
            **_subproc_kwargs(),
        )
        lines = [l for l in r.stdout.splitlines() if l.strip()]
        return len(lines) > 1 or (len(lines) == 1 and lines[0].strip() != "NA")
    except Exception:
        return False


def get_title(url):
    try:
        out = subprocess.run(
            [YTDLP, "--no-playlist", "--print", "title", "--skip-download", url],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=25,
            env=ENV,
            **_subproc_kwargs(),
        )
        return out.stdout.strip().splitlines()[0] if out.returncode == 0 and out.stdout.strip() else ""
    except Exception:
        return ""


def get_adb_devices():
    if not ADB or not os.path.exists(ADB):
        return []
    try:
        r = subprocess.run(
            [ADB, "devices", "-l"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=5,
            **_subproc_kwargs(),
        )
        devices = []
        for line in r.stdout.splitlines()[1:]:
            line = line.strip()
            if not line:
                continue
            parts = line.split()
            if len(parts) >= 2 and parts[1] == "device":
                serial = parts[0]
                model = ""
                for token in parts[2:]:
                    if token.startswith("model:"):
                        model = token.split(":", 1)[1].replace("_", " ")
                        break
                devices.append({"serial": serial, "model": model or serial})
        return devices
    except Exception:
        return []


def run_job(jid):
    job = JOBS[jid]
    fmt_cfg = FORMATS[job["fmt"]]
    args = list(fmt_cfg["args"])
    if not fmt_cfg["is_audio"] and "{q}" in " ".join(args):
        q = job["quality"]
        args = [a.replace("{q}", q if q != "best" else "4320") for a in args]

    really_playlist = job["playlist"] and is_playlist_url(job["url"])
    if really_playlist:
        out_tpl = "%(playlist_title)s/%(playlist_index)03d - %(title)s.%(ext)s"
        playlist_flags = ["--yes-playlist"]
    else:
        out_tpl = "%(title)s.%(ext)s"
        playlist_flags = ["--no-playlist"]

    out_dir = DOWNLOAD_DIR / job["platform"]
    try:
        out_dir.mkdir(parents=True, exist_ok=True)
    except PermissionError:
        job["state"] = "error"
        job["error"] = "İndirme klasörü oluşturulamadı: " + str(out_dir)
        return

    cmd = [
        YTDLP,
        *args,
        "--newline",
        "--no-warnings",
        *playlist_flags,
        "-P", str(out_dir),
        "-o", out_tpl,
        "--print", "after_move:filepath",
    ]
    if os.path.isfile(FFMPEG):
        cmd += ["--ffmpeg-location", str(Path(FFMPEG).parent)]

    if job["sponsorblock"]:
        cmd += [
            "--sponsorblock-remove", SPONSORBLOCK_REMOVE,
            "--sponsorblock-mark", SPONSORBLOCK_MARK,
        ]

    sub_lang = SUB_LANGS.get(job["subs"], "")
    if sub_lang:
        cmd += ["--write-subs", "--write-auto-subs", "--sub-langs", sub_lang]
        if not fmt_cfg["is_audio"]:
            cmd.append("--embed-subs")

    if job["embed_meta"]:
        cmd.append("--embed-metadata")
        if fmt_cfg["embed_thumb"]:
            cmd.append("--embed-thumbnail")

    c_start = job.get("clip_start") or ""
    c_end = job.get("clip_end") or ""
    if c_start or c_end:
        section = f"*{c_start or '0'}-{c_end or 'inf'}"
        cmd += ["--download-sections", section, "--force-keyframes-at-cuts"]

    cmd.append(job["url"])
    job["state"] = "downloading"

    try:
        proc = subprocess.Popen(
            cmd,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            encoding="utf-8",
            errors="replace",
            env=ENV,
            **_subproc_kwargs(),
        )
        job["proc"] = proc
        for raw_line in proc.stdout:
            line = raw_line.strip()
            if not line:
                continue
            tail = job["log_tail"]
            tail.append(line)
            del tail[:-12]

            im = re.search(r"Downloading item (\d+) of (\d+)", line)
            if im:
                job["item"], job["item_total"] = int(im.group(1)), int(im.group(2))
                continue

            m = re.search(r"(\d+(?:\.\d+)?)%", line)
            if m and (line.startswith("[download]") or "%" in line):
                job["percent"] = max(job["percent"] if really_playlist else 0.0, float(m.group(1)))
                if not really_playlist:
                    job["percent"] = float(m.group(1))
                sp = re.search(r"at\s+([0-9.]+\s*[KMG]iB/s)", line)
                if sp:
                    job["speed"] = sp.group(1)
                eta = re.search(r"ETA\s+(\S+)", line)
                if eta:
                    job["eta"] = eta.group(1)
            elif os.path.isabs(line):
                job["filepath"] = line
                if line not in job["paths"]:
                    job["paths"].append(line)
            elif not job["title"] and not line.startswith("["):
                job["title"] = line[:160]

        rc = proc.wait()
        if job.get("cancelled"):
            job["state"] = "cancelled"
        elif rc == 0:
            if not job["filepath"]:
                guess = find_newest()
                if guess:
                    job["filepath"] = str(guess)
                    if str(guess) not in job["paths"]:
                        job["paths"].append(str(guess))
            if job["fmt"] == "mp4":
                targets = list(job["paths"]) or ([job["filepath"]] if job["filepath"] else [])
                for p in targets:
                    if p and str(p).lower().endswith(".mp4"):
                        ensure_mac_compatible_mp4(p, job)
            job["percent"] = 100.0
            job["speed"] = ""
            job["eta"] = ""
            job["state"] = "done"
            append_history(job)
        else:
            job["state"] = "error"
            job["error"] = next(
                (l for l in reversed(job["log_tail"]) if "ERROR" in l),
                f"yt-dlp hata kodu: {rc}",
            )
    except Exception as e:
        job["state"] = "error"
        job["error"] = str(e)


def find_newest():
    files = [
        f for f in DOWNLOAD_DIR.rglob("*")
        if f.is_file() and f.suffix.lower() in MEDIA_EXTS
    ]
    return max(files, key=lambda f: f.stat().st_mtime) if files else None


def list_recent_files():
    entries = []
    if IS_MAC:
        try:
            r = subprocess.run(
                [
                    "mdfind",
                    "-onlyin",
                    str(DOWNLOAD_DIR),
                    "kMDItemContentTypeTree == 'public.audiovisual-content'",
                ],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=15,
                env=ENV,
            )
            seen = set()
            for p in (l.strip() for l in r.stdout.splitlines() if l.strip()):
                if p in seen:
                    continue
                seen.add(p)
                try:
                    st = os.stat(p)
                    if os.path.isfile(p):
                        entries.append((p, st.st_mtime, st.st_size))
                except OSError:
                    pass
        except Exception:
            pass
    if not entries and DOWNLOAD_DIR.is_dir():
        try:
            for f in DOWNLOAD_DIR.rglob("*"):
                if f.is_file() and f.suffix.lower() in MEDIA_EXTS:
                    try:
                        st = f.stat()
                        entries.append((str(f), st.st_mtime, st.st_size))
                    except OSError:
                        pass
        except Exception:
            pass
    entries.sort(key=lambda x: x[1], reverse=True)
    files = []
    for p, mtime, sz in entries[:40]:
        try:
            rel = str(Path(p).relative_to(DOWNLOAD_DIR))
        except ValueError:
            rel = os.path.basename(p)
        files.append({
            "name": rel,
            "path": p,
            "size": sz,
            "ext": Path(p).suffix.lower(),
            "mtime": int(mtime),
        })
    return files


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _json(self, data, code=200):
        body = json.dumps(data, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _serve_file(self, path_obj):
        mime = MIME_MAP.get(path_obj.suffix.lower())
        if not mime or not path_obj.is_file():
            self.send_response(404)
            self.end_headers()
            return
        body = path_obj.read_bytes()
        self.send_response(200)
        self.send_header("Content-Type", mime)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _start_single(self, data, url):
        jid = new_job(
            url=url,
            fmt=data.get("fmt", "mp4"),
            quality=data.get("quality", "best"),
            playlist=bool(data.get("playlist")),
            sponsorblock=bool(data.get("sponsorblock", True)),
            subs=data.get("subs", "off"),
            embed_meta=bool(data.get("embed_meta", True)),
            clip_start=data.get("clip_start", ""),
            clip_end=data.get("clip_end", ""),
            title=data.get("title", ""),
            thumbnail=data.get("thumbnail", ""),
            duration_str=data.get("duration_str", ""),
            uploader=data.get("uploader", ""),
        )
        threading.Thread(target=run_job, args=(jid,), daemon=True).start()
        if not JOBS[jid]["title"]:
            threading.Thread(
                target=lambda: JOBS[jid].update(title=get_title(url) or JOBS[jid]["title"])
                if jid in JOBS
                else None,
                daemon=True,
            ).start()
        return jid

    def do_GET(self):
        parsed = urlparse(self.path)
        route = parsed.path

        if route == "/":
            self._serve_file(STATIC_DIR / "index.html")
        elif route.startswith("/static/"):
            rel = unquote(route[len("/static/"):])
            try:
                root = STATIC_DIR.resolve()
                target = (STATIC_DIR / rel).resolve()
                target.relative_to(root)
            except (ValueError, OSError):
                self.send_response(403)
                self.end_headers()
                return
            self._serve_file(target)
        elif route == "/api/health":
            self._json({
                "ok": True,
                "platform": sys.platform,
                "frozen": IS_FROZEN,
                "yt_dlp": YTDLP,
                "ffmpeg": FFMPEG,
            })
        elif route == "/api/status":
            with JOB_LOCK:
                jobs = [
                    {k: v for k, v in j.items() if k != "proc"}
                    for j in sorted(JOBS.values(), key=lambda x: int(x["id"]), reverse=True)
                ]
            self._json({
                "jobs": jobs,
                "download_dir": str(DOWNLOAD_DIR),
                "formats": formats_payload(),
                "qualities": qualities_payload(),
            })
        elif route == "/api/history":
            self._json({"history": load_history()})
        elif route == "/api/files":
            self._json({"files": list_recent_files()})
        elif route == "/api/adb_status":
            devices = get_adb_devices()
            self._json({"connected": bool(devices), "devices": devices})
        elif route == "/api/title":
            q = parsed.query
            url = unquote(q.split("url=", 1)[1]) if "url=" in q else ""
            self._json({"title": get_title(url) if is_valid_url(url) else ""})
        else:
            self.send_response(404)
            self.end_headers()

    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        try:
            data = json.loads(self.rfile.read(length) or b"{}")
        except json.JSONDecodeError:
            self._json({"ok": False, "error": "Geçersiz JSON verisi"}, 400)
            return

        route = urlparse(self.path).path

        if route == "/api/info":
            url = (data.get("url") or "").strip()
            self._json(fetch_video_info(url))
        elif route == "/api/start":
            url = (data.get("url") or "").strip()
            if not is_valid_url(url):
                self._json({"error": "Geçerli bir URL gir"}, 400)
                return
            jid = self._start_single(data, url)
            self._json({"id": jid})
        elif route == "/api/start_batch":
            raw_urls = data.get("urls") or []
            if not isinstance(raw_urls, list):
                self._json({"error": "Geçersiz URL listesi"}, 400)
                return
            valid_urls = []
            seen = set()
            for u in raw_urls:
                if isinstance(u, str):
                    s = u.strip()
                    if is_valid_url(s) and s not in seen:
                        seen.add(s)
                        valid_urls.append(s)
            if not valid_urls:
                self._json({"error": "Geçerli en az bir URL girin"}, 400)
                return
            shared = {
                "fmt": data.get("fmt", "mp4"),
                "quality": data.get("quality", "best"),
                "playlist": bool(data.get("playlist")),
                "sponsorblock": bool(data.get("sponsorblock", True)),
                "subs": data.get("subs", "off"),
                "embed_meta": bool(data.get("embed_meta", True)),
                "clip_start": "",
                "clip_end": "",
            }
            ids = [self._start_single(shared, u) for u in valid_urls]
            self._json({"ids": ids, "count": len(ids)})
        elif route == "/api/cancel":
            with JOB_LOCK:
                job = JOBS.get(str(data.get("id", "")))
            if job and job.get("proc") and job["state"] == "downloading":
                job["cancelled"] = True
                try:
                    job["proc"].terminate()
                except Exception:
                    pass
            self._json({"ok": True})
        elif route == "/api/clear_done":
            removed = 0
            with JOB_LOCK:
                to_del = [
                    k for k, v in JOBS.items()
                    if v.get("state") in ("done", "error", "cancelled")
                ]
                for k in to_del:
                    del JOBS[k]
                removed = len(to_del)
            self._json({"ok": True, "removed": removed})
        elif route == "/api/history_clear":
            save_history([])
            self._json({"ok": True})
        elif route == "/api/open_folder":
            DOWNLOAD_DIR.mkdir(parents=True, exist_ok=True)
            if IS_WIN:
                os.startfile(str(DOWNLOAD_DIR))
            elif IS_MAC:
                subprocess.Popen(["open", str(DOWNLOAD_DIR)])
            else:
                subprocess.Popen(["xdg-open", str(DOWNLOAD_DIR)])
            self._json({"ok": True})
        elif route == "/api/reveal":
            target = is_safe_download_path(data.get("path", ""))
            if not target or not target.exists():
                self._json({"ok": False, "message": "Dosya bulunamadı"}, 404)
                return
            if IS_WIN:
                subprocess.Popen(["explorer", "/select,", str(target)])
            elif IS_MAC:
                subprocess.Popen(["open", "-R", str(target)])
            else:
                subprocess.Popen(["xdg-open", str(target.parent)])
            self._json({"ok": True})
        elif route == "/api/delete_file":
            target = is_safe_download_path(data.get("path", ""))
            if not target or not target.is_file():
                self._json({"ok": False, "message": "Silinecek dosya bulunamadı"}, 404)
                return
            try:
                target.unlink()
                self._json({"ok": True})
            except OSError as e:
                self._json({"ok": False, "message": str(e)}, 500)
        elif route == "/api/send_phone":
            with JOB_LOCK:
                job = JOBS.get(str(data.get("id", ""))) if data.get("id") else None
            paths = (job.get("paths") if job else []) or (
                [job["filepath"]] if job and job.get("filepath") else []
            )
            if not paths and data.get("path"):
                safe = is_safe_download_path(data["path"])
                if safe:
                    paths = [str(safe)]
            paths = [p for p in paths if p and os.path.exists(p)]
            if not paths:
                self._json({"ok": False, "message": "Dosya bulunamadı"}, 400)
                return
            devices = get_adb_devices()
            if not devices:
                self._json({
                    "ok": False,
                    "message": "Telefon bağlı değil (USB hata ayıklama açık mı?)",
                })
                return
            ok_count = 0
            last_err = ""
            for p in paths:
                r = subprocess.run(
                    [ADB, "push", p, "/sdcard/Download/"],
                    capture_output=True,
                    text=True,
                    encoding="utf-8",
                    errors="replace",
                    timeout=600,
                    **_subproc_kwargs(),
                )
                if r.returncode == 0:
                    ok_count += 1
                else:
                    last_err = r.stderr.strip()[-200:]
            total = len(paths)
            if ok_count == total:
                msg = "Telefona gönderildi: Download klasörü" + (
                    f" ({total} dosya)" if total > 1 else ""
                )
                self._json({"ok": True, "message": msg})
            else:
                self._json({"ok": ok_count > 0, "message": f"{ok_count}/{total} gönderildi. {last_err}"})
        else:
            self.send_response(404)
            self.end_headers()


def find_free_port(preferred=PORT):
    with socket.socket() as s:
        if s.connect_ex(("127.0.0.1", preferred)) != 0:
            return preferred
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def main():
    port = PORT
    args = sys.argv[1:]
    open_browser = "--no-browser" not in args
    if "--port" in args:
        idx = args.index("--port")
        if idx + 1 < len(args):
            try:
                port = int(args[idx + 1])
            except ValueError:
                pass
    sock = socket.socket()
    already_running = sock.connect_ex(("127.0.0.1", port)) == 0
    sock.close()
    if already_running:
        if open_browser:
            webbrowser.open(f"http://127.0.0.1:{port}")
        print(f"Arayüz zaten çalışıyor → http://127.0.0.1:{port}")
        return
    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    print(f"yt-dlp arayüzü → http://127.0.0.1:{port}  (kapatmak için Ctrl+C)")
    if open_browser:
        threading.Thread(
            target=lambda: (time.sleep(0.6), webbrowser.open(f"http://127.0.0.1:{port}")),
            daemon=True,
        ).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nKapatıldı.")


if __name__ == "__main__":
    main()
