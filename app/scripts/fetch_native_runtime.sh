#!/usr/bin/env bash
set -euo pipefail

# Reproducible fetcher for genuine Android ARM64 Bionic native runtime components:
# - Self-contained static FFmpeg 9.0 & FFprobe 9.0 (Android NDK r28.2, API 28+, LGPL-2.1,
#   16 KB page-aligned, system-libs-only DT_NEEDED, zero libavdevice.so.61 dependency)
#   from https://github.com/hzw1199/Android-FFmpeg-Prebuilt
# - Python 3.12 launcher, QuickJS, and Python stdlib/libs archive from Maven Central:
#   io.github.junkfood02.youtubedl-android:library:0.18.1
# - Official yt-dlp zipapp verified against upstream SHA2-256SUMS from yt-dlp/yt-dlp releases.

FFMPEG_PREBUILT_REF="${FFMPEG_PREBUILT_REF:-main}"
FFMPEG_VERSION_DIR="${FFMPEG_VERSION_DIR:-ffmpeg-9.0}"
YTDL_ANDROID_VER="${YTDL_ANDROID_VER:-0.18.1}"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

JNI_DIR="app/src/main/jniLibs/arm64-v8a"
RAW_DIR="app/src/main/res/raw"
mkdir -p "$JNI_DIR" "$RAW_DIR"

echo "Downloading static Android ARM64 Bionic ${FFMPEG_VERSION_DIR} (NDK r28, 16KB aligned, LGPL-2.1)..."
curl -fsSL -o "$JNI_DIR/libffmpeg.so" \
  "https://raw.githubusercontent.com/hzw1199/Android-FFmpeg-Prebuilt/${FFMPEG_PREBUILT_REF}/${FFMPEG_VERSION_DIR}/bin/ffmpeg"
curl -fsSL -o "$JNI_DIR/libffprobe.so" \
  "https://raw.githubusercontent.com/hzw1199/Android-FFmpeg-Prebuilt/${FFMPEG_PREBUILT_REF}/${FFMPEG_VERSION_DIR}/bin/ffprobe"
chmod 755 "$JNI_DIR/libffmpeg.so" "$JNI_DIR/libffprobe.so"
# Remove legacy dynamic FFmpeg archive if present
rm -f "$JNI_DIR/libffmpeg.zip.so"

echo "Downloading youtubedl-android library ${YTDL_ANDROID_VER} AAR from Maven Central (Python 3.12 + QuickJS)..."
curl -fsSL -o "$WORK_DIR/library.aar" \
  "https://repo1.maven.org/maven2/io/github/junkfood02/youtubedl-android/library/${YTDL_ANDROID_VER}/library-${YTDL_ANDROID_VER}.aar"
unzip -q -o "$WORK_DIR/library.aar" "jni/arm64-v8a/*" -d "$WORK_DIR/out"

cp "$WORK_DIR/out/jni/arm64-v8a/libpython.so" "$JNI_DIR/libpython3.so"
cp "$WORK_DIR/out/jni/arm64-v8a/libqjs.so" "$JNI_DIR/libqjs.so"
cp "$WORK_DIR/out/jni/arm64-v8a/libpython.zip.so" "$JNI_DIR/libpython.zip.so"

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
