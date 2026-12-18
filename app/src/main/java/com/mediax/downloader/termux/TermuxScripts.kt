package com.mediax.downloader.termux

/**
 * Predefined, application-controlled scripts executed via Termux RUN_COMMAND.
 * Untrusted user inputs (URLs, format selectors, filenames) are NEVER interpolated into shell or python strings;
 * they are passed exclusively as positional arguments via RUN_COMMAND_ARGUMENTS.
 */
object TermuxScripts {

    /**
     * Probes Termux environment, architecture, python3, yt-dlp, ffmpeg, and ffprobe dynamically.
     * Captures exact paths, version lines, and executable exit codes, ending with PROBE_COMPLETE=1.
     */
    const val PROBE_ENVIRONMENT_SH = """
        export PATH="/data/data/com.termux/files/usr/bin:${'$'}HOME/.local/bin:${'$'}PATH"
        echo "ARCH=$(uname -m 2>/dev/null || echo unknown)"
        PYTHON_PATH=$(command -v python3 2>/dev/null || true)
        echo "PYTHON_PATH=${'$'}PYTHON_PATH"
        if [ -n "${'$'}PYTHON_PATH" ]; then
            PYTHON_OUT=$("${'$'}PYTHON_PATH" --version 2>&1)
            echo "PYTHON_RC=$?"
            echo "PYTHON_VER=$(printf '%s\n' "${'$'}PYTHON_OUT" | head -n 1)"
            BS4_OK=$("${'$'}PYTHON_PATH" -c "import bs4; print(1)" 2>/dev/null || echo 0)
            REQ_OK=$("${'$'}PYTHON_PATH" -c "import requests; print(1)" 2>/dev/null || echo 0)
            echo "BS4_OK=${'$'}BS4_OK"
            echo "REQUESTS_OK=${'$'}REQ_OK"
        fi
        YTDLP=$(command -v yt-dlp 2>/dev/null || true)
        echo "YTDLP_PATH=${'$'}YTDLP"
        if [ -n "${'$'}YTDLP" ]; then
            YTDLP_OUT=$("${'$'}YTDLP" --version 2>&1)
            echo "YTDLP_RC=$?"
            echo "YTDLP_VER=$(printf '%s\n' "${'$'}YTDLP_OUT" | head -n 1)"
        fi
        FFMPEG=$(command -v ffmpeg 2>/dev/null || true)
        echo "FFMPEG_PATH=${'$'}FFMPEG"
        if [ -n "${'$'}FFMPEG" ]; then
            FFMPEG_OUT=$("${'$'}FFMPEG" -version 2>&1)
            echo "FFMPEG_RC=$?"
            echo "FFMPEG_VER=$(printf '%s\n' "${'$'}FFMPEG_OUT" | head -n 1)"
        fi
        FFPROBE=$(command -v ffprobe 2>/dev/null || true)
        echo "FFPROBE_PATH=${'$'}FFPROBE"
        if [ -n "${'$'}FFPROBE" ]; then
            FFPROBE_OUT=$("${'$'}FFPROBE" -version 2>&1)
            echo "FFPROBE_RC=$?"
            echo "FFPROBE_VER=$(printf '%s\n' "${'$'}FFPROBE_OUT" | head -n 1)"
        fi
        echo "PROBE_COMPLETE=1"
    """

    fun buildSingleToolProbeSh(binaryName: String, keyPrefix: String, versionArg: String): String = """
        export PATH="/data/data/com.termux/files/usr/bin:${'$'}HOME/.local/bin:${'$'}PATH"
        echo "ARCH=$(uname -m 2>/dev/null || echo unknown)"
        TOOL_PATH=$(command -v $binaryName 2>/dev/null || true)
        echo "${keyPrefix}_PATH=${'$'}TOOL_PATH"
        if [ -n "${'$'}TOOL_PATH" ]; then
            TOOL_OUT=$("${'$'}TOOL_PATH" $versionArg 2>&1)
            echo "${keyPrefix}_RC=$?"
            echo "${keyPrefix}_VER=$(printf '%s\n' "${'$'}TOOL_OUT" | head -n 1)"
        fi
        echo "PROBE_COMPLETE=1"
    """.trimIndent()

