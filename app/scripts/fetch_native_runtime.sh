#!/usr/bin/env bash
set -euo pipefail

# Reproducible fetcher for genuine Android ARM64 Bionic native runtime components:
# - FFmpeg, FFprobe, Python 3.12, QuickJS, and their shared-library archives from
#   Maven Central: io.github.junkfood02.youtubedl-android:{library,ffmpeg}:0.18.1 (GPL-3.0)
# - Official yt-dlp zipapp verified against upstream SHA2-256SUMS from yt-dlp/yt-dlp releases.

YTDL_ANDROID_VER="${YTDL_ANDROID_VER:-0.18.1}"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

JNI_DIR="app/src/main/jniLibs/arm64-v8a"
RAW_DIR="app/src/main/res/raw"
mkdir -p "$JNI_DIR" "$RAW_DIR"

echo "Downloading youtubedl-android ${YTDL_ANDROID_VER} AARs from Maven Central..."
curl -fsSL -o "$WORK_DIR/library.aar" \
  "https://repo1.maven.org/maven2/io/github/junkfood02/youtubedl-android/library/${YTDL_ANDROID_VER}/library-${YTDL_ANDROID_VER}.aar"
curl -fsSL -o "$WORK_DIR/ffmpeg.aar" \
  "https://repo1.maven.org/maven2/io/github/junkfood02/youtubedl-android/ffmpeg/${YTDL_ANDROID_VER}/ffmpeg-${YTDL_ANDROID_VER}.aar"

unzip -q -o "$WORK_DIR/library.aar" "jni/arm64-v8a/*" "res/raw/ytdlp" -d "$WORK_DIR/out"
unzip -q -o "$WORK_DIR/ffmpeg.aar" "jni/arm64-v8a/*" -d "$WORK_DIR/out"

cp "$WORK_DIR/out/jni/arm64-v8a/libffmpeg.so" "$JNI_DIR/libffmpeg.so"
cp "$WORK_DIR/out/jni/arm64-v8a/libffprobe.so" "$JNI_DIR/libffprobe.so"
cp "$WORK_DIR/out/jni/arm64-v8a/libpython.so" "$JNI_DIR/libpython3.so"
cp "$WORK_DIR/out/jni/arm64-v8a/libqjs.so" "$JNI_DIR/libqjs.so"
cp "$WORK_DIR/out/jni/arm64-v8a/libpython.zip.so" "$JNI_DIR/libpython.zip.so"
cp "$WORK_DIR/out/jni/arm64-v8a/libffmpeg.zip.so" "$JNI_DIR/libffmpeg.zip.so"

echo "Fetching latest official yt-dlp release + SHA2-256SUMS..."
LATEST_TAG=$(curl -fsSL "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest" \
  | python3 -c "import sys,json; print(json.load(sys.stdin)['tag_name'])")
curl -fsSL -o "$WORK_DIR/yt-dlp" \
  "https://github.com/yt-dlp/yt-dlp/releases/download/${LATEST_TAG}/yt-dlp"
curl -fsSL -o "$WORK_DIR/SHA2-256SUMS" \
  "https://github.com/yt-dlp/yt-dlp/releases/download/${LATEST_TAG}/SHA2-256SUMS"

EXPECTED=$(grep -E "  yt-dlp$" "$WORK_DIR/SHA2-256SUMS" | awk '{print $1}')
ACTUAL=$(sha256sum "$WORK_DIR/yt-dlp" | awk '{print $1}')
if [[ -z "$EXPECTED" || "$EXPECTED" != "$ACTUAL" ]]; then
  echo "ERROR: SHA-256 mismatch for yt-dlp ${LATEST_TAG} (expected=$EXPECTED actual=$ACTUAL)" >&2
  exit 1
fi
cp "$WORK_DIR/yt-dlp" "$RAW_DIR/ytdlp"
echo "Verified yt-dlp ${LATEST_TAG} (SHA-256: $ACTUAL)"

echo "Packaged SHA-256 checksums:"
sha256sum "$JNI_DIR"/* "$RAW_DIR/ytdlp"
