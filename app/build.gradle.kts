import ai.antigem.build.ReleaseConfig
import ai.antigem.build.StrictJson
import ai.antigem.guide.GuideWriter
import com.android.build.api.variant.ResValue

// The highest version_code determines the build, the bridge version and the release assets.
// ReleaseConfig validates the current file. CheckVersionJsonTask also checks its history.
val releaseConfig = ReleaseConfig(project)
val versionFile = releaseConfig.versionFile
val isBetaBuild = releaseConfig.isBeta
val isAlphaBuild = releaseConfig.isAlpha

// The IDE bridge (Go) reports the same version as the app: its build embeds a copy of version.json, refreshed here on
// every Gradle build so the two can never differ and nobody has to remember it (it picks the newer release the same way).
val syncBridgeVersion by tasks.registering(Copy::class) {
    from(versionFile)
    into(rootProject.file("agy_ide_bridge/pkg/buildinfo"))
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(syncBridgeVersion) }

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

// The CPU the APK is built for. The normal build is arm64 (phones); `-Pabi=x86_64` makes the x86_64 one (emulators,
// Intel/AMD Chromebooks). The local environment has to match it: the bridge (GOARCH), the bundled glibc
// (src/abi/<abi>/assets) and the native libraries packaged.
val targetAbi = releaseConfig.targetAbi
val isX86 = releaseConfig.isX86

// The rooted Ubuntu chroot runs a Linux build of the bridge (~4 MB), so the normal arm64 release leaves it out and the
// chroot one carries it: `-Pchroot=true` (AntiGem-v<version>-chroot.apk). The x86_64 APK always has it (there is one
// x86_64 APK). Without the flag debug builds have it and release builds don't; `-Pchroot=false` leaves it out of debug
// builds too (to see the normal build's "Get the chroot build" page).
val chrootProp = (findProperty("chroot") as String?)?.trim()?.lowercase()?.ifEmpty { null }
require(chrootProp == null || chrootProp == "true" || chrootProp == "false") { "-Pchroot must be true or false, not $chrootProp" }
fun hasChroot(buildType: String): Boolean = isX86 || when (chrootProp) {
    "true" -> true
    "false" -> false
    else -> buildType == "debug"
}
// The Network Interceptor engine (../netcap, Go, ~7.5 MB) is downloaded by the app the first time it is used, so most
// users never carry it. netcap/release.json has its version; the release workflow (scripts/netcap_release/netcap_release.sh
// ci) publishes netcap-v<version> when it's new and writes the SHA-256 of the published files into the file before the
// APKs are built (locally: `netcap_release.sh pin`). Debug builds pack a fresh build of ../netcap instead
// (assets/bin/netcap.xz, used when present). `-Pnetcap=download` leaves it out of a debug build (to test the
// download), `-Pnetcap=bundle` packs it into a release build.
val netcapProp = (findProperty("netcap") as String?)?.trim()?.lowercase()?.ifEmpty { null }
require(netcapProp == null || netcapProp == "bundle" || netcapProp == "download") { "-Pnetcap must be bundle or download, not $netcapProp" }
fun bundlesNetcap(buildType: String): Boolean = when (netcapProp) {
    "bundle" -> true
    "download" -> false
    else -> buildType == "debug"
}
val netcapPin: Map<*, *> = rootProject.file("netcap/release.json").let { f ->
    if (!f.exists()) throw GradleException("netcap/release.json is missing (the engine's pinned version)")
    StrictJson.parse(f.readText()) as? Map<*, *> ?: throw GradleException("netcap/release.json must be one JSON object")
}
val netcapVersion = netcapPin["version"] as? String ?: throw GradleException("netcap/release.json needs \"version\"")
val netcapArch = if (isX86) "amd64" else "arm64"
// the pinned file of this APK's CPU: only builds that download the engine need it (checkNetcapPin)
val netcapAsset = (netcapPin["assets"] as? Map<*, *>)?.get(netcapArch) as? Map<*, *>
val netcapSha256 = netcapAsset?.get("sha256") as? String
val netcapSize = (netcapAsset?.get("size") as? Number)?.toLong() ?: 0L
val netcapUrl = "https://github.com/antigem/antigem/releases/download/netcap-v$netcapVersion/netcap-$netcapVersion-android-$netcapArch.xz"

// the APK's name suffix in a release: the in-app updater downloads the file of its own kind
val apkSuffix = when {
    isX86 -> "-x86_64"
    chrootProp == "true" -> "-chroot"
    else -> ""
}

