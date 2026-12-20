# Packaged Native ARM64 Android Runtime

MediaX packages genuine **Android ARM64 Bionic PIE** CLI executables and runtime archives directly inside the APK. Executables run via `ProcessBuilder` from read-only `applicationInfo.nativeLibraryDir` (never `System.loadLibrary()`, never executing ELF binaries from writable `files/`).

## Packaged Components

| File | Origin | Version | License | Role |
|---|---|---|---|---|
| `app/src/main/jniLibs/arm64-v8a/libffmpeg.so` | `hzw1199/Android-FFmpeg-Prebuilt` (`ffmpeg-9.0/bin/ffmpeg`) | FFmpeg 9.0 (NDK r28.2, API 28+) | LGPL-2.1 | Self-contained static FFmpeg CLI executable (`ET_DYN` PIE, `EM_AARCH64`, `/system/bin/linker64`, 16 KB aligned, Android system libs only) |
| `app/src/main/jniLibs/arm64-v8a/libffprobe.so` | `hzw1199/Android-FFmpeg-Prebuilt` (`ffmpeg-9.0/bin/ffprobe`) | FFprobe 9.0 (NDK r28.2, API 28+) | LGPL-2.1 | Self-contained static FFprobe CLI executable (`ET_DYN` PIE, `EM_AARCH64`, `/system/bin/linker64`, 16 KB aligned, Android system libs only) |
| `app/src/main/jniLibs/arm64-v8a/libpython3.so` | `io.github.junkfood02.youtubedl-android:library:0.18.1` (`libpython.so`) | Python 3.12 | GPL-3.0 / PSF | Python 3.12 CLI launcher (`ET_DYN` PIE, `EM_AARCH64`, `/system/bin/linker64`, 16 KB aligned) |
| `app/src/main/jniLibs/arm64-v8a/libqjs.so` | `io.github.junkfood02.youtubedl-android:library:0.18.1` | QuickJS | MIT / GPL-3.0 | QuickJS runtime for yt-dlp JS challenges (`ET_DYN` PIE, `EM_AARCH64`, `/system/bin/linker64`, 16 KB aligned, Android system libs only) |
| `app/src/main/jniLibs/arm64-v8a/libpython.zip.so` | `io.github.junkfood02.youtubedl-android:library:0.18.1` | Python 3.12 + OpenSSL 3 + Cryptodome | PSF / Apache-2.0 / GPL-3.0 | Python stdlib, native extensions, `libpython3.12.so.1.0`, `libandroid-support.so`, `usr/etc/tls/cert.pem` (all ELFs 16 KB aligned) |
| `app/src/main/res/raw/ytdlp` | `yt-dlp/yt-dlp` GitHub Releases | `2026.12.12` | Unlicense | Official pure-Python `yt-dlp` zipapp (SHA-256 verified against upstream `SHA2-256SUMS`) |

## SHA-256 Checksums (Current Packaged Build)

```
9085507b0dc32643b4d6d084a7e7d3469ef17907a7ba15c22d3997ed09c932aa  app/src/main/jniLibs/arm64-v8a/libffmpeg.so
d8e929fcb2b3b5a1a7c8dc234f6d98834eaf8ff2ce408a85060a470b243e0bb5  app/src/main/jniLibs/arm64-v8a/libffprobe.so
7edecb6c9bd3a94456168d44911d8aea9f917bedef90c320a29500d92ac3eb62  app/src/main/jniLibs/arm64-v8a/libpython.zip.so
58ba29cfc5a6d88281c07b2b480fb1d8cce1b78f280b002347f792cfd9cf5901  app/src/main/jniLibs/arm64-v8a/libpython3.so
a0fe160a8cd76eec34132f945664856e96687d701e3b1ff28dff44ea1fad13bc  app/src/main/jniLibs/arm64-v8a/libqjs.so
64dc23fcd1838b1c085d20b4e60c63add7d8847f93348f58f28dc91ddf9a07cf  app/src/main/res/raw/ytdlp
```

## Android 15 (API 35) Linking & Compatibility Notes

- **Zero missing FFmpeg/FFprobe libraries:** `libffmpeg.so` and `libffprobe.so` are statically linked against FFmpeg's 7 core modules (`libavdevice`, `libavfilter`, `libavformat`, `libavcodec`, `libswresample`, `libswscale`, `libavutil`) with NO `DT_RUNPATH` and NO `libavdevice.so.61` dependency.
- Their `DT_NEEDED` entries contain **only** public Android OS system libraries: `libm.so`, `libandroid.so`, `libcamera2ndk.so`, `libmediandk.so`, `libz.so`, `libdl.so`, `libc.so`.
- All 4 top-level executables (`libffmpeg.so`, `libffprobe.so`, `libpython3.so`, `libqjs.so`) and all dynamic libraries inside `libpython.zip.so` have `PT_LOAD` alignment `0x4000` (16 KB) for full Android 15+ 16 KB page-size compatibility.
- The legacy `libffmpeg.zip.so` (which contained Termux-linked shared libraries and 5 4KB-aligned `libwebp*.so` helpers) has been removed.
- **LGPL-2.1 codec note:** The static LGPL-2.1 FFmpeg 9.0 build includes built-in encoders/decoders (`aac`, `flac`, `alac`, `pcm_s16le`, `mpeg4`, `h264_mediacodec`, `hevc_mediacodec`, `mp4`/`mkv`/`webm`/`m4a`/`wav`, `lavfi`, `-c copy`) but does not include GPL external encoders (`libx264`, `libmp3lame`). For MP3 encoding, use Termux mode or choose M4A (AAC) in Native mode.
- `RuntimeBundleExtractor` unpacks `libpython.zip.so` into `files/runtime/packages/python/` while preserving POSIX symlinks (with file-copy fallback) and marks directories traversable for `/system/bin/linker64`.
- `android:extractNativeLibs="true"` and `packaging.jniLibs.useLegacyPackaging = true` are enabled so binaries extract into `applicationInfo.nativeLibraryDir` with executable permissions.

## Repeatable Build & Verification

- Re-fetch/refresh binaries: `bash app/scripts/fetch_native_runtime.sh`
- Verify packaged binaries and ELF64 `DT_NEEDED` closure via Gradle: `./gradlew :app:verifyNativeRuntimeBinaries`
- Release builds (`preReleaseBuild`) and GitHub Actions (`build-apk.yml`) run `verifyNativeRuntimeBinaries` and fail immediately if any binary is missing, misaligned, or has unresolved dependencies.
