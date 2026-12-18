package com.mediax.downloader.termux

/**
 * Predefined, application-controlled scripts executed via Termux RUN_COMMAND.
 * Untrusted user inputs (URLs, format selectors, filenames) are NEVER interpolated into shell or python strings;
 * they are passed exclusively as positional arguments via RUN_COMMAND_ARGUMENTS.
 */
object TermuxScripts {

    /**
     * Probes Termux environment, architecture, python3, exact /data/data/com.termux/files/usr/bin/yt-dlp,
     * ffmpeg, and ffprobe. Captures exact paths, clean version lines, and executable exit codes,
     * ending with PROBE_COMPLETE=1.
     */
    const val PROBE_ENVIRONMENT_SH = """
        export PATH="/data/data/com.termux/files/usr/bin:${'$'}HOME/.local/bin:${'$'}PATH"
        echo "ARCH=$(uname -m 2>/dev/null || echo unknown)"
        if [ -x "/data/data/com.termux/files/usr/bin/python3" ]; then
            PYTHON_PATH="/data/data/com.termux/files/usr/bin/python3"
        else
            PYTHON_PATH=$(command -v python3 2>/dev/null || true)
        fi
        echo "PYTHON_PATH=${'$'}PYTHON_PATH"
        if [ -n "${'$'}PYTHON_PATH" ]; then
            PYTHON_OUT=$("${'$'}PYTHON_PATH" --version 2>&1)
            echo "PYTHON_RC=$?"
            echo "PYTHON_VER=$(printf '%s\n' "${'$'}PYTHON_OUT" | tail -n 1)"
            BS4_OK=$("${'$'}PYTHON_PATH" -c "import bs4; print(1)" 2>/dev/null || echo 0)
            REQ_OK=$("${'$'}PYTHON_PATH" -c "import requests; print(1)" 2>/dev/null || echo 0)
            echo "BS4_OK=${'$'}BS4_OK"
            echo "REQUESTS_OK=${'$'}REQ_OK"
        fi
        if [ -x "/data/data/com.termux/files/usr/bin/yt-dlp" ]; then
            YTDLP="/data/data/com.termux/files/usr/bin/yt-dlp"
        else
            YTDLP=$(command -v yt-dlp 2>/dev/null || true)
        fi
        echo "YTDLP_PATH=${'$'}YTDLP"
        if [ -n "${'$'}YTDLP" ]; then
            YTDLP_OUT=$("${'$'}YTDLP" --version 2>&1)
            YTDLP_RC=$?
            YTDLP_VER=$(printf '%s\n' "${'$'}YTDLP_OUT" | grep -vE '^(WARNING|DeprecationWarning):' | tail -n 1)
            if [ -z "${'$'}YTDLP_VER" ] && [ -n "${'$'}PYTHON_PATH" ]; then
                YTDLP_VER=$("${'$'}PYTHON_PATH" -c "import yt_dlp.version; print(yt_dlp.version.__version__)" 2>/dev/null || true)
            fi
            echo "YTDLP_RC=${'$'}YTDLP_RC"
            echo "YTDLP_VER=${'$'}YTDLP_VER"
        fi
        if [ -x "/data/data/com.termux/files/usr/bin/ffmpeg" ]; then
            FFMPEG="/data/data/com.termux/files/usr/bin/ffmpeg"
        else
            FFMPEG=$(command -v ffmpeg 2>/dev/null || true)
        fi
        echo "FFMPEG_PATH=${'$'}FFMPEG"
        if [ -n "${'$'}FFMPEG" ]; then
            FFMPEG_OUT=$("${'$'}FFMPEG" -version 2>&1)
            echo "FFMPEG_RC=$?"
            echo "FFMPEG_VER=$(printf '%s\n' "${'$'}FFMPEG_OUT" | head -n 1)"
        fi
        if [ -x "/data/data/com.termux/files/usr/bin/ffprobe" ]; then
            FFPROBE="/data/data/com.termux/files/usr/bin/ffprobe"
        else
            FFPROBE=$(command -v ffprobe 2>/dev/null || true)
        fi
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
        if [ -x "/data/data/com.termux/files/usr/bin/$binaryName" ]; then
            TOOL_PATH="/data/data/com.termux/files/usr/bin/$binaryName"
        else
            TOOL_PATH=$(command -v $binaryName 2>/dev/null || true)
        fi
        echo "${keyPrefix}_PATH=${'$'}TOOL_PATH"
        if [ -n "${'$'}TOOL_PATH" ]; then
            TOOL_OUT=$("${'$'}TOOL_PATH" $versionArg 2>&1)
            TOOL_RC=$?
            TOOL_VER=$(printf '%s\n' "${'$'}TOOL_OUT" | grep -vE '^(WARNING|DeprecationWarning):' | head -n 1)
            echo "${keyPrefix}_RC=${'$'}TOOL_RC"
            echo "${keyPrefix}_VER=${'$'}TOOL_VER"
        fi
        echo "PROBE_COMPLETE=1"
    """.trimIndent()