    /**
     * Python helper executed with positional args:
     * argv[1]=port, argv[2]=token, argv[3]=ytdlpPath, argv[4]=url, argv[5]=ffprobePath (optional), argv[6..]=extraUrls (optional)
     * Runs yt-dlp --dump-single-json and also discovers ALL videos, multi-source resolutions,
     * embeds, JSON-LD VideoObjects, and direct streams inside HTML webpages.
     */
    const val EXTRACT_METADATA_PY = """
import sys, os, re, json, subprocess, urllib.request, urllib.parse
from html.parser import HTMLParser
from concurrent.futures import ThreadPoolExecutor, as_completed

port, token, ytdlp, url = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
ffprobe_path = sys.argv[5] if len(sys.argv) > 5 else ""
extra_candidates = [u for u in sys.argv[6:] if u.startswith("http")]

UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
AD_HOSTS = ("doubleclick.net", "googlesyndication.com", "googletagmanager.com", "google-analytics.com", "facebook.com/tr", "connect.facebook.net")
MEDIA_EXT_RE = re.compile(r"\.(mp4|m3u8|mpd|webm|mov|m4v|mkv)(?:[?#]|${'$'})", re.I)
INLINE_URL_RE = re.compile(r"https?:\\?/\\?/[^\"'<>\s\\]+?\.(?:mp4|m3u8|mpd|webm|mov|m4v)(?:\?[^\"'<>\s\\]*)?", re.I)
RES_HINT_RE = re.compile(r"(?:^|[^\d])(2160|1440|1080|720|540|480|360|240|144)p?(?:[^\d]|${'$'})", re.I)

def post(path, data_bytes):
    req = urllib.request.Request(
        f"http://127.0.0.1:{port}{path}",
        data=data_bytes,
        headers={"X-MediaX-Token": token, "Content-Type": "application/octet-stream"},
        method="POST"
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        resp.read()

def send_event(stage, status, message, progress=None):
    payload = json.dumps({"stage": stage, "status": status, "message": message, "progress": progress}).encode("utf-8")
    try:
        post("/event", payload)
    except Exception:
        pass

def run_ytdlp_json(target_url, timeout_s=45):
    cmd = [ytdlp, "--dump-single-json", "--no-warnings", "--no-check-formats", "--yes-playlist", "--", target_url]
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout_s)
        if proc.returncode == 0 and proc.stdout and proc.stdout.strip():
            return json.loads(proc.stdout.strip()), proc.stderr or ""
        return None, proc.stderr or ""
    except Exception as exc:
        return None, str(exc)

def probe_height_ffprobe(media_url):
    if not ffprobe_path:
        return None, None, None
    try:
        p = subprocess.run(
            [ffprobe_path, "-v", "quiet", "-print_format", "json", "-show_streams", "-show_format", media_url],
            capture_output=True, text=True, timeout=8
        )
        if p.returncode != 0 or not p.stdout:
            return None, None, None
        data = json.loads(p.stdout)
        dur = None
        fmt = data.get("format") or {}
        if fmt.get("duration"):
            try:
                dur = float(fmt["duration"])
            except Exception:
                pass
        for s in data.get("streams") or []:
            if s.get("codec_type") == "video":
                return s.get("width"), s.get("height"), dur
        return None, None, dur
    except Exception:
        return None, None, None

def guess_height(url_str, hint_text=""):
    for txt in (hint_text or "", url_str or ""):
        m = RES_HINT_RE.search(txt)
        if m:
            try:
                return int(m.group(1))
            except Exception:
                pass
    return None

def guess_ext(url_str):
    lower = urllib.parse.urlparse(url_str).path.lower()
    for ext in ("m3u8", "mpd", "webm", "mkv", "mov", "m4v", "mp4"):
        if lower.endswith("." + ext):
            return "mp4" if ext in ("m3u8", "mpd") else ext
    return "mp4"

def fetch_html(page_url):
    headers = {
        "User-Agent": UA,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Accept-Language": "en-US,en;q=0.9"
    }
    try:
        import requests
        r = requests.get(page_url, headers=headers, timeout=15, allow_redirects=True)
        ctype = (r.headers.get("Content-Type") or "").lower()
        if "html" in ctype or "<html" in r.text[:1024].lower() or "<video" in r.text.lower():
            return r.url, r.text
        return r.url, ""
    except ImportError:
        pass
    except Exception:
        pass

    try:
        req = urllib.request.Request(page_url, headers=headers)
        with urllib.request.urlopen(req, timeout=15) as resp:
            ctype = (resp.headers.get("Content-Type") or "").lower()
            raw = resp.read(2 * 1024 * 1024).decode("utf-8", errors="replace")
            if "html" in ctype or "<html" in raw[:1024].lower() or "<video" in raw.lower():
                return resp.geturl(), raw
    except Exception:
        pass
    return page_url, ""

class FallbackDomParser(HTMLParser):
    def __init__(self, base_url):
        super().__init__()
        self.base_url = base_url
        self.in_title = False
        self.page_title = ""
        self.in_ld = False
        self.ld_buf = []
        self.ld_blobs = []
        self.videos = []
        self.cur_video = None
        self.links = []
        self.embeds = []
        self.meta_videos = []

    def resolve(self, raw):
        if not raw:
            return None
        raw = raw.strip()
        if raw.startswith("javascript:") or raw.startswith("data:") or raw.startswith("blob:"):
            return None
        u = urllib.parse.urljoin(self.base_url, raw)
        return u if u.startswith(("http://", "https://")) else None

    def handle_starttag(self, tag, attrs_list):
        t = tag.lower()
        attrs = {k.lower(): (v or "") for k, v in attrs_list}
        if t == "title":
            self.in_title = True
        elif t == "script" and "ld+json" in attrs.get("type", "").lower():
            self.in_ld = True
            self.ld_buf = []
        elif t == "video":
            src = self.resolve(attrs.get("src") or attrs.get("data-src") or attrs.get("data-video-src"))
            poster = self.resolve(attrs.get("poster"))
            title = attrs.get("title") or attrs.get("aria-label") or ""
            self.cur_video = {"title": title, "poster": poster, "sources": []}
            if src:
                self.cur_video["sources"].append({"url": src, "hint": title})
            self.videos.append(self.cur_video)
        elif t == "source":
            src = self.resolve(attrs.get("src") or attrs.get("data-src"))
            stype = attrs.get("type", "").lower()
            if src and (not stype or stype.startswith("video/") or "mpegurl" in stype or "dash" in stype or MEDIA_EXT_RE.search(src)):
                hint = " ".join(filter(None, [attrs.get("label"), attrs.get("title"), attrs.get("size"), attrs.get("res")]))
                if self.cur_video is not None:
                    self.cur_video["sources"].append({"url": src, "hint": hint})
                else:
                    self.videos.append({"title": "", "poster": None, "sources": [{"url": src, "hint": hint}]})
        elif t in ("iframe", "embed"):
            src = self.resolve(attrs.get("src") or attrs.get("data-src"))
            if src and not any(ad in src.lower() for ad in AD_HOSTS):
                self.embeds.append({"url": src, "title": attrs.get("title") or ""})
        elif t == "a":
            href = self.resolve(attrs.get("href"))
            if href and MEDIA_EXT_RE.search(href):
                self.links.append({"url": href, "title": attrs.get("title") or ""})
        elif t == "meta":
            prop = (attrs.get("property") or attrs.get("name") or "").lower()
            if prop in ("og:video", "og:video:url", "og:video:secure_url", "twitter:player:stream", "twitter:player"):
                u = self.resolve(attrs.get("content"))
                if u:
                    self.meta_videos.append(u)

    def handle_endtag(self, tag):
        t = tag.lower()
        if t == "title":
            self.in_title = False
        elif t == "video":
            self.cur_video = None
        elif t == "script" and self.in_ld:
            self.in_ld = False
            self.ld_blobs.append("".join(self.ld_buf))

    def handle_data(self, data):
        if self.in_title:
            self.page_title += data
        if self.in_ld:
            self.ld_buf.append(data)

def parse_html_candidates(base_url, html_text):
    page_title = ""
    video_groups = []
    standalone_urls = []
    seen_standalone = set()

    def add_standalone(u):
        if u and u.startswith(("http://", "https://")) and not any(ad in u.lower() for ad in AD_HOSTS):
            if u not in seen_standalone:
                seen_standalone.add(u)
                standalone_urls.append(u)

    used_bs4 = False
    try:
        from bs4 import BeautifulSoup
        used_bs4 = True
        soup = BeautifulSoup(html_text, "html.parser")
        if soup.title and soup.title.string:
            page_title = soup.title.string.strip()

        def resolve(raw):
            if not raw:
                return None
            raw = raw.strip()
            if raw.startswith(("javascript:", "data:", "blob:")):
                return None
            u = urllib.parse.urljoin(base_url, raw)
            return u if u.startswith(("http://", "https://")) else None

        for v in soup.find_all("video"):
            sources = []
            v_src = resolve(v.get("src") or v.get("data-src") or v.get("data-video-src"))
            v_title = (v.get("title") or v.get("aria-label") or "").strip()
            if not v_title:
                fig = v.find_parent("figure")
                if fig and fig.find("figcaption"):
                    v_title = fig.find("figcaption").get_text(strip=True)
            v_poster = resolve(v.get("poster"))
            if v_src:
                sources.append({"url": v_src, "hint": v_title})
            for s in v.find_all("source"):
                s_src = resolve(s.get("src") or s.get("data-src"))
                s_type = (s.get("type") or "").lower()
                if s_src and (not s_type or s_type.startswith("video/") or "mpegurl" in s_type or "dash" in s_type or MEDIA_EXT_RE.search(s_src)):
                    hint = " ".join(filter(None, [s.get("label"), s.get("title"), s.get("size"), s.get("res")]))
                    sources.append({"url": s_src, "hint": hint})
            if sources:
                video_groups.append({"title": v_title, "poster": v_poster, "sources": sources})

        for s in soup.find_all("source"):
            if s.find_parent("video") is None:
                s_src = resolve(s.get("src") or s.get("data-src"))
                if s_src and MEDIA_EXT_RE.search(s_src):
                    add_standalone(s_src)

        for tag in soup.find_all(["iframe", "embed"]):
            add_standalone(resolve(tag.get("src") or tag.get("data-src")))

        for m in soup.find_all("meta"):
            prop = (m.get("property") or m.get("name") or "").lower()
            if prop in ("og:video", "og:video:url", "og:video:secure_url", "twitter:player:stream", "twitter:player"):
                add_standalone(resolve(m.get("content")))

        for a in soup.find_all("a", href=True):
            href = resolve(a.get("href"))
            if href and MEDIA_EXT_RE.search(href):
                add_standalone(href)

        for sc in soup.find_all("script", attrs={"type": re.compile(r"ld\+json", re.I)}):
            if sc.string:
                try:
                    ld_data = json.loads(sc.string)
                    stack = ld_data if isinstance(ld_data, list) else [ld_data]
                    while stack:
                        cur = stack.pop(0)
                        if isinstance(cur, dict):
                            for k in ("contentUrl", "embedUrl"):
                                if isinstance(cur.get(k), str):
                                    add_standalone(resolve(cur[k]))
                            for val in cur.values():
                                if isinstance(val, (dict, list)):
                                    stack.append(val)
                        elif isinstance(cur, list):
                            stack.extend(cur)
                except Exception:
                    pass
    except ImportError:
        pass
    except Exception:
        used_bs4 = False

    if not used_bs4:
        p = FallbackDomParser(base_url)
        try:
            p.feed(html_text)
        except Exception:
            pass
        page_title = p.page_title.strip()
        video_groups = [v for v in p.videos if v["sources"]]
        for item in p.embeds + p.links:
            add_standalone(item["url"])
        for u in p.meta_videos:
            add_standalone(u)
        for blob in p.ld_blobs:
            try:
                ld_data = json.loads(blob)
                stack = ld_data if isinstance(ld_data, list) else [ld_data]
                while stack:
                    cur = stack.pop(0)
                    if isinstance(cur, dict):
                        for k in ("contentUrl", "embedUrl"):
                            if isinstance(cur.get(k), str):
                                add_standalone(urllib.parse.urljoin(base_url, cur[k]))
                        for val in cur.values():
                            if isinstance(val, (dict, list)):
                                stack.append(val)
                    elif isinstance(cur, list):
                        stack.extend(cur)
            except Exception:
                pass

    for m in INLINE_URL_RE.findall(html_text):
        cleaned = m.replace("\\/", "/")
        add_standalone(urllib.parse.urljoin(base_url, cleaned))

    return page_title, video_groups, standalone_urls

def build_synthetic_entry_for_video_group(idx, group, page_url, page_title):
    title = group.get("title") or (f"{page_title} - Video {idx + 1}" if page_title else f"HTML Video {idx + 1}")
    poster = group.get("poster")
    sources = group.get("sources") or []
    dedup_sources = []
    seen_u = set()
    for s in sources:
        if s["url"] not in seen_u:
            seen_u.add(s["url"])
            dedup_sources.append(s)

    if len(dedup_sources) == 1:
        single_url = dedup_sources[0]["url"]
        info, _ = run_ytdlp_json(single_url, timeout_s=25)
        if info:
            if not info.get("title") or info.get("title") == urllib.parse.urlparse(single_url).path.split("/")[-1]:
                if group.get("title"):
                    info["title"] = group["title"]
            if poster and not info.get("thumbnail"):
                info["thumbnail"] = poster
            # Enrich missing height via ffprobe for single direct file
            fmts = info.get("formats") or []
            if len(fmts) == 1 and not fmts[0].get("height"):
                w, h, dur = probe_height_ffprobe(single_url)
                if h:
                    fmts[0]["width"] = w
                    fmts[0]["height"] = h
                elif guess_height(single_url, dedup_sources[0].get("hint", "")):
                    fmts[0]["height"] = guess_height(single_url, dedup_sources[0].get("hint", ""))
                if dur and not info.get("duration"):
                    info["duration"] = dur
            return info

    # Multi-source <video> tag or fallback direct sources: build grouped entry with per-resolution _mediax_direct_url
    formats = []
    best_dur = None
    for s_idx, src in enumerate(dedup_sources):
        su = src["url"]
        hint = src.get("hint", "")
        h = guess_height(su, hint)
        w = None
        if not h:
            w, h, dur = probe_height_ffprobe(su)
            if dur and not best_dur:
                best_dur = dur
        ext = guess_ext(su)
        proto = "m3u8_native" if ".m3u8" in su.lower() else ("http_dash_segments" if ".mpd" in su.lower() else "https")
        formats.append({
            "format_id": f"html_{idx}_{s_idx}_{h or 'auto'}",
            "ext": ext,
            "width": w,
            "height": h,
            "vcodec": "h264",
            "acodec": "aac",
            "protocol": proto,
            "format_note": hint or (f"{h}p" if h else "Direct HTML5"),
            "_mediax_direct_url": su
        })

    if not formats:
        return None

    return {
        "id": f"html_video_{idx}",
        "title": title,
        "webpage_url": page_url,
        "extractor_key": "HTML5",
        "duration": best_dur,
        "thumbnail": poster,
        "formats": formats
    }

def collect_entries_from_ytdlp(info):
    if not info:
        return []
    if info.get("_type") in ("playlist", "multi_video") and isinstance(info.get("entries"), list):
        return [e for e in info["entries"] if isinstance(e, dict)]
    return [info]

def entry_identity(e):
    return (e.get("webpage_url") or e.get("original_url") or e.get("url") or "").strip()

send_event("YTDLP_EXTRACTION", "RUNNING", "Scanning webpage with yt-dlp and HTML video discovery")
native_info, native_stderr = run_ytdlp_json(url, timeout_s=60)
native_entries = collect_entries_from_ytdlp(native_info)
native_extractor = (native_info or {}).get("extractor_key") or (native_info or {}).get("extractor") or ""

is_direct_media_url = bool(MEDIA_EXT_RE.search(url))
should_scan_html = (not is_direct_media_url) and (
    native_info is None or
    len(native_entries) <= 1 and native_extractor.lower() in ("", "generic", "html5") or
    len(extra_candidates) > 0
)

all_entries = []
seen_identities = set()
page_title = (native_info or {}).get("title") or ""

if native_entries and (len(native_entries) > 1 or native_extractor.lower() not in ("", "generic")):
    for e in native_entries:
        ident = entry_identity(e)
        if ident:
            seen_identities.add(ident)
        all_entries.append(e)

if should_scan_html:
    final_url, html_text = fetch_html(url)
    html_title, video_groups, standalone_urls = ("", [], [])
    if html_text:
        html_title, video_groups, standalone_urls = parse_html_candidates(final_url, html_text)
        if html_title and not page_title:
            page_title = html_title

    for ec in extra_candidates:
        if ec not in standalone_urls:
            standalone_urls.append(ec)

    group_urls = set()
    for g in video_groups:
        for s in g["sources"]:
            group_urls.add(s["url"])

    # Keep standalone candidates that aren't already inside a <video> group or duplicate of main page
    probe_urls = [u for u in standalone_urls if u not in group_urls and u != url and u != final_url][:20]

    for idx, g in enumerate(video_groups[:20]):
        entry = build_synthetic_entry_for_video_group(idx, g, final_url, page_title)
        if entry:
            ident = entry_identity(entry)
            if not ident or ident not in seen_identities or entry.get("extractor_key") == "HTML5":
                if ident and entry.get("extractor_key") != "HTML5":
                    seen_identities.add(ident)
                all_entries.append(entry)

    if probe_urls:
        with ThreadPoolExecutor(max_workers=4) as pool:
            futures = {pool.submit(run_ytdlp_json, cand, 25): cand for cand in probe_urls}
            for fut in as_completed(futures):
                cand_url = futures[fut]
                c_info, _ = fut.result()
                for ce in collect_entries_from_ytdlp(c_info):
                    ident = entry_identity(ce) or cand_url
                    if ident not in seen_identities:
                        seen_identities.add(ident)
                        fmts = ce.get("formats") or []
                        if len(fmts) == 1 and not fmts[0].get("height"):
                            w, h, dur = probe_height_ffprobe(cand_url)
                            if h:
                                fmts[0]["width"] = w
                                fmts[0]["height"] = h
                            if dur and not ce.get("duration"):
                                ce["duration"] = dur
                        all_entries.append(ce)

# Include native generic fallback if HTML scan added nothing else
if not all_entries and native_entries:
    all_entries.extend(native_entries)

if all_entries:
    if len(all_entries) == 1 and not (native_info and native_info.get("_type") == "playlist"):
        final_payload = all_entries[0]
    else:
        final_payload = {
            "_type": "playlist",
            "title": page_title or "Discovered Webpage Videos",
            "webpage_url": url,
            "entries": all_entries
        }
    post("/metadata", json.dumps(final_payload).encode("utf-8"))
    if native_stderr:
        sys.stderr.write(native_stderr)
    send_event("YTDLP_EXTRACTION", "COMPLETED", f"Extracted {len(all_entries)} media item(s)", 100.0)
else:
    if native_stderr:
        sys.stderr.write(native_stderr)
    send_event("YTDLP_EXTRACTION", "FAILED", "No downloadable video streams found on webpage")
    sys.exit(1)
"""

