import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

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
  description = "Verifies that all genuine ARM64 Android Bionic native runtime binaries and yt-dlp zipapp are packaged before building a release APK/AAB."

  val jniArm64Dir = layout.projectDirectory.dir("src/main/jniLibs/arm64-v8a")
  val ytdlpRawFile = layout.projectDirectory.file("src/main/res/raw/ytdlp")

  doLast {
    val requiredElfs = listOf("libffmpeg.so", "libffprobe.so", "libpython3.so", "libqjs.so")
    val requiredZips = listOf("libpython.zip.so", "libffmpeg.zip.so")

    val missing = mutableListOf<String>()
    val invalid = mutableListOf<String>()

    requiredElfs.forEach { name ->
      val f = jniArm64Dir.file(name).asFile
      if (!f.exists() || f.length() < 64L) {
        missing.add("jniLibs/arm64-v8a/$name")
      } else {
        val header = f.inputStream().use { inp ->
          val b = ByteArray(20)
          inp.read(b)
          b
        }
        val isElf = header[0] == 0x7F.toByte() && header[1] == 'E'.code.toByte() &&
          header[2] == 'L'.code.toByte() && header[3] == 'F'.code.toByte()
        val is64 = header[4].toInt() == 2
        val isAarch64 = ((header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)) == 183
        val isEtDyn = ((header[16].toInt() and 0xFF) or ((header[17].toInt() and 0xFF) shl 8)) == 3
        if (!isElf || !is64 || !isAarch64 || !isEtDyn) {
          invalid.add("jniLibs/arm64-v8a/$name (expected ELF64 EM_AARCH64 ET_DYN PIE)")
        }
      }
    }

    requiredZips.forEach { name ->
      val f = jniArm64Dir.file(name).asFile
      if (!f.exists() || f.length() < 1024L) {
        missing.add("jniLibs/arm64-v8a/$name")
      } else {
        val sig = f.inputStream().use { inp ->
          val b = ByteArray(4)
          inp.read(b)
          b
        }
        val isZip = sig[0] == 'P'.code.toByte() && sig[1] == 'K'.code.toByte()
        if (!isZip) {
          invalid.add("jniLibs/arm64-v8a/$name (expected ZIP archive)")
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
    logger.lifecycle("Verified all ARM64 Android Bionic native runtime binaries and res/raw/ytdlp.")
  }
}

tasks.configureEach {
  if (name == "preReleaseBuild") {
    dependsOn(verifyNativeRuntimeBinaries)
  }
}