android {
    namespace = "ai.antigem"
    compileSdk = 37
    compileSdkMinor = 2
    ndkVersion = libs.versions.androidNdk.get()
    defaultConfig {
        applicationId = releaseConfig.appId("release")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 24
        targetSdk = 28
        versionCode = releaseConfig.versionCode
        versionName = releaseConfig.versionName
        // The arm64 build's local environment (glibc, proot, IDE bridge, bootstrap) is arm64 only, but armeabi-v7a is
        // kept so 32-bit ARM phones can install the app and use server mode (bridge on a PC); x86/x86_64 copies of
        // dependency libraries stay out of it. The x86_64 build has only x86_64 ones.
        ndk { abiFilters += if (isX86) listOf("x86_64") else listOf("arm64-v8a", "armeabi-v7a") }
        // "arm64" or "x86_64": picks the glibc loader and the bundled glibc at run time
        buildConfigField("String", "TARGET_ABI", "\"$targetAbi\"")
        // "", "-chroot" or "-x86_64": the release file the in-app updater downloads (AntiGem-v<version><suffix>.apk)
        buildConfigField("String", "APK_SUFFIX", "\"$apkSuffix\"")
        // the Network Interceptor engine this APK downloads (NetcapManager checks the SHA-256)
        buildConfigField("String", "NETCAP_VERSION", "\"$netcapVersion\"")
        buildConfigField("String", "NETCAP_URL", "\"$netcapUrl\"")
        buildConfigField("String", "NETCAP_SHA256", "\"${netcapSha256 ?: ""}\"")
        buildConfigField("long", "NETCAP_SIZE", "${netcapSize}L")
        buildConfigField("boolean", "IS_BETA", "$isBetaBuild")
        buildConfigField("boolean", "IS_ALPHA", "$isAlphaBuild")
    }

    // the glibc runtime of this build's CPU (assets/glibc-min-<abi>.tar.xz)
    sourceSets.getByName("main").assets.srcDir("src/abi/$targetAbi/assets")

    signingConfigs {
        create("release") {
            storeFile = file("release.jks")
            storePassword = "123456"
            keyAlias = "antigem"
            keyPassword = "123456"
        }
    }

    // Separate port sets also keep the chroot, netcap and mini app offsets distinct.
    val sideBySide = releaseConfig.appId("release") != ReleaseConfig.STABLE_APP_ID
    buildTypes {
        debug {
            buildConfigField("int", "BRIDGE_PORT", "1238")
            buildConfigField("int", "HUB_PORT", "1239")
            buildConfigField("int", "BROWSER_MCP_PORT", "8768")
            // the Linux bridge for the Ubuntu chroot is packed (see hasChroot)
            buildConfigField("boolean", "HAS_CHROOT", "${hasChroot("debug")}")
        }
        release {
            buildConfigField("int", "BRIDGE_PORT", if (sideBySide) "1240" else "1236")
            buildConfigField("int", "HUB_PORT", if (sideBySide) "1241" else "1237")
            buildConfigField("int", "BROWSER_MCP_PORT", if (sideBySide) "8769" else "8767")
            buildConfigField("boolean", "HAS_CHROOT", "${hasChroot("release")}")
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    base {
        // antiGem, antiGem-chroot or antiGem-x86_64
        archivesName.set("antiGem$apkSuffix")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Backports java.nio.file / java.time APIs (e.g. StandardOpenOption, used by commons-compress
        // ZipFile) to minSdk 24 — without it the app crashes on Android 7.0/7.1 (API 24/25), see issue #85
        isCoreLibraryDesugaringEnabled = true
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
        disable += "ExpiredTargetSdkVersion"
    }

    buildFeatures {
      compose = true
      aidl = false
      buildConfig = true
      resValues = true
      shaders = false
    }

    androidResources {
        noCompress += listOf("gz", "tgz", "tar.gz", "tar", "xz")
    }

    packaging {
      resources {
        excludes += "/META-INF/{AL2.0,LGPL2.1}"
        excludes += "*.xsd"
        excludes += "**/*.xsd"
        excludes += "META-INF/INDEX.LIST"
        excludes += "META-INF/io.netty.versions.properties"
        excludes += "META-INF/DEPENDENCIES"
        excludes += "META-INF/LICENSE*"
        excludes += "META-INF/NOTICE*"
        // jcodings (pulled in by the editor's TextMate highlighting through joni) ships character-set converters
        // (Big5, EUC-JP, GBK…, 1.1 MB) that regex matching never uses; its Unicode tables (tables/CR_*) stay
        excludes += "tables/Transcoder_*"
      }
      jniLibs {
        // On-device models: LiteRT-LM's native library (22 MB) is not in the APK. The bridge downloads it from Google's
        // Maven when the user turns the feature on, and LocalLlmEngine loads it with System.load (pkg/localllm)
        excludes += "**/liblitertlm_jni.so"
      }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  implementation(libs.bundles.eta.chat)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)
  implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
  implementation("androidx.work:work-runtime-ktx:2.10.5")
  // Home-screen widgets (chats, quick actions, one chat, scripts): Compose-style code drawn as RemoteViews
  implementation("androidx.glance:glance-appwidget:1.2.0")
  implementation("androidx.glance:glance-material3:1.2.0")

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Networking and Serialization
  implementation(libs.okhttp)
  implementation(libs.okhttp.sse)
  implementation(libs.androidx.webkit)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.androidx.datastore.preferences)

  // Image Loading (Coil for Markdown Images and IDE Asset Viewer)
  implementation("io.coil-kt:coil-compose:2.7.0")
  implementation("io.coil-kt:coil-svg:2.7.0")

  // Shizuku (Settings → ADB Connect → Shizuku): shell-user commands without adb pairing
  implementation("dev.rikka.shizuku:api:13.1.5")
  implementation("dev.rikka.shizuku:provider:13.1.5")

  // Native Android JLaTeXMath / LaTeX Renderer (Pure Android Canvas, Zero WebViews)
  implementation("io.noties.markwon:ext-latex:4.6.2")
  implementation("ru.noties:jlatexmath-android:0.2.0")

  // Pure Java/Kotlin SSH Client (Persistent Termux SSH connection pool)
  implementation("com.github.mwiede:jsch:0.2.20")

  // On-device models (Google AI Edge LiteRT-LM, the engine of AI Edge Gallery): only its Kotlin API is packaged, the
  // native library is downloaded at runtime (see packaging.jniLibs). Same version as RuntimeVersion in the bridge's
  // pkg/localllm: change both together.
  implementation("com.google.ai.edge.litertlm:litertlm-android:0.18.1")
  implementation("com.google.zxing:core:3.5.3")
  implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")

  // HTML Parser & Web Content Scraper (Free Web Search & Webpage Reader)
  implementation("org.jsoup:jsoup:1.18.3")

  // Sora Editor (Industry standard Android Code Editor)
  implementation("io.github.rosemoe:editor:0.23.7")
  implementation("io.github.rosemoe:language-textmate:0.23.7")
  implementation("io.github.rosemoe:language-java:0.23.7")

  // Archive and Compression Utilities (Supports tar, xz, ar, deb extraction)
  implementation("org.apache.commons:commons-compress:1.26.1")
  implementation("org.tukaani:xz:1.9")
  // Core library desugaring runtime: backports the java.nio.file / java.time APIs used above
  // (commons-compress ZipFile needs StandardOpenOption, API 26+) down to minSdk 24 (issue #85)
  coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

  // Termux Terminal Emulator with Native PTY Support (Terminal View is compiled from source)
  implementation(project(":termux-terminal-emulator"))
  implementation("com.google.guava:listenablefuture:1.0")

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  implementation(project(":wire-proto"))
  implementation(project(":i18n-core"))
  implementation(project(":chat-models"))
  implementation(project(":chat-engine"))
  implementation(project(":pet-engine"))

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}

val okhttpVersion = libs.versions.okhttp.get()
configurations.all {
  resolutionStrategy {
    force("com.squareup.okhttp3:okhttp:$okhttpVersion")
    force("com.squareup.okhttp3:okhttp-android:$okhttpVersion")
  }
}

// The bridge is built into build/ and shipped xz-compressed (13 MB -> 3.8 MB in the APK); the app unpacks it into the
// terminal's bin/ (LocalServerManager). Preset 6 compresses as well as -9e here, with an 8 MB dictionary, so unpacking
// needs little memory.
val agyIdeBridgeRaw = layout.buildDirectory.file("intermediates/agyIdeBridge/agy_ide_bridge")
val buildAgyIdeBridge = tasks.register<Exec>("buildAgyIdeBridge") {
  dependsOn(syncBridgeVersion) // the bridge embeds the app's version
  val bridgeSourceDir = layout.projectDirectory.dir("../agy_ide_bridge")
  val rawFile = agyIdeBridgeRaw.get().asFile

  doFirst {
    rawFile.parentFile.mkdirs()
  }

  workingDir = bridgeSourceDir.asFile
  environment("GOOS", "android")
  environment("GOARCH", if (isX86) "amd64" else "arm64")
  if (isX86) {
    // Go links android/amd64 only through cgo (android/arm64 links on its own): the NDK's clang does it, from
    // ANDROID_NDK_HOME (set on GitHub's runners) or the newest NDK in the SDK
    val host = if (System.getProperty("os.name").startsWith("Mac")) "darwin-x86_64" else "linux-x86_64"
    val sdkDir = androidComponents.sdkComponents.sdkDirectory.get().asFile
    val ndkRoots = listOfNotNull(System.getenv("ANDROID_NDK_HOME"), System.getenv("ANDROID_NDK_LATEST_HOME")).map(::File) +
      (sdkDir.resolve("ndk").listFiles()?.sortedByDescending { it.name } ?: emptyList())
    val clang = ndkRoots.map { File(it, "toolchains/llvm/prebuilt/$host/bin/x86_64-linux-android24-clang") }.firstOrNull { it.exists() }
      ?: throw GradleException("The x86_64 build needs the Android NDK (Go links the bridge with its clang): install one in $sdkDir/ndk or set ANDROID_NDK_HOME")
    environment("CGO_ENABLED", "1")
    environment("CC", clang.absolutePath)
  } else {
    environment("CGO_ENABLED", "0")
  }
  commandLine("go", "build", "-ldflags=-s -w -checklinkname=0", "-o", rawFile.absolutePath, "main.go")
}

// The rooted Ubuntu chroot runs a plain Linux build of the bridge: the Android one asks for Android's linker
// (/system/bin/linker64), which a chroot does not have. Static (no cgo), so it runs on any glibc or musl rootfs.
val agyIdeBridgeLinuxRaw = layout.buildDirectory.file("intermediates/agyIdeBridge/agy_ide_bridge_linux")
val buildAgyIdeBridgeLinux = tasks.register<Exec>("buildAgyIdeBridgeLinux") {
  dependsOn(syncBridgeVersion)
  val bridgeSourceDir = layout.projectDirectory.dir("../agy_ide_bridge")
  val rawFile = agyIdeBridgeLinuxRaw.get().asFile

  doFirst {
    rawFile.parentFile.mkdirs()
  }

  workingDir = bridgeSourceDir.asFile
  environment("GOOS", "linux")
  environment("GOARCH", if (isX86) "amd64" else "arm64")
  environment("CGO_ENABLED", "0")
  commandLine("go", "build", "-ldflags=-s -w -checklinkname=0", "-o", rawFile.absolutePath, "main.go")
}

// It is packed only into the builds with the Ubuntu chroot (hasChroot): from each variant's own generated folder
// (LinuxBridgeAssetTask, androidComponents below), so a build without it can't pick up a copy. Builds before that
// wrote it into src/main/assets/bin, where every build would package it: removed.
val deleteLegacyLinuxBridgeAsset = tasks.register<Delete>("deleteLegacyLinuxBridgeAsset") {
  delete(layout.projectDirectory.file("src/main/assets/bin/agy_ide_bridge_linux.xz"))
}

val compressAgyIdeBridge = tasks.register<Exec>("compressAgyIdeBridge") {
  dependsOn(buildAgyIdeBridge)
  val binDir = layout.projectDirectory.dir("src/main/assets/bin").asFile
  val rawFile = agyIdeBridgeRaw.get().asFile
  // declared, so Gradle knows the asset changed: without it mergeDebugAssets could package the bridge of an earlier
  // build (seen when switching -Pabi); unchanged bridge bytes skip the compression
  inputs.file(rawFile)
  outputs.file(File(binDir, "agy_ide_bridge.xz"))

  doFirst {
    binDir.mkdirs()
    // an uncompressed copy left by older builds would be packaged too
    File(binDir, "agy_ide_bridge").delete()
  }

  commandLine("sh", "-c", "xz -6 -T1 -c \"$1\" > \"$2\"", "sh", rawFile.absolutePath, File(binDir, "agy_ide_bridge.xz").absolutePath)
}

// The Network Interceptor engine built from ../netcap for the builds that pack it (bundlesNetcap: debug ones by
// default), xz-compressed into their own assets by NetcapAssetTask. Release builds download the pinned one instead.
val netcapRaw = layout.buildDirectory.file("intermediates/netcap/netcap")
val buildNetcap = tasks.register<Exec>("buildNetcap") {
  val sourceDir = layout.projectDirectory.dir("../netcap")
  val rawFile = netcapRaw.get().asFile

  doFirst {
    rawFile.parentFile.mkdirs()
  }

  workingDir = sourceDir.asFile
  environment("GOOS", "android")
  environment("GOARCH", if (isX86) "amd64" else "arm64")
  if (isX86) {
    // android/amd64 links only through cgo, with the NDK's clang (the same as the bridge)
    val host = if (System.getProperty("os.name").startsWith("Mac")) "darwin-x86_64" else "linux-x86_64"
    val sdkDir = androidComponents.sdkComponents.sdkDirectory.get().asFile
    val ndkRoots = listOfNotNull(System.getenv("ANDROID_NDK_HOME"), System.getenv("ANDROID_NDK_LATEST_HOME")).map(::File) +
      (sdkDir.resolve("ndk").listFiles()?.sortedByDescending { it.name } ?: emptyList())
    val clang = ndkRoots.map { File(it, "toolchains/llvm/prebuilt/$host/bin/x86_64-linux-android24-clang") }.firstOrNull { it.exists() }
      ?: throw GradleException("The x86_64 build needs the Android NDK (Go links netcap with its clang): install one in $sdkDir/ndk or set ANDROID_NDK_HOME")
    environment("CGO_ENABLED", "1")
    environment("CC", clang.absolutePath)
  } else {
    environment("CGO_ENABLED", "0")
  }
  commandLine("go", "build", "-trimpath", "-buildvcs=false", "-ldflags=-s -w -X antigem/netcap/cli.Version=$netcapVersion-local",
    "-o", rawFile.absolutePath, "./cmd/netcap")
}

// A build that downloads the engine must pin the published file's SHA-256 (an APK without it could never get one).
val checkNetcapPin = tasks.register("checkNetcapPin") {
  val missing = netcapSha256 == null
  val message = "netcap/release.json has no SHA-256 for the $netcapArch engine $netcapVersion, which this build downloads: " +
    "the release workflow writes it (scripts/netcap_release/netcap_release.sh ci); for a local build run " +
    "`bash scripts/netcap_release/netcap_release.sh pin`, or build with -Pnetcap=bundle"
  doFirst { if (missing) throw GradleException(message) }
}
tasks.configureEach {
  if ((name == "preReleaseBuild" && !bundlesNetcap("release")) || (name == "preDebugBuild" && !bundlesNetcap("debug"))) {
    dependsOn(checkNetcapPin)
  }
}

// Builds before the download wrote the engine into src/main/assets/bin, where every build would package it: removed.
val deleteLegacyNetcapAsset = tasks.register<Delete>("deleteLegacyNetcapAsset") {
  delete(layout.projectDirectory.file("src/main/assets/bin/netcap.xz"))
}

val copyScriptsToAssets = tasks.register<Copy>("copyScriptsToAssets") {
  from(layout.projectDirectory.file("../scripts/backup_bootstrap.sh")) {
    rename { "backup_bootstrap" }
  }
  from(layout.projectDirectory.file("../scripts/backup_chats.sh")) {
    rename { "backup_chats" }
  }
  from(layout.projectDirectory.file("../scripts/restore_chats.sh")) {
    rename { "restore_chats" }
  }
  from(layout.projectDirectory.file("../scripts/backup_projects.sh")) {
    rename { "backup_projects" }
  }
  from(layout.projectDirectory.file("../scripts/restore_projects.sh")) {
    rename { "restore_projects" }
  }
  from(layout.projectDirectory.file("../scripts/git_clone.sh")) {
    rename { "git_clone" }
  }
  into(layout.projectDirectory.dir("src/main/assets/bin"))
}

tasks.named("preBuild") {
  dependsOn(compressAgyIdeBridge, deleteLegacyNetcapAsset, deleteLegacyLinuxBridgeAsset, copyScriptsToAssets)
}




// Bundle built-in extensions. The app-owned runtime lives in src/main/assets/browser-runtime.
// google-flow is no longer shipped: phones that already have it keep their copy (copyAssets never deletes), new
// installs don't get it. Its source stays in extensions/ for the runtime tests.
val bundleBrowserExtensions by tasks.registering(Sync::class) {
    from(rootProject.file("extensions")) {
        exclude("**/test/**", "**/node_modules/**", "**/.storage/**", "**/.antigem-state/**", "google-flow/**")
    }
    into(layout.buildDirectory.dir("generated/browserExtensionAssets/browser-extensions"))
}
android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/browserExtensionAssets").get().asFile)
tasks.named("preBuild").configure { dependsOn(bundleBrowserExtensions) }

// Documentation is served by the developer MCP; models do not need the app source tree.
val bundleExtensionDocs by tasks.registering(Sync::class) {
    from(rootProject.file("extension_docs"))
    into(layout.buildDirectory.dir("generated/extensionDocAssets/extension-docs"))
}
android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/extensionDocAssets").get().asFile)
tasks.named("preBuild").configure { dependsOn(bundleExtensionDocs) }

// The mini app guide: served by the Mini App Developer MCP (miniapp_guide) and copied to ~/mini-apps/docs on the phone.
val bundleMiniAppDocs by tasks.registering(Sync::class) {
    from(rootProject.file("mini_app_docs"))
    into(layout.buildDirectory.dir("generated/miniAppDocAssets/mini-app-docs"))
}
android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/miniAppDocAssets").get().asFile)
tasks.named("preBuild").configure { dependsOn(bundleMiniAppDocs) }

/**
 * am.apk: the Java code of the Linux system's `am` command (termux-am), built from the termux-am submodule
 * (termux/TermuxAm, see termux-am-build/build.gradle.kts) so it sends intents as the host app. Termux's own one says
 * com.termux, which Android refuses for this app; TermuxRelocation puts ours in place of it. Each app variant gets the
 * same build type of it (debug app: debug am.apk, release app: release am.apk) as assets/bin/am.apk, from its own
 * generated folder so variants built together can't mix them up.
 */
abstract class TermuxAmAssetTask : DefaultTask() {
    @get:InputFiles
    abstract val apkDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val apk = apkDir.get().asFile.listFiles { f -> f.extension == "apk" }?.singleOrNull()
            ?: throw GradleException("termux-am: no single .apk in ${apkDir.get().asFile}")
        val bin = outputDir.get().asFile.resolve("bin")
        bin.deleteRecursively()
        bin.mkdirs()
        apk.copyTo(File(bin, "am.apk"), overwrite = true)
    }
}

/**
 * The Linux build of the bridge for the Ubuntu chroot, xz-compressed into <outputDir>/bin/agy_ide_bridge_linux.xz (the
 * app unpacks it in ChrootManager.linuxBridgeFile). Only the variants with the chroot get it (hasChroot).
 */
abstract class LinuxBridgeAssetTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val rawBridge: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun compress() {
        val bin = outputDir.get().asFile.resolve("bin")
        bin.deleteRecursively()
        bin.mkdirs()
        val out = File(bin, "agy_ide_bridge_linux.xz")
        // preset 6 with an 8 MB dictionary, like the Android bridge: little memory to unpack
        val xz = ProcessBuilder("xz", "-6", "-T1", "-c", rawBridge.get().asFile.absolutePath)
            .redirectOutput(out)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        if (xz.waitFor() != 0) throw GradleException("xz failed to compress ${rawBridge.get().asFile}")
    }
}