    /**
     * Python helper executed with positional args:
     * argv[1]=port, argv[2]=token, argv[3]=ytdlpPath, argv[4]=ffmpegPath, argv[5]=ffprobePath,
     * argv[6]=taskId, argv[7]=url, argv[8]=formatSelector, argv[9]=mergeOrAudioExt, argv[10]=mode (VIDEO_AUDIO|VIDEO_ONLY|AUDIO_ONLY)
     */
    const val DOWNLOAD_PIPELINE_PY = """
import sys, os, re, json, glob, shutil, subprocess, urllib.request

port, token, ytdlp, ffmpeg, ffprobe, task_id, url, fmt_sel, target_ext, mode = sys.argv[1:11]
stage_dir = os.path.expanduser(f"~/.cache/mediax/{task_id}")
os.makedirs(stage_dir, exist_ok=True)
out_tpl = os.path.join(stage_dir, "media.%(ext)s")

def post(path, data_bytes):
    req = urllib.request.Request(
        f"http://127.0.0.1:{port}{path}",
        data=data_bytes,
        headers={"X-MediaX-Token": token, "Content-Type": "application/octet-stream"},
        method="POST"
    )
    with urllib.request.urlopen(req, timeout=120) as resp:
        resp.read()

def send_event(stage, status, message, progress=None, speed=None, eta=None, raw=None):
    payload = json.dumps({
        "stage": stage, "status": status, "message": message,
        "progress": progress, "speed": speed, "eta": eta, "raw": raw
    }).encode("utf-8")
    try:
        post("/event", payload)
    except Exception:
        pass

prog_re = re.compile(r"\[download\]\s+(\d+(?:\.\d+)?)%\s+of\s+~?\s*([^\s]+)\s+at\s+([^\s]+)\s+ETA\s+([^\s]+)")
current_stage = "AUDIO_DOWNLOAD" if mode == "AUDIO_ONLY" else "VIDEO_DOWNLOAD"
send_event(current_stage, "RUNNING", "Starting yt-dlp download")

cmd = [ytdlp, "--newline", "--no-warnings", "--continue", "--ffmpeg-location", os.path.dirname(ffmpeg) if ffmpeg else ""]
if not ffmpeg:
    cmd = [ytdlp, "--newline", "--no-warnings", "--continue"]
if fmt_sel:
    cmd += ["-f", fmt_sel]
if mode == "AUDIO_ONLY":
    cmd += ["-x", "--audio-format", target_ext]
elif target_ext:
    cmd += ["--merge-output-format", target_ext]
cmd += ["-o", out_tpl, "--", url]

proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
stderr_lines = []
for raw_line in proc.stdout:
    line = raw_line.strip()
    if not line:
        continue
    stderr_lines.append(line)
    if len(stderr_lines) > 80:
        stderr_lines.pop(0)
    m = prog_re.search(line)
    if m:
        pct = float(m.group(1))
        spd = m.group(3)
        eta = m.group(4)
        send_event(current_stage, "RUNNING", f"Downloading ({pct:.1f}%)", pct, spd, eta, line)
    elif "[Merger]" in line or "Merging formats" in line:
        send_event(current_stage, "COMPLETED", "Download stream complete", 100.0)
        current_stage = "FFMPEG_PROCESSING"
        send_event("FFMPEG_PROCESSING", "RUNNING", "Merging audio and video with FFmpeg", None, None, None, line)
    elif "[ExtractAudio]" in line or "[ffmpeg]" in line or "[VideoRemuxer]" in line:
        send_event(current_stage, "COMPLETED", "Download stream complete", 100.0)
        current_stage = "FFMPEG_PROCESSING"
        send_event("FFMPEG_PROCESSING", "RUNNING", "Processing media with FFmpeg", None, None, None, line)
    elif "[download] Destination:" in line:
        if "f" in line and ".m4a" in line or ".webm" in line and current_stage == "VIDEO_DOWNLOAD":
            pass
        send_event(current_stage, "RUNNING", "Receiving media stream", None, None, None, line)

rc = proc.wait()
if rc != 0:
    sys.stderr.write("\n".join(stderr_lines))
    send_event(current_stage, "FAILED", "yt-dlp download failed")
    shutil.rmtree(stage_dir, ignore_errors=True)
    sys.exit(rc)

send_event(current_stage, "COMPLETED", "Processing complete", 100.0)

candidates = [f for f in glob.glob(os.path.join(stage_dir, "media.*")) if not f.endswith(".part") and not f.endswith(".ytdl")]
if not candidates:
    sys.stderr.write("Output media file missing after yt-dlp execution")
    shutil.rmtree(stage_dir, ignore_errors=True)
    sys.exit(42)

final_file = max(candidates, key=os.path.getmtime)

if ffprobe:
    send_event("FFPROBE_VERIFICATION", "RUNNING", "Verifying media file with FFprobe")
    probe_cmd = [ffprobe, "-v", "quiet", "-print_format", "json", "-show_format", "-show_streams", final_file]
    probe_res = subprocess.run(probe_cmd, capture_output=True, text=True)
    if probe_res.returncode != 0 or not probe_res.stdout.strip():
        send_event("FFPROBE_VERIFICATION", "FAILED", "FFprobe verification failed")
        shutil.rmtree(stage_dir, ignore_errors=True)
        sys.exit(43)
    post("/probe", probe_res.stdout.encode("utf-8"))
    send_event("FFPROBE_VERIFICATION", "COMPLETED", "FFprobe verification passed", 100.0)

send_event("FILE_STORAGE", "RUNNING", "Saving to MediaX private storage")
file_size = os.path.getsize(final_file)
with open(final_file, "rb") as fh:
    req = urllib.request.Request(
        f"http://127.0.0.1:{port}/upload",
        data=fh,
        headers={
            "X-MediaX-Token": token,
            "Content-Type": "application/octet-stream",
            "Content-Length": str(file_size)
        },
        method="POST"
    )
    with urllib.request.urlopen(req, timeout=300) as resp:
        resp.read()

send_event("FILE_STORAGE", "COMPLETED", "Saved to MediaX private storage", 100.0)
shutil.rmtree(stage_dir, ignore_errors=True)
print(os.path.basename(final_file))
"""
}
