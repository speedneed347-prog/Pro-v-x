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
     * argv[1]=port, argv[2]=token, argv[3]=ytdlpPath, argv[4]=url
     * Runs yt-dlp --dump-single-json and streams full JSON payload over 127.0.0.1 IPC.
     */
    const val EXTRACT_METADATA_PY = """
import sys, json, subprocess, urllib.request

port, token, ytdlp, url = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]

def post(path, data_bytes):
    req = urllib.request.Request(
        f"http://127.0.0.1:{port}{path}",
        data=data_bytes,
        headers={"X-MediaX-Token": token, "Content-Type": "application/octet-stream"},
        method="POST"
    )
    with urllib.request.urlopen(req, timeout=15) as resp:
        resp.read()

def send_event(stage, status, message, progress=None):
    payload = json.dumps({"stage": stage, "status": status, "message": message, "progress": progress}).encode("utf-8")
    try:
        post("/event", payload)
    except Exception:
        pass

send_event("YTDLP_EXTRACTION", "RUNNING", "Running yt-dlp metadata extraction")
cmd = [ytdlp, "--dump-single-json", "--no-warnings", "--no-check-formats", "--yes-playlist", "--", url]
proc = subprocess.run(cmd, capture_output=True, text=True)
if proc.stdout:
    post("/metadata", proc.stdout.encode("utf-8"))
if proc.stderr:
    sys.stderr.write(proc.stderr)
if proc.returncode != 0:
    send_event("YTDLP_EXTRACTION", "FAILED", "yt-dlp metadata extraction failed")
    sys.exit(proc.returncode)
send_event("YTDLP_EXTRACTION", "COMPLETED", "Extracted media formats", 100.0)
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