/** The Network Interceptor engine for the builds that pack it, xz-compressed into <outputDir>/bin/netcap.xz. */
abstract class NetcapAssetTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val rawEngine: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun compress() {
        val bin = outputDir.get().asFile.resolve("bin")
        bin.deleteRecursively()
        bin.mkdirs()
        val xz = ProcessBuilder("xz", "-6", "-T1", "-c", rawEngine.get().asFile.absolutePath)
            .redirectOutput(File(bin, "netcap.xz"))
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        if (xz.waitFor() != 0) throw GradleException("xz failed to compress ${rawEngine.get().asFile}")
    }
}

// Changelog: the app's "What's new" page is built from the git history of version.json, one entry per version_code
// (the newest commit of each wins, dated by that commit). The version.json being built is used for its own version, so
// an uncommitted bump shows up too. Needs the full history: CI checks out with fetch-depth 0. Without git (or with a
// shallow clone) only the current file is listed. A prerelease build also shows its own channel since the last stable.
abstract class GenerateChangelogTask : DefaultTask() {
    @get:Input
    abstract val activeChannel: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val versionJson: RegularFileProperty

    @get:Internal
    abstract val repoDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    init {
        // the history changes with every commit, which no file input captures; the output is rewritten only if it changed
        outputs.upToDateWhen { false }
    }