    /**
     * Python helper executed with positional args:
     * argv[1]=port, argv[2]=token, argv[3]=ytdlpPath, argv[4]=url, argv[5]=ffprobePath (optional), argv[6..]=extraUrls (optional)
     * Enforces URL validation, exact yt-dlp executable usage, KVS + generic HTML5/embed extraction,
     * strict identified-media-URL verification, clear unsupported-site detection, and full verbose logging on failure.
     */
    const val EXTRACT_METADATA_PY = """
import sys, os, re, json, subprocess, urllib.request, urllib.parse, urllib.error
from html.parser import HTMLParser
from concurrent.futures import ThreadPoolExecutor, as_completed

port, token, ytdlp, url = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
ffprobe_path = sys.argv[5] if len(sys.argv) > 5 else ""
extra_candidates = [u for u in sys.argv[6:] if u.startswith(("http://", "https://"))]

UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
AD_HOSTS = ("doubleclick.net", "googlesyndication.com", "googletagmanager.com", "google-analytics.com", "facebook.com/tr", "connect.facebook.net")
NON_MEDIA_EXTS = (".html", ".htm", ".php", ".asp", ".aspx", ".jsp", ".jpg", ".jpeg", ".png", ".webp", ".gif", ".svg", ".css", ".js", ".mhtml")
MEDIA_EXT_RE = re.compile(r"\.(mp4|m3u8|mpd|webm|mov|m4v|mkv)(?:[/\?#]|${'$'})", re.I)
INLINE_URL_RE = re.compile(r"https?:\\?/\\?/[^\"'<>\s\\]+?\.(?:mp4|m3u8|mpd|webm|mov|m4v)(?:[/?][^\"'<>\s\\]*)?", re.I)
RES_HINT_RE = re.compile(r"(?:^|[^\d])(2160|1440|1080|720|540|480|360|240|144)p?(?:[^\d]|${'$'})", re.I)

verbose_logs = []

def vlog(msg):
    if msg:
        verbose_logs.append(str(msg))

def is_valid_http_url(candidate):
    if not candidate or not isinstance(candidate, str):
        return False
    c = candidate.strip()
    if any(ch.isspace() or ord(ch) < 32 for ch in c):
        return False
    try:
        p = urllib.parse.urlparse(c)
        return p.scheme.lower() in ("http", "https") and bool(p.netloc) and "." in (p.hostname or "")
    except Exception:
        return False

def is_playable_media_url(candidate):
    if not is_valid_http_url(candidate):
        return False
    lower_path = urllib.parse.urlparse(candidate.strip()).path.lower()
    return not any(lower_path.endswith(ext) for ext in NON_MEDIA_EXTS)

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

def emit_verbose_log():
    text = "\n".join(verbose_logs).strip()
    if not text:
        return
    try:
        post("/verbose_log", text.encode("utf-8"))
    except Exception:
        pass
    sys.stderr.write(text + "\n")

if not is_valid_http_url(url):
    vlog(f"MEDIAX_ERROR_CODE=INVALID_URL\nERROR: Invalid HTTP/HTTPS URL rejected before invoking yt-dlp: {url!r}")
    emit_verbose_log()
    send_event("YTDLP_EXTRACTION", "FAILED", "Invalid URL rejected before yt-dlp")
    sys.exit(2)

if not os.path.isfile(ytdlp) or not os.access(ytdlp, os.X_OK):
    vlog(f"ERROR: Expected Termux yt-dlp executable missing or not executable: {ytdlp}")
    emit_verbose_log()
    send_event("YTDLP_EXTRACTION", "FAILED", f"yt-dlp missing at {ytdlp}")
    sys.exit(3)

vlog(f"[mediax] executable={ytdlp}")
vlog(f"[mediax] target_url={url}")

def run_ytdlp_json(target_url, timeout_s=45, referer=None, verbose=False):
    if not is_valid_http_url(target_url):
        return None, f"Invalid candidate URL skipped: {target_url}"
    cmd = [ytdlp]
    cmd.append("-v" if verbose else "--no-warnings")
    cmd += ["--dump-single-json", "--no-check-formats", "--yes-playlist", "--user-agent", UA]
    if referer and is_valid_http_url(referer):
        cmd += ["--referer", referer]
    cmd += ["--", target_url]
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout_s)
        err_text = (proc.stderr or "").strip()
        if verbose or proc.returncode != 0:
            vlog(f"[yt-dlp cmd] {' '.join(cmd)}")
            vlog(f"[yt-dlp rc={proc.returncode}]")
            if err_text:
                vlog(err_text)
        if proc.returncode == 0 and proc.stdout and proc.stdout.strip():
            return json.loads(proc.stdout.strip()), err_text
        return None, err_text
    except Exception as exc:
        msg = f"yt-dlp invocation error for {target_url}: {exc}"
        vlog(msg)
        return None, msg

def probe_height_ffprobe(media_url, referer=None):
    if not ffprobe_path or not is_valid_http_url(media_url):
        return None, None, None
    try:
        cmd = [ffprobe_path, "-v", "quiet", "-print_format", "json", "-show_streams", "-show_format"]
        hdrs = f"User-Agent: {UA}\r\n"
        if referer and is_valid_http_url(referer):
            hdrs += f"Referer: {referer}\r\n"
        cmd += ["-headers", hdrs, media_url]
        p = subprocess.run(cmd, capture_output=True, text=True, timeout=10)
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
        if "." + ext in lower:
            return "mp4" if ext in ("m3u8", "mpd") else ext
    return "mp4"

def fetch_webpage_or_probe_direct(page_url):
    headers = {
        "User-Agent": UA,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Accept-Language": "en-US,en;q=0.9"
    }
    try:
        import requests
        r = requests.get(page_url, headers=headers, timeout=15, allow_redirects=True, stream=True)
        ctype = (r.headers.get("Content-Type") or "").lower()
        vlog(f"[http] GET {r.url} status={r.status_code} content-type={ctype}")
        if r.status_code in (401, 403):
            return r.url, "", ctype, r.status_code
        if r.status_code >= 400:
            return r.url, "", ctype, r.status_code
        if ctype.startswith(("video/", "audio/")) or "mpegurl" in ctype or "dash+xml" in ctype:
            r.close()
            return r.url, "", ctype, r.status_code
        chunks = []
        total = 0
        for chunk in r.iter_content(chunk_size=32768):
            if chunk:
                chunks.append(chunk)
                total += len(chunk)
                if total >= 2 * 1024 * 1024:
                    break
        raw = b"".join(chunks).decode(r.encoding or "utf-8", errors="replace")
        if "html" in ctype or "<html" in raw[:1024].lower() or "<video" in raw.lower() or "flashvars" in raw.lower():
            return r.url, raw, ctype, r.status_code
        return r.url, "", ctype, r.status_code
    except ImportError:
        pass
    except Exception as exc:
        vlog(f"[http requests error] {exc}")

    try:
        req = urllib.request.Request(page_url, headers=headers)
        with urllib.request.urlopen(req, timeout=15) as resp:
            ctype = (resp.headers.get("Content-Type") or "").lower()
            code = getattr(resp, "status", 200)
            vlog(f"[http urllib] GET {resp.geturl()} status={code} content-type={ctype}")
            if ctype.startswith(("video/", "audio/")) or "mpegurl" in ctype or "dash+xml" in ctype:
                return resp.geturl(), "", ctype, code
            raw = resp.read(2 * 1024 * 1024).decode("utf-8", errors="replace")
            if "html" in ctype or "<html" in raw[:1024].lower() or "<video" in raw.lower() or "flashvars" in raw.lower():
                return resp.geturl(), raw, ctype, code
            return resp.geturl(), "", ctype, code
    except urllib.error.HTTPError as he:
        vlog(f"[http urllib error] status={he.code} reason={he.reason}")
        return page_url, "", "", he.code
    except Exception as exc:
        vlog(f"[http urllib error] {exc}")
        return page_url, "", "", 0

def extract_kvs_and_player_configs(base_url, html_text):
    kvs_sources = []
    embed_candidates = []
    seen_urls = set()

    def add_kvs_source(raw_u, hint=""):
        if not raw_u or "function/0/" in raw_u:
            return
        cleaned = raw_u.replace("\\/", "/").strip()
        full = urllib.parse.urljoin(base_url, cleaned)
        if is_playable_media_url(full) and full not in seen_urls:
            seen_urls.add(full)
            kvs_sources.append({"url": full, "hint": hint})

    def add_embed(raw_u):
        if not raw_u:
            return
        full = urllib.parse.urljoin(base_url, raw_u.replace("\\/", "/").strip())
        if is_valid_http_url(full) and not any(ad in full.lower() for ad in AD_HOSTS) and full not in seen_urls:
            seen_urls.add(full)
            embed_candidates.append(full)

    # KVS flashvars: video_url, video_alt_url, video_alt_url2, video_alt_url3 + *_text labels
    kv_pairs = {}
    for m in re.finditer(r"([a-zA-Z0-9_]+)\s*:\s*['\"]([^'\"]+)['\"]", html_text):
        kv_pairs[m.group(1)] = m.group(2)

    for key in ("video_url", "video_alt_url", "video_alt_url2", "video_alt_url3", "video_alt_url4", "hd_url", "sd_url"):
        val = kv_pairs.get(key)
        if val:
            label = kv_pairs.get(key + "_text", "") or kv_pairs.get(key + "_label", "") or key
            add_kvs_source(val, label)

    if "kt_player" in html_text or "flashvars" in html_text:
        for m in re.finditer(r"https?://[^'\"\s<>]+?/get_file/[^'\"\s<>]+", html_text):
            add_kvs_source(m.group(0), "KVS direct")
        for m in re.finditer(r"(?:src|href|value)\s*=\s*['\"]([^'\"]*?/embed/\d+[^'\"]*)['\"]", html_text, re.I):
            add_embed(m.group(1))
        for m in re.finditer(r"https?://[^'\"\s<>]+?/embed/\d+[^'\"\s<>]*", html_text, re.I):
            add_embed(m.group(0))

    # Video.js data-setup JSON & JWPlayer sources
    for m in re.finditer(r"data-setup\s*=\s*['\"](\{.*?\})['\"]", html_text, re.I | re.S):
        try:
            ds = json.loads(m.group(1).replace("&quot;", "\""))
            for s in ds.get("sources") or []:
                if isinstance(s, dict) and s.get("src"):
                    add_kvs_source(s["src"], s.get("label") or s.get("res") or "")
        except Exception:
            pass

    for m in re.finditer(r"(?:file|src|hls|mp4)\s*:\s*['\"](https?://[^'\"\s]+?\.(?:mp4|m3u8|mpd|webm)[^'\"\s]*)['\"]", html_text, re.I):
        add_kvs_source(m.group(1), "")

    if kvs_sources or embed_candidates:
        vlog(f"[player_extract] kvs_sources={len(kvs_sources)} embed_candidates={len(embed_candidates)}")
    return kvs_sources, embed_candidates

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
        if raw.startswith(("javascript:", "data:", "blob:")):
            return None
        u = urllib.parse.urljoin(self.base_url, raw)
        return u if is_valid_http_url(u) else None

    def handle_starttag(self, tag, attrs_list):
        t = tag.lower()
        attrs = {k.lower(): (v or "") for k, v in attrs_list}
        if t == "title":
            self.in_title = True
        elif t == "script" and "ld+json" in attrs.get("type", "").lower():
            self.in_ld = True
            self.ld_buf = []
        elif t == "video":
            src = self.resolve(attrs.get("src") or attrs.get("data-src") or attrs.get("data-video-src") or attrs.get("data-video") or attrs.get("data-hls") or attrs.get("data-mp4"))
            poster = self.resolve(attrs.get("poster"))
            title = attrs.get("title") or attrs.get("aria-label") or ""
            self.cur_video = {"title": title, "poster": poster, "sources": []}
            if src:
                self.cur_video["sources"].append({"url": src, "hint": title})
            self.videos.append(self.cur_video)
        elif t == "source":
            src = self.resolve(attrs.get("src") or attrs.get("data-src") or attrs.get("data-file"))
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
        if is_valid_http_url(u) and not any(ad in u.lower() for ad in AD_HOSTS):
            if u not in seen_standalone:
                seen_standalone.add(u)
                standalone_urls.append(u)

    kvs_sources, kvs_embeds = extract_kvs_and_player_configs(base_url, html_text)
    if kvs_sources:
        video_groups.append({"title": "", "poster": None, "sources": kvs_sources})
    for emb in kvs_embeds:
        add_standalone(emb)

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
            return u if is_valid_http_url(u) else None

        for v in soup.find_all("video"):
            sources = []
            v_src = resolve(v.get("src") or v.get("data-src") or v.get("data-video-src") or v.get("data-video") or v.get("data-hls") or v.get("data-mp4"))
            v_title = (v.get("title") or v.get("aria-label") or "").strip()
            if not v_title:
                fig = v.find_parent("figure")
                if fig and fig.find("figcaption"):
                    v_title = fig.find("figcaption").get_text(strip=True)
            v_poster = resolve(v.get("poster"))
            if v_src:
                sources.append({"url": v_src, "hint": v_title})
            for s in v.find_all("source"):
                s_src = resolve(s.get("src") or s.get("data-src") or s.get("data-file"))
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
        video_groups.extend([v for v in p.videos if v["sources"]])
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

def format_has_media_url(fmt, entry):
    for key in ("_mediax_direct_url", "url", "manifest_url", "fragment_base_url"):
        val = fmt.get(key)
        if isinstance(val, str) and is_playable_media_url(val):
            return True
    frags = fmt.get("fragments")
    if isinstance(frags, list) and frags:
        first_frag = frags[0] if isinstance(frags[0], dict) else {}
        if is_valid_http_url(first_frag.get("url")):
            return True
    for key in ("url", "manifest_url"):
        val = entry.get(key)
        if isinstance(val, str) and is_playable_media_url(val):
            return True
    return False

def has_identified_media_url(entry):
    if not isinstance(entry, dict):
        return False
    fmts = entry.get("formats")
    if isinstance(fmts, list) and fmts:
        for f in fmts:
            if not isinstance(f, dict):
                continue
            ext = (f.get("ext") or "").lower()
            if ext in ("mhtml", "jpg", "jpeg", "png", "webp"):
                continue
            if f.get("vcodec") == "none" and f.get("acodec") == "none":
                continue
            if format_has_media_url(f, entry):
                return True
        return False
    for key in ("url", "manifest_url"):
        val = entry.get(key)
        if isinstance(val, str) and is_playable_media_url(val):
            return True
    return False

def build_synthetic_entry_for_video_group(idx, group, page_url, page_title):
    title = group.get("title") or (f"{page_title} - Video {idx + 1}" if page_title else f"HTML Video {idx + 1}")
    if page_title and not group.get("title") and idx == 0:
        title = page_title
    poster = group.get("poster")
    sources = group.get("sources") or []
    dedup_sources = []
    seen_u = set()
    for s in sources:
        if is_playable_media_url(s.get("url")) and s["url"] not in seen_u:
            seen_u.add(s["url"])
            dedup_sources.append(s)

    if not dedup_sources:
        return None

    if len(dedup_sources) == 1:
        single_url = dedup_sources[0]["url"]
        info, _ = run_ytdlp_json(single_url, timeout_s=25, referer=page_url)
        if info and has_identified_media_url(info):
            if not info.get("title") or info.get("title") == urllib.parse.urlparse(single_url).path.split("/")[-1]:
                if group.get("title") or page_title:
                    info["title"] = group.get("title") or page_title
            if poster and not info.get("thumbnail"):
                info["thumbnail"] = poster
            fmts = info.get("formats") or []
            if len(fmts) == 1 and not fmts[0].get("height"):
                w, h, dur = probe_height_ffprobe(single_url, referer=page_url)
                if h:
                    fmts[0]["width"] = w
                    fmts[0]["height"] = h
                elif guess_height(single_url, dedup_sources[0].get("hint", "")):
                    fmts[0]["height"] = guess_height(single_url, dedup_sources[0].get("hint", ""))
                if dur and not info.get("duration"):
                    info["duration"] = dur
            return info

    formats = []
    best_dur = None
    for s_idx, src in enumerate(dedup_sources):
        su = src["url"]
        hint = src.get("hint", "")
        h = guess_height(su, hint)
        w = None
        if not h:
            w, h, dur = probe_height_ffprobe(su, referer=page_url)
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
            "format_note": hint or (f"{h}p" if h else "Direct Stream"),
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
        return [e for e in info["entries"] if isinstance(e, dict) and has_identified_media_url(e)]
    return [info] if has_identified_media_url(info) else []

def entry_identity(e):
    return (e.get("webpage_url") or e.get("original_url") or e.get("url") or "").strip()

send_event("YTDLP_EXTRACTION", "RUNNING", "Scanning URL with yt-dlp and media discovery")
native_info, native_stderr = run_ytdlp_json(url, timeout_s=60, verbose=False)
native_entries = collect_entries_from_ytdlp(native_info)
native_extractor = (native_info or {}).get("extractor_key") or (native_info or {}).get("extractor") or ""

is_direct_media_url = bool(MEDIA_EXT_RE.search(url))
should_scan_html = (not is_direct_media_url) and (
    not native_entries or
    (len(native_entries) <= 1 and native_extractor.lower() in ("", "generic", "html5")) or
    len(extra_candidates) > 0
)

all_entries = []
seen_identities = set()
page_title = (native_info or {}).get("title") or ""
http_status = 0
final_url = url
html_text = ""
content_type = ""

if native_entries and (len(native_entries) > 1 or native_extractor.lower() not in ("", "generic")):
    for e in native_entries:
        ident = entry_identity(e)
        if ident:
            seen_identities.add(ident)
        all_entries.append(e)

if should_scan_html:
    final_url, html_text, content_type, http_status = fetch_webpage_or_probe_direct(url)
    # Handle URLs without .mp4 extension whose HTTP response is directly video/audio/HLS/DASH
    if not html_text and http_status in (0, 200) and (
        content_type.startswith(("video/", "audio/")) or "mpegurl" in content_type or "dash+xml" in content_type
    ):
        w, h, dur = probe_height_ffprobe(final_url)
        if h or w or content_type.startswith("video/") or "mpegurl" in content_type or "dash+xml" in content_type:
            direct_entry = build_synthetic_entry_for_video_group(
                0,
                {"title": os.path.basename(urllib.parse.urlparse(final_url).path) or "Direct Media", "poster": None, "sources": [{"url": final_url, "hint": content_type}]},
                final_url,
                ""
            )
            if direct_entry and has_identified_media_url(direct_entry):
                all_entries.append(direct_entry)

    html_title, video_groups, standalone_urls = ("", [], [])
    if html_text:
        html_title, video_groups, standalone_urls = parse_html_candidates(final_url, html_text)
        if html_title and not page_title:
            page_title = html_title

    for ec in extra_candidates:
        if is_valid_http_url(ec) and ec not in standalone_urls:
            standalone_urls.append(ec)

    group_urls = set()
    for g in video_groups:
        for s in g["sources"]:
            group_urls.add(s["url"])

    probe_urls = [u for u in standalone_urls if u not in group_urls and u != url and u != final_url][:20]

    for idx, g in enumerate(video_groups[:20]):
        entry = build_synthetic_entry_for_video_group(idx, g, final_url, page_title)
        if entry and has_identified_media_url(entry):
            ident = entry_identity(entry)
            if not ident or ident not in seen_identities or entry.get("extractor_key") == "HTML5":
                if ident and entry.get("extractor_key") != "HTML5":
                    seen_identities.add(ident)
                all_entries.append(entry)

    if probe_urls:
        with ThreadPoolExecutor(max_workers=4) as pool:
            futures = {pool.submit(run_ytdlp_json, cand, 25, final_url, False): cand for cand in probe_urls}
            for fut in as_completed(futures):
                cand_url = futures[fut]
                c_info, _ = fut.result()
                for ce in collect_entries_from_ytdlp(c_info):
                    ident = entry_identity(ce) or cand_url
                    if ident not in seen_identities:
                        seen_identities.add(ident)
                        fmts = ce.get("formats") or []
                        if len(fmts) == 1 and not fmts[0].get("height"):
                            w, h, dur = probe_height_ffprobe(cand_url, referer=final_url)
                            if h:
                                fmts[0]["width"] = w
                                fmts[0]["height"] = h
                            if dur and not ce.get("duration"):
                                ce["duration"] = dur
                        all_entries.append(ce)

if not all_entries and native_entries:
    all_entries.extend(native_entries)

# Strict Requirement 8 guard: NEVER succeed unless >= 1 entry has an identified playable media URL
all_entries = [e for e in all_entries if has_identified_media_url(e)]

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
    send_event("YTDLP_EXTRACTION", "COMPLETED", f"Extracted {len(all_entries)} media item(s)", 100.0)
else:
    # Capture complete verbose logs on extraction failure (Requirement 3)
    if not any("[yt-dlp cmd] " in line and " -v " in line for line in verbose_logs):
        run_ytdlp_json(url, timeout_s=45, verbose=True)

    joined_lower = "\n".join(verbose_logs).lower()
    if http_status in (401, 403) or "http error 401" in joined_lower or "http error 403" in joined_lower or "login" in joined_lower or "sign in" in joined_lower:
        vlog("MEDIAX_ERROR_CODE=AUTH_REQUIRED")
    elif "drm" in joined_lower or "widevine" in joined_lower or "playready" in joined_lower:
        vlog("MEDIAX_ERROR_CODE=DRM_PROTECTED")
    elif http_status in (404, 410) or "http error 404" in joined_lower or "video unavailable" in joined_lower:
        vlog("MEDIAX_ERROR_CODE=VIDEO_NOT_FOUND")
    elif "unsupported url" in joined_lower or "no video could be found" in joined_lower or "no video formats found" in joined_lower or "unable to extract" in joined_lower or (html_text and http_status == 200):
        vlog("MEDIAX_ERROR_CODE=UNSUPPORTED_WEBSITE")
    elif "timed out" in joined_lower or "unable to resolve" in joined_lower or "name or service not known" in joined_lower:
        vlog("MEDIAX_ERROR_CODE=NETWORK_FAILURE")
    else:
        vlog("MEDIAX_ERROR_CODE=UNSUPPORTED_WEBSITE")

    emit_verbose_log()
    send_event("YTDLP_EXTRACTION", "FAILED", "No downloadable video URL identified")
    sys.exit(1)
"""

