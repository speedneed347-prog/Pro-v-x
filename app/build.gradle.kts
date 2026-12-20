import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.util.zip.ZipFile

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(37) { minorApiLevel = 0 } }

  defaultConfig {
    applicationId = "com.aistudio.mediax.vmqkrz"
    minSdk = 24
    targetSdk = 37
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.exoplayer.hls)
  implementation(libs.androidx.media3.exoplayer.dash)
  implementation(libs.androidx.media3.ui)
  implementation(libs.androidx.media3.session)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.androidx.work.testing)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}

val verifyNativeRuntimeBinaries by tasks.registering {
  group = "verification"
  description = "Verifies that all genuine ARM64 Android Bionic native runtime binaries, 16KB alignment, DT_NEEDED dependency closure, and yt-dlp zipapp are packaged."

  val jniArm64Dir = layout.projectDirectory.dir("src/main/jniLibs/arm64-v8a")
  val ytdlpRawFile = layout.projectDirectory.file("src/main/res/raw/ytdlp")

  doLast {
    val systemLibs = setOf(
      "libc.so", "libm.so", "libdl.so", "liblog.so", "libz.so",
      "libandroid.so", "libmediandk.so", "libcamera2ndk.so",
      "libOpenSLES.so", "libOpenMAXAL.so", "libaaudio.so"
    )
    val selfContainedElfs = listOf("libffmpeg.so", "libffprobe.so", "libqjs.so")
    val requiredElfs = selfContainedElfs + listOf("libpython3.so")
    val pythonZipFile = jniArm64Dir.file("libpython.zip.so").asFile
    val legacyFfmpegZip = jniArm64Dir.file("libffmpeg.zip.so").asFile

    fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    fun u32(b: ByteArray, o: Int) =
      (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
        ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)
    fun u64(b: ByteArray, o: Int) = u32(b, o) or (u32(b, o + 4) shl 32)

    data class ElfInfo(
      val validPieArm64: Boolean,
      val interp: String?,
      val minAlign: Long,
      val needed: List<String>,
      val runpath: String?
    )

    fun parseElf64(file: File): ElfInfo {
      val data = file.readBytes()
      if (data.size < 64 || data[0] != 0x7F.toByte() || data[1] != 'E'.code.toByte() ||
        data[2] != 'L'.code.toByte() || data[3] != 'F'.code.toByte() || data[4].toInt() != 2
      ) {
        return ElfInfo(false, null, 0L, emptyList(), null)
      }
      val eType = u16(data, 16)
      val eMachine = u16(data, 18)
      val phOff = u64(data, 32).toInt()
      val phEntSize = u16(data, 54)
      val phNum = u16(data, 56)
      if (eType != 3 || eMachine != 183) {
        return ElfInfo(false, null, 0L, emptyList(), null)
      }
      var interp: String? = null
      var minAlign = Long.MAX_VALUE
      var dynOff = 0
      var dynSz = 0
      val loads = mutableListOf<Triple<Long, Long, Long>>()
      for (i in 0 until phNum) {
        val o = phOff + i * phEntSize
        if (o + 56 > data.size) break
        val pType = u32(data, o).toInt()
        val pOff = u64(data, o + 8)
        val pVaddr = u64(data, o + 16)
        val pFileSz = u64(data, o + 32)
        val pAlign = u64(data, o + 48)
        when (pType) {
          1 -> {
            if (pFileSz > 0L) loads.add(Triple(pOff, pVaddr, pFileSz))
            if (pAlign in 1L until minAlign) minAlign = pAlign
          }
          2 -> {
            dynOff = pOff.toInt()
            dynSz = pFileSz.toInt()
          }
          3 -> {
            if (pOff >= 0 && pFileSz > 0 && pOff + pFileSz <= data.size) {
              interp = String(data, pOff.toInt(), pFileSz.toInt(), Charsets.US_ASCII).substringBefore('\u0000')
            }
          }
        }
      }
      val needed = mutableListOf<String>()
      var runpath: String? = null
      if (dynOff > 0 && dynSz >= 16 && dynOff + dynSz <= data.size) {
        val entries = mutableListOf<Pair<Long, Long>>()
        var strVa = 0L
        var pos = dynOff
        while (pos + 16 <= dynOff + dynSz) {
          val tag = u64(data, pos)
          val value = u64(data, pos + 8)
          if (tag == 0L) break
          entries.add(tag to value)
          if (tag == 5L) strVa = value
          pos += 16
        }
        val seg = loads.firstOrNull { strVa >= it.second && strVa < it.second + it.third }
        if (strVa > 0L && seg != null) {
          val strBase = (seg.first + (strVa - seg.second)).toInt()
          fun dynStr(off: Long): String {
            val s = strBase + off.toInt()
            var e = s
            while (e < data.size && data[e] != 0.toByte()) e++
            return String(data, s, e - s, Charsets.UTF_8)
          }
          for ((tag, value) in entries) {
            if (tag == 1L) needed.add(dynStr(value))
            if (tag == 29L) runpath = dynStr(value)
          }
        }
      }
      return ElfInfo(true, interp, if (minAlign == Long.MAX_VALUE) 0L else minAlign, needed, runpath)
    }

    val missing = mutableListOf<String>()
    val invalid = mutableListOf<String>()

    if (legacyFfmpegZip.exists()) {
      invalid.add("jniLibs/arm64-v8a/libffmpeg.zip.so should be removed (replaced by static libffmpeg.so/libffprobe.so)")
    }

    val pythonZipLibNames = mutableSetOf<String>()
    if (!pythonZipFile.exists() || pythonZipFile.length() < 1024L) {
      missing.add("jniLibs/arm64-v8a/libpython.zip.so")
    } else {
      ZipFile(pythonZipFile).use { zf ->
        val entries = zf.entries()
        while (entries.hasMoreElements()) {
          val entry = entries.nextElement()
          if (entry.name.startsWith("usr/lib/")) {
            val base = entry.name.substringAfterLast('/')
            if (base.isNotEmpty() && base.contains(".so")) {
              pythonZipLibNames.add(base)
            }
          }
        }
      }
      if (!pythonZipLibNames.contains("libandroid-support.so") || !pythonZipLibNames.contains("libpython3.12.so.1.0")) {
        invalid.add("jniLibs/arm64-v8a/libpython.zip.so missing libandroid-support.so or libpython3.12.so.1.0")
      }
    }

    requiredElfs.forEach { name ->
      val f = jniArm64Dir.file(name).asFile
      if (!f.exists() || f.length() < 64L) {
        missing.add("jniLibs/arm64-v8a/$name")
        return@forEach
      }
      val info = parseElf64(f)
      if (!info.validPieArm64) {
        invalid.add("jniLibs/arm64-v8a/$name (expected ELF64 EM_AARCH64 ET_DYN PIE)")
      } else if (info.interp != "/system/bin/linker64") {
        invalid.add("jniLibs/arm64-v8a/$name (expected /system/bin/linker64, got ${info.interp})")
      } else if (info.minAlign < 16384L) {
        invalid.add("jniLibs/arm64-v8a/$name (PT_LOAD align=${info.minAlign}, expected >= 16384)")
      } else if (name in selfContainedElfs) {
        val nonSystem = info.needed.filterNot { it in systemLibs }
        if (nonSystem.isNotEmpty()) {
          invalid.add("jniLibs/arm64-v8a/$name has non-system DT_NEEDED deps: ${nonSystem.joinToString(", ")}")
        }
        if ((name == "libffmpeg.so" || name == "libffprobe.so") && info.runpath?.contains("com.termux") == true) {
          invalid.add("jniLibs/arm64-v8a/$name has hardcoded Termux DT_RUNPATH: ${info.runpath}")
        }
      } else if (name == "libpython3.so") {
        val unresolved = info.needed.filterNot { it in systemLibs || it in pythonZipLibNames }
        if (unresolved.isNotEmpty()) {
          invalid.add("jniLibs/arm64-v8a/libpython3.so has unresolved DT_NEEDED deps missing from libpython.zip.so: ${unresolved.joinToString(", ")}")
        }
      }
    }

    val ytdlpFile = ytdlpRawFile.asFile
    if (!ytdlpFile.exists() || ytdlpFile.length() < 100_000L) {
      missing.add("res/raw/ytdlp")
    }

    if (missing.isNotEmpty() || invalid.isNotEmpty()) {
      throw GradleException(
        buildString {
          appendLine("Native runtime packaging verification FAILED:")
          if (missing.isNotEmpty()) appendLine("  Missing: ${missing.joinToString(", ")}")
          if (invalid.isNotEmpty()) appendLine("  Invalid: ${invalid.joinToString(", ")}")
          appendLine("Run bash app/scripts/fetch_native_runtime.sh or see app/NATIVE_RUNTIME_PACKAGING.md.")
        }
      )
    }
    logger.lifecycle("Verified ARM64 Android Bionic native runtime: 16KB aligned, static FFmpeg/FFprobe/QuickJS, Python deps resolved, res/raw/ytdlp present.")
  }
}

tasks.configureEach {
  if (name == "preReleaseBuild") {
    dependsOn(verifyNativeRuntimeBinaries)
  }
}