    private fun git(vararg args: String): String? = try {
        val process = ProcessBuilder(listOf("git", "-C", repoDir.get().asFile.absolutePath) + args)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val out = process.inputStream.bufferedReader().readText()
        if (process.waitFor() == 0) out else null
    } catch (_: Exception) {
        null
    }

    private fun changesOf(raw: Any?): List<String> = when (raw) {
        is List<*> -> raw.map { it.toString() }
        is String -> raw.split('\n')
        else -> emptyList()
    }.map { it.trim().trimStart('•', '-', '*', ' ').trim() }.filter { it.isNotEmpty() }

    @Suppress("UNCHECKED_CAST")
    private fun parse(text: String): Map<String, Any?>? = try {
        groovy.json.JsonSlurper().parseText(text) as? Map<String, Any?>
    } catch (_: Exception) {
        null
    }

    private fun kotlinString(s: String) = "\"" + s
        .replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""

    @TaskAction
    fun generate() {
        data class Entry(val code: Int, val name: String, val date: String?, val changes: List<String>)
        val byCode = LinkedHashMap<Int, Entry>()
        val channel = activeChannel.get()
        val current = parse(versionJson.get().asFile.readText()) ?: throw GradleException("Cannot read version.json")
        val stableCode = (current["version_code"] as Number).toInt()

        fun add(json: Map<*, *>, date: String?) {
            val code = (json["version_code"] as? Number)?.toInt() ?: return
            if (date != null && code in byCode) return
            byCode[code] = Entry(code, json["version_name"]?.toString() ?: "?", date ?: byCode[code]?.date, changesOf(json["changelog"]))
        }

        fun addReleases(json: Map<String, Any?>, date: String?) {
            add(json, date)
            if (channel == "stable") return
            val prerelease = json[channel] as? Map<*, *> ?: return
            val code = (prerelease["version_code"] as? Number)?.toInt() ?: return
            if (code > stableCode) add(prerelease, date)
        }

        // newest first: the first commit seen for a version_code is its latest edit
        val log = git("log", "--format=%H %cI", "--", "version.json")
        if (log == null) logger.warn("Changelog: git history unavailable, listing only the current version")
        else if (git("rev-parse", "--is-shallow-repository")?.trim() == "true") logger.warn("Changelog: shallow clone, older versions may be missing")
        log.orEmpty().lineSequence().filter { it.isNotBlank() }.forEach { line ->
            val sha = line.substringBefore(' ')
            val date = line.substringAfter(' ').take(10)
            val json = git("show", "$sha:version.json")?.let(::parse) ?: return@forEach
            addReleases(json, date)
        }
        addReleases(current, null)

        val body = byCode.values.sortedByDescending { it.code }.joinToString(",\n") { e ->
            "        ChangelogEntry(${e.code}, ${kotlinString(e.name)}, ${e.date?.let(::kotlinString) ?: "null"}, listOf(" +
                e.changes.joinToString(", ") { kotlinString(it) } + "))"
        }
        val source = """
            |package ai.antigem.data.changelog
            |
            |// Generated by the generateChangelog Gradle task from the git history of version.json. Do not edit.
            |internal object GeneratedChangelog {
            |    val entries: List<ChangelogEntry> = listOf(
            |$body
            |    )
            |}
            |""".trimMargin()

        val out = outputDir.get().asFile.resolve("ai/antigem/data/changelog/GeneratedChangelog.kt")
        // Anything else in the folder is left over from an older build (e.g. the com/example/gemini one from master)
        // and would be compiled too
        outputDir.get().asFile.walkBottomUp()
            .filter { it != out && it != outputDir.get().asFile && !out.startsWith(it) }
            .forEach { it.delete() }
        out.parentFile.mkdirs()
        if (!out.exists() || out.readText() != source) out.writeText(source)
    }
}