    /**
     * Python helper executed with positional args:
     * argv[1]=port, argv[2]=token, argv[3]=ytdlpPath, argv[4]=ffmpegPath, argv[5]=ffprobePath,
     * argv[6]=taskId, argv[7]=url, argv[8]=formatSelector, argv[9]=mergeOrAudioExt,
     * argv[10]=mode (VIDEO_AUDIO|VIDEO_ONLY|AUDIO_ONLY), argv[11]=refererUrl (optional)
     */
    const val DOWNLOAD_PIPELINE_PY = """
import sys, os, re, json, glob, shutil, subprocess, urllib.request, urllib.parse

port, token, ytdlp, ffmpeg, ffprobe, task_id, url, fmt_sel, target_ext, mode = sys.argv[1:11]
referer_url = sys.argv[11] if len(sys.argv) > 11 else ""
UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

def is_valid_http_url(candidate):
    if not candidate or any(ch.isspace() or ord(ch) < 32 for ch in candidate):
        return False
    try:
        p = urllib.parse.urlparse(candidate.strip())
        return p.scheme.lower() in ("http", "https") and bool(p.netloc) and "." in (p.hostname or "")
    except Exception:
        return False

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

if not is_valid_http_url(url):
    msg = f"MEDIAX_ERROR_CODE=INVALID_URL\nERROR: Invalid download URL rejected: {url!r}"
    try:
        post("/verbose_log", msg.encode("utf-8"))
    except Exception:
        pass
    sys.stderr.write(msg + "\n")
    sys.exit(2)

if not os.path.isfile(ytdlp) or not os.access(ytdlp, os.X_OK):
    msg = f"ERROR: Expected Termux yt-dlp executable missing or not executable: {ytdlp}"
    try:
        post("/verbose_log", msg.encode("utf-8"))
    except Exception:
        pass
    sys.stderr.write(msg + "\n")
    sys.exit(3)

stage_dir = os.path.expanduser(f"~/.cache/mediax/{task_id}")
os.makedirs(stage_dir, exist_ok=True)
out_tpl = os.path.join(stage_dir, "media.%(ext)s")

prog_re = re.compile(r"\[download\]\s+(\d+(?:\.\d+)?)%\s+of\s+~?\s*([^\s]+)\s+at\s+([^\s]+)\s+ETA\s+([^\s]+)")
current_stage = "AUDIO_DOWNLOAD" if mode == "AUDIO_ONLY" else "VIDEO_DOWNLOAD"
send_event(current_stage, "RUNNING", "Starting yt-dlp download")

cmd = [ytdlp, "--newline", "--verbose", "--continue", "--user-agent", UA]
if ffmpeg:
    cmd += ["--ffmpeg-location", os.path.dirname(ffmpeg)]
if referer_url and is_valid_http_url(referer_url):
    cmd += ["--referer", referer_url]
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
    if len(stderr_lines) > 200:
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
        send_event(current_stage, "RUNNING", "Receiving media stream", None, None, None, line)

rc = proc.wait()
if rc != 0:
    full_log = "\n".join(stderr_lines)
    try:
        post("/verbose_log", full_log.encode("utf-8"))
    except Exception:
        pass
    sys.stderr.write(full_log + "\n")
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
