# Native ARM64 Android Runtime Packaging

MediaX executes CLI runtime binaries directly via `ProcessBuilder` from Android's read-only `applicationInfo.nativeLibraryDir` (never `System.loadLibrary()` and never executing downloaded ELFs from writable `files/runtime/bin/`).

## Configuration Already Enabled

- `app/src/main/AndroidManifest.xml`: `android:extractNativeLibs="true"`
- `app/build.gradle.kts`: `packaging { jniLibs { useLegacyPackaging = true } }`
- `app/src/main/java/com/mediax/downloader/runtime/`: ELF64/32 `PT_INTERP` Bionic check, ABI check, 16KB page-alignment check, DoH DNS fallback, HTTP Range resume, SHA-256 verification, and honest status UI.

## Required Native Binaries (Must Be Genuine Android Bionic ARM64 PIE)

Place cross-compiled Android NDK `arm64-v8a` executables in:

```
app/src/main/jniLibs/arm64-v8a/
├── libffmpeg.so     # FFmpeg CLI PIE executable (/system/bin/linker64)
├── libffprobe.so    # FFprobe CLI PIE executable (/system/bin/linker64)
└── libpython3.so    # Python 3 interpreter PIE executable (/system/bin/linker64)
```

Also place any required shared libraries (e.g., `libpython3.x.so`, `libssl.so`, `libcrypto.so`, `libz.so`, `libffi.so`) in the same folder.

Optional runtime data files (pure data, executed by `libpython3.so`):
- Python standard library directory: `files/runtime/packages/python-stdlib/`
- CA certificate bundle: `files/runtime/config/cacert.pem`
- Official `yt-dlp` zipapp: downloaded automatically inside the app with SHA-256 verification to `files/runtime/packages/yt-dlp`

## Important Rules

- Do **NOT** copy desktop Linux glibc binaries (`/usr/bin/ffmpeg`, `/usr/bin/python3`) into `jniLibs/arm64-v8a/`. They fail on Android due to wrong ABI/linker (`/lib/ld-linux-*` instead of `/system/bin/linker64`).
- Compile with Android NDK (`aarch64-linux-android24-clang` or newer) with PIE (`-fPIE -pie`) and 16KB page alignment (`-Wl,-z,max-page-size=16384`) for Android 15+ devices.
- Updating native executables requires shipping an updated APK/AAB.