val generateChangelog = tasks.register<GenerateChangelogTask>("generateChangelog") {
    activeChannel.set(releaseConfig.channel)
    versionJson.set(versionFile)
    repoDir.set(rootProject.layout.projectDirectory)
    outputDir.set(layout.buildDirectory.dir("generated/changelog/kotlin"))
}

// Keep the existing task path for callers that generate the strings without compiling the app.
tasks.register("generateStrings") {
    dependsOn(":i18n-core:generateStrings")
}

/**
 * Settings search: reads every `searchableSetting(…)` / `SearchableSetting(…)` call in the app's sources (the rows of the Settings
 * pages, see ui/settings/search/SettingsSearchApi.kt) and writes GeneratedSettingsIndex: each row's page, title and
 * hint (as the L texts, so search follows the app's language), keywords, sub-page and Jarvis key. The arguments must be
 * plain (SettingsSection.X, L.a.b.c, string literals): anything else stops the build with the file and line.
 */
abstract class GenerateSettingsIndexTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val englishJson: RegularFileProperty

    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val guideNotes: RegularFileProperty

    @get:Input abstract val guideVersion: Property<String>
    @get:Input abstract val alphaChannel: Property<Boolean>
    @get:OutputDirectory abstract val guideAssets: DirectoryProperty

    private class Row(val id: String, val section: String, val title: String, val hint: String?, val keywords: String, val page: String?, val jarvis: String?)

    private fun kotlinString(s: String) = "\"" + s
        .replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""

    /** The arguments of the call whose "(" is just before [from], split at its own commas; null when it never closes. */
    private fun splitArgs(t: String, from: Int): List<String>? {
        val args = ArrayList<String>()
        var depth = 0
        var i = from
        var argStart = from
        while (i < t.length) {
            val c = t[i]
            when {
                c == '"' -> {
                    i++
                    while (i < t.length && t[i] != '"') { if (t[i] == '\\') i++; i++ }
                }
                c == '\'' -> {
                    i++
                    while (i < t.length && t[i] != '\'') { if (t[i] == '\\') i++; i++ }
                }
                c == '/' && i + 1 < t.length && t[i + 1] == '/' -> { while (i < t.length && t[i] != '\n') i++ }
                c == '(' || c == '[' || c == '{' -> depth++
                c == ')' || c == ']' || c == '}' -> {
                    if (depth == 0) {
                        val last = t.substring(argStart, i).trim()
                        if (last.isNotEmpty()) args += last
                        return args
                    }
                    depth--
                }
                c == ',' && depth == 0 -> { args += t.substring(argStart, i).trim(); argStart = i + 1 }
            }
            i++
        }
        return null
    }

    @TaskAction
    fun generate() {
        val start = Regex("""(?<![\w$])(searchableSetting|SearchableSetting)\s*\(""")
        val sectionRe = Regex("""^(?:[\w.]*\.)?SettingsSection\.([A-Z][A-Z0-9_]*)$""")
        val textRe = Regex("""^L(\.[A-Za-z_][A-Za-z0-9_]*)+$""")
        val literalRe = Regex("""^"((?:[^"\\$]|\\.)*)"$""")
        val names = listOf("section", "title", "hint", "keywords", "page", "jarvis")
        val rows = LinkedHashMap<String, Row>()
        sources.files.filter { it.isFile && it.name.endsWith(".kt") && it.name != "SettingsSearchApi.kt" }.sortedBy { it.path }.forEach { f ->
            val text = f.readText()
            if (!text.contains("earchableSetting")) return@forEach
            for (m in start.findAll(text)) {
                val lineStart = text.lastIndexOf('\n', m.range.first) + 1
                val before = text.substring(lineStart, m.range.first).trimStart()
                // not calls: definitions and comments
                if (before.startsWith("//") || before.startsWith("*") || before.startsWith("/*") || Regex("""\bfun\b""").containsMatchIn(before)) continue
                val line = text.substring(0, m.range.first).count { it == '\n' } + 1
                val where = "src/main/java/${f.path.substringAfter("/src/main/java/")}:$line"
                fun fail(msg: String): Nothing = throw GradleException("Settings search index, $where: $msg")
                val args = splitArgs(text, m.range.last + 1) ?: fail("the call never closes")
                val values = HashMap<String, String>()
                var pos = 0
                for (a in args) {
                    val named = Regex("""^([a-zA-Z]+)\s*=(?!=)\s*(.+)$""", RegexOption.DOT_MATCHES_ALL).find(a)
                    if (named != null && named.groupValues[1] in names) values[named.groupValues[1]] = named.groupValues[2].trim()
                    else if (named != null && named.groupValues[1] == "content") continue
                    else if (a.startsWith("{")) continue // a trailing content lambda written inside the parentheses
                    else { if (pos >= 4) fail("too many arguments"); values[names[pos++]] = a }
                }
                val section = values["section"]?.let { sectionRe.find(it)?.groupValues?.get(1) }
                    ?: fail("the first argument must be SettingsSection.X (found: ${values["section"]})")
                val title = values["title"]?.takeIf { textRe.matches(it) }
                    ?: fail("the title must be an L text like L.settings.x.y (found: ${values["title"]})")
                val hint = values["hint"]?.let { if (it == "null") null else it.takeIf { h -> textRe.matches(h) } ?: fail("hint must be an L text (found: $it)") }
                fun literal(name: String): String? = values[name]?.let {
                    if (it == "null") null else literalRe.find(it)?.groupValues?.get(1)?.replace("\\\"", "\"")?.replace("\\\\", "\\")
                        ?: fail("$name must be a plain string literal (found: $it)")
                }
                val keywords = literal("keywords").orEmpty().replace('\t', ' ').replace('\n', ' ')
                val page = literal("page")
                val jarvis = literal("jarvis")
                val id = section + (page?.let { ":$it" } ?: "") + "/" + title.removePrefix("L.")
                rows.putIfAbsent(id, Row(id, section, title, hint, keywords, page, jarvis))
            }
        }

        val list = rows.values.toList()
        val out = StringBuilder()
        out.append("package ai.antigem.ui.settings.search\n\n")
        out.append("import ai.antigem.i18n.L\nimport ai.antigem.ui.settings.SettingsSection\n\n")
        out.append("/** Written by the generateSettingsIndex build task from the searchableSetting(…) / SearchableSetting(…) calls. Don't edit. */\n")
        out.append("internal object GeneratedSettingsIndex {\n")
        out.append("    const val COUNT = ${list.size}\n\n")
        // id, page, keywords, Jarvis key: tab-separated lines, in string constants of a safe size
        val data = list.joinToString("\n") { r -> listOf(r.id, r.page.orEmpty(), r.keywords, r.jarvis.orEmpty()).joinToString("\t") }
        val chunks = data.chunked(16000).ifEmpty { listOf("") }
        chunks.forEachIndexed { i, c -> out.append("    private const val D$i = ${kotlinString(c)}\n") }
        out.append("\n    /** One line per row: id, page, keywords, Jarvis key (tab-separated, empty = none). */\n")
        out.append("    val DATA: String get() = ${chunks.indices.joinToString(" + ") { "D$it" }}\n")
        // big `when`s split into functions of 400 branches (a method's code has a size limit)
        fun whenFun(name: String, type: String, default: String, value: (Row) -> String) {
            val parts = list.indices.chunked(400)
            out.append("\n    fun $name(i: Int): $type = when (i / 400) {\n")
            parts.forEachIndexed { p, _ -> out.append("        $p -> ${name}$p(i)\n") }
            out.append("        else -> $default\n    }\n")
            parts.forEachIndexed { p, idx ->
                out.append("\n    private fun ${name}$p(i: Int): $type = when (i) {\n")
                idx.forEach { i -> out.append("        $i -> ${value(list[i])}\n") }
                out.append("        else -> $default\n    }\n")
            }
        }
        whenFun("section", "SettingsSection", "SettingsSection.MAIN") { "SettingsSection.${it.section}" }
        whenFun("title", "String", "\"\"") { it.title }
        whenFun("hint", "String?", "null") { it.hint ?: "null" }
        out.append("}\n")

        val dir = outputDir.get().asFile.resolve("ai/antigem/ui/settings/search")
        dir.mkdirs()
        dir.resolve("GeneratedSettingsIndex.kt").writeText(out.toString())
        GuideWriter.write(
            guideAssets.get().asFile, guideVersion.get(), alphaChannel.get(),
            englishJson.get().asFile, guideNotes.get().asFile, sources.files,
            list.map { GuideWriter.Row(it.section, it.page, it.title, it.hint, it.keywords) }
        )
        logger.info("Settings search index: ${list.size} rows")
    }
}

