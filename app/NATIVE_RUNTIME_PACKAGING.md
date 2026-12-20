# Packaged Native ARM64 Android Runtime

MediaX packages genuine **Android ARM64 Bionic PIE** CLI executables and runtime archives directly inside the APK. Executables run via `ProcessBuilder` from read-only `applicationInfo.nativeLibraryDir` (never `System.loadLibrary()`, never executing ELF binaries from writable `files/`).

## Packaged Components

| File | Origin | Version | License | Role |
|---|---|---|---|---|
| `app/src/main/jniLibs/arm64-v8a/libffmpeg.so` | `io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1` | FFmpeg 7.x (`libavcodec 61`) | GPL-3.0 | FFmpeg CLI executable (`ET_DYN`, `EM_AARCH64`, `/system/bin/linker64`, 16 KB aligned) |
| `app/src/main/jniLibs/arm64-v8a/libffprobe.so` | `io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1` | FFprobe 7.x | GPL-3.0 | FFprobe CLI executable (`ET_DYN`, `EM_AARCH64`, `/system/bin/linker64`, 16 KB aligned) |
| `app/src/main/jniLibs/arm64-v8a/libpython3.so` | `io.github.junkfood02.youtubedl-android:library:0.18.1` (`libpython.so`) | Python 3.12 | GPL-3.0 / PSF | Python 3.12 CLI launcher (`ET_DYN`, `EM_AARCH64`, `/system/bin/linker64`, 16 KB aligned) |
| `app/src/main/jniLibs/arm64-v8a/libqjs.so` | `io.github.junkfood02.youtubedl-android:library:0.18.1` | QuickJS | MIT / GPL-3.0 | QuickJS runtime for yt-dlp JS challenges (`ET_DYN`, `EM_AARCH64`, `/system/bin/linker64`, 16 KB aligned) |
| `app/src/main/jniLibs/arm64-v8a/libpython.zip.so` | `io.github.junkfood02.youtubedl-android:library:0.18.1` | Python 3.12 + OpenSSL 3 + Cryptodome | PSF / Apache-2.0 / GPL-3.0 | Python stdlib, native extensions, `libpython3.12.so.1.0`, `libandroid-support.so`, `usr/etc/tls/cert.pem` (all ELFs 16 KB aligned) |
| `app/src/main/jniLibs/arm64-v8a/libffmpeg.zip.so` | `io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1` | FFmpeg 7.x shared libs | GPL-3.0 | Shared libs (`libavcodec.so.61`, `libavformat.so.61`, `libavfilter.so.10`, `libavutil.so.59`, `libswscale.so.8`, `libswresample.so.5`, `libavdevice.so.61`, `libpostproc.so.58`, `libx264`, `libvpx`, `librav1e`, etc.) |
| `app/src/main/res/raw/ytdlp` | `yt-dlp/yt-dlp` GitHub Releases | `2026.12.12` | Unlicense | Official pure-Python `yt-dlp` zipapp (SHA-256 verified against upstream `SHA2-256SUMS`) |

## SHA-256 Checksums (Current Packaged Build)

```
1b8d5c371ea79e6e7a1930b31f2ad6a2731e48d75ceddc9c36dffda6e0092401  app/src/main/jniLibs/arm64-v8a/libffmpeg.so
4664a895283f9f31786be39b0c484c1f96631f02c7c7f9c70a4a4a2da324a092  app/src/main/jniLibs/arm64-v8a/libffmpeg.zip.so
a4d4a6d1562aa87934e99ee1a43f8090ec1040659cedb667d6edf3aa08408c5e  app/src/main/jniLibs/arm64-v8a/libffprobe.so
7edecb6c9bd3a94456168d44911d8aea9f917bedef90c320a29500d92ac3eb62  app/src/main/jniLibs/arm64-v8a/libpython.zip.so
58ba29cfc5a6d88281c07b2b480fb1d8cce1b78f280b002347f792cfd9cf5901  app/src/main/jniLibs/arm64-v8a/libpython3.so
a0fe160a8cd76eec34132f945664856e96687d701e3b1ff28dff44ea1fad13bc  app/src/main/jniLibs/arm64-v8a/libqjs.so
64dc23fcd1838b1c085d20b4e60c63add7d8847f93348f58f28dc91ddf9a07cf  app/src/main/res/raw/ytdlp
```

## Android 15 Compatibility Notes

- All 4 top-level executables (`libffmpeg.so`, `libffprobe.so`, `libpython3.so`, `libqjs.so`) are ELF64 `EM_AARCH64`, `ET_DYN` PIE, linked against `/system/bin/linker64` (Android Bionic), with `PT_LOAD` alignment `0x4000` (16 KB).
- All ELFs inside `libpython.zip.so` are 16 KB aligned.
- **Known upstream note:** Five optional WebP helper libraries inside `libffmpeg.zip.so` (`libsharpyuv.so`, `libwebp.so`, `libwebpdecoder.so`, `libwebpdemux.so`, `libwebpmux.so`) have 4 KB alignment in `youtubedl-android:0.18.1`.
- `RuntimeBundleExtractor` unpacks `libpython.zip.so` and `libffmpeg.zip.so` into `files/runtime/` while preserving POSIX symlinks via `Os.symlink`. No ELF executable is ever executed from `files/`.
- `android:extractNativeLibs="true"` and `packaging.jniLibs.useLegacyPackaging = true` are enabled so binaries extract into `applicationInfo.nativeLibraryDir` with executable permissions.

## Repeatable Build & Verification

- Re-fetch/refresh binaries: `bash scripts/fetch_native_runtime.sh`
- Verify packaged binaries via Gradle: `./gradlew :app:verifyNativeRuntimeBinaries`
- Release builds (`preReleaseBuild`) automatically depend on `verifyNativeRuntimeBinaries` and fail if any required binary or archive is missing or invalid.