val generateSettingsIndex = tasks.register<GenerateSettingsIndexTask>("generateSettingsIndex") {
    sources.from(fileTree("src/main/java") { include("**/*.kt") })
    outputDir.set(layout.buildDirectory.dir("generated/settingsIndex/kotlin"))
    englishJson.set(layout.projectDirectory.file("src/main/assets/i18n/en.json"))
    guideNotes.set(layout.projectDirectory.file("src/main/guide/app.md"))
    guideVersion.set("${releaseConfig.versionName} (${releaseConfig.channel}, build ${releaseConfig.versionCode})")
    alphaChannel.set(isAlphaBuild)
    guideAssets.set(layout.buildDirectory.dir("generated/settingsIndex/assets"))
}

// Checks version.json's version_codes against every version the file has had in git, so a release can't reuse a
// number or go below one (the file's shape is checked when the build is configured, at the top of this file):
//  - a new version_code must be higher than every one used before, prereleases included
//  - a version_code used before keeps its version_name (re-pushing the same version, e.g. to fix its changelog, is fine)
//  - a version_name already released (its tag v<name> exists, made by the release workflow) keeps its version_code:
//    its GitHub release would be overwritten. Only tags: a push whose release build failed was never released.
// Needs the full history: CI checks out with fetch-depth 0. Without git it is skipped, a shallow clone checks what
// history there is.
abstract class CheckVersionJsonTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val versionJson: RegularFileProperty

    @get:Internal
    abstract val repoDir: DirectoryProperty

    private fun git(stdin: String?, vararg args: String): ByteArray? = try {
        val process = ProcessBuilder(listOf("git", "-C", repoDir.get().asFile.absolutePath) + args)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        // written on its own thread: git answers while it reads, so both pipes have to move at once
        val writer = Thread { runCatching { process.outputStream.use { out -> stdin?.let { out.write(it.toByteArray()) } } } }
        writer.start()
        val out = process.inputStream.readBytes()
        writer.join()
        if (process.waitFor() == 0) out else null
    } catch (_: Exception) {
        null
    }

    @Suppress("UNCHECKED_CAST")
    private fun parse(text: String): Map<String, Any?>? = try {
        groovy.json.JsonSlurper().parseText(text) as? Map<String, Any?>
    } catch (_: Exception) {
        null
    }

    /** (version_code, version_name) of every channel in one version.json. */
    private fun releasesOf(json: Map<String, Any?>): List<Pair<Int, String>> =
        listOfNotNull<Map<*, *>>(json, json["beta"] as? Map<*, *>, json["alpha"] as? Map<*, *>).mapNotNull { r ->
            val code = (r["version_code"] as? Number)?.toInt() ?: return@mapNotNull null
            val name = r["version_name"] as? String ?: return@mapNotNull null
            code to name
        }

    private fun fail(message: String): Nothing = throw GradleException("version.json: $message")

    @TaskAction
    fun check() {
        val current = parse(versionJson.get().asFile.readText()) ?: return // its shape was checked at configuration
        val log = git(null, "log", "--format=%H", "--", "version.json")?.toString(Charsets.UTF_8)
        if (log == null) {
            logger.warn("version.json: git history unavailable, version_codes not checked against older versions")
            return
        }
        if (git(null, "rev-parse", "--is-shallow-repository")?.toString(Charsets.UTF_8)?.trim() == "true")
            logger.warn("version.json: shallow clone, version_codes checked only against the history it has")

        // every (version_code, version_name) the file has had, read in one go: `git cat-file --batch` answers each
        // "<commit>:version.json" with "<id> blob <size>\n<content>\n" ("<name> missing\n" where it didn't exist)
        val namesOfCode = HashMap<Int, MutableSet<String>>()
        val request = log.lines().filter { it.isNotBlank() }.joinToString("") { "$it:version.json\n" }
        val out = git(request, "cat-file", "--batch") ?: ByteArray(0)
        var i = 0
        while (i < out.size) {
            var eol = i
            while (eol < out.size && out[eol] != '\n'.code.toByte()) eol++
            if (eol == out.size) break
            val header = String(out, i, eol - i, Charsets.UTF_8).split(' ')
            i = eol + 1
            if (header.size != 3 || header[1] != "blob") continue
            val size = header[2].toIntOrNull() ?: break
            if (i + size > out.size) break
            parse(String(out, i, size, Charsets.UTF_8))?.let { json ->
                releasesOf(json).forEach { (code, name) -> namesOfCode.getOrPut(code) { mutableSetOf() } += name }
            }
            i += size + 1
        }

        val mine = releasesOf(current)
        val newest = namesOfCode.keys.maxOrNull()
        val next = ((namesOfCode.keys + mine.map { it.first }).maxOrNull() ?: 0) + 1
        mine.forEach { (code, name) ->
            val what = when {
                "-alpha" in name -> "the alpha $name"
                "-beta" in name -> "the beta $name"
                else -> name
            }
            val used = namesOfCode[code]
            if (used != null && name !in used) fail(
                "$what has version_code $code, which ${used.first()} already used. Every release takes a new number: use $next.")
            if (used == null && newest != null && code < newest) fail(
                "$what has version_code $code, lower than $newest (${namesOfCode.getValue(newest).first()}). " +
                    "Every release takes a new, higher number: use $next.")
            val tagged = git(null, "show", "refs/tags/v$name:version.json")?.toString(Charsets.UTF_8)?.let(::parse)
            val released = tagged?.let(::releasesOf)?.firstOrNull { it.second == name }?.first
            if (released != null && released != code) fail(
                "$name was already released with version_code $released (tag v$name): this release would overwrite it. " +
                    "Give it a new version_name, or put back version_code $released if it is the same release.")
        }
    }
}

val checkVersionJson = tasks.register<CheckVersionJsonTask>("checkVersionJson") {
    versionJson.set(versionFile)
    repoDir.set(rootProject.layout.projectDirectory)
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(checkVersionJson) }

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin?.addGeneratedSourceDirectory(generateChangelog, GenerateChangelogTask::outputDir)
        variant.sources.kotlin?.addGeneratedSourceDirectory(generateSettingsIndex, GenerateSettingsIndexTask::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(generateSettingsIndex, GenerateSettingsIndexTask::guideAssets)

        val buildType = variant.buildType ?: "release"
        variant.applicationId.set(releaseConfig.appId(buildType))
        // Escape Android resource string syntax so overrides such as "Sam's Alpha" stay literal.
        val label = releaseConfig.appName(buildType).replace("\\", "\\\\").replace("\"", "\\\"").replace("'", "\\'")
        variant.resValues.put(variant.makeResValueKey("string", "app_name"), ResValue(label, null))

        val termuxAm = tasks.register<TermuxAmAssetTask>("termuxAm${variant.name.replaceFirstChar { it.uppercase() }}") {
            dependsOn(":termux-am:assemble${buildType.replaceFirstChar { it.uppercase() }}")
            apkDir.set(project(":termux-am").layout.buildDirectory.dir("outputs/apk/$buildType"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(termuxAm, TermuxAmAssetTask::outputDir)

        // the Ubuntu chroot's Linux bridge: only in the builds with the chroot (the -chroot and x86_64 APKs, debug)
        if (hasChroot(buildType)) {
            val linuxBridge = tasks.register<LinuxBridgeAssetTask>("linuxBridgeAsset${variant.name.replaceFirstChar { it.uppercase() }}") {
                dependsOn(buildAgyIdeBridgeLinux)
                rawBridge.set(agyIdeBridgeLinuxRaw)
            }
            variant.sources.assets?.addGeneratedSourceDirectory(linuxBridge, LinuxBridgeAssetTask::outputDir)
        }

        // the Network Interceptor engine: packed only into the builds that don't download it (debug by default)
        if (bundlesNetcap(buildType)) {
            val engineAsset = tasks.register<NetcapAssetTask>("netcapAsset${variant.name.replaceFirstChar { it.uppercase() }}") {
                dependsOn(buildNetcap)
                rawEngine.set(netcapRaw)
            }
            variant.sources.assets?.addGeneratedSourceDirectory(engineAsset, NetcapAssetTask::outputDir)
        }
    }
}
