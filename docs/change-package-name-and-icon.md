# Customize the AntiGem package ID, app name and icon

You can change the package ID and launcher name with build flags. Leave the source files in place.
After [setting up the build tools](../README.md#building-from-source), run **one** of these commands from the repository root.

**Gradle** writes the debug APK to `app/build/outputs/apk/debug/`.

```bash
./gradlew :app:assembleDebug -PappId=io.mycoder -PappName="My Coder"
```

**The build script** also copies a versioned APK to `output/`.

```bash
./scripts/build_all_apks.sh --app-id io.mycoder --app-name "My Coder"
```

Both examples build a separate app called **My Coder**. Replace `io.mycoder` with your own unique
10-character ID. Quote names with spaces. The script also accepts `--app-id=io.mycoder` and `--app-name="My Coder"`.

## 1. Choose a package ID

Gradle checks the ID before building. The same rules apply to debug and release builds.

- Use exactly **10 ASCII characters**, counting the dots.
- Use at least two dot-separated parts. Start each part with a letter and use only letters, digits and underscores.
- Pick an ID you control. Avoid `com.termux` and the IDs in the defaults table below.

For example, `io.mycoder` and `dev.agentx` both fit. `my.app` is too short and `com.example.myapp` is too long.

Termux binaries contain paths such as `/data/data/com.termux/files/usr`. AntiGem replaces the package ID
byte for byte when setting up Linux. Matching the length of `com.termux` lets it rewrite paths without moving
the rest of the binary.

## 2. Change the package name

Use `-PappId` or `--app-id` on its own to keep the default display name. A different ID gives the app its own
Android data directory. To install debug and release builds side by side, give each a different ID in separate
build commands.

### Defaults without overrides

| Build | Package ID | Launcher name |
|---|---|---|
| Debug, arm64 | `ai.antidev` | AntiGem Dev |
| Debug, x86_64 | `ai.antigem` | AntiGem Dev |
| Stable release | `ai.antigem` | AntiGem |
| Beta release | `ai.antigem` | AntiGem Beta |
| Alpha release | `ai.antialp` | Alpha |

The highest `version_code` in [version.json](../version.json) selects the release channel. Changing the ID
or label leaves the channel unchanged. An Alpha release with a custom name still shows the tester notice
on first launch and checks only for Alpha updates. Debug builds skip update checks.

[ReleaseConfig.kt](../buildSrc/src/main/kotlin/ai/antigem/build/ReleaseConfig.kt) supplies the same ID to the
app and its bundled `am.apk`. Keep the Kotlin namespace `ai.antigem`, manifest class names and source folders
as they are. Keep the original package in `TermuxRelocation.kt` so restores can recognize stable backup paths.

### Release builds and GitHub Actions

Once you have [configured signing](#5-signing-key), use a release ID distinct from the debug example.

```bash
./scripts/build_all_apks.sh --release --app-id dev.agentx --app-name "My Coder"
```

Add `--chroot` for the arm64 chroot APK or `--x86_64` for x86_64. With Gradle, use `:app:assembleRelease`
with the same `-PappId` and `-PappName` properties. Keep the same ID and signing key across updates.

For Alpha releases in a fork, set these two values under `env` in the [release workflow](../.github/workflows/release.yml).

```yaml
ALPHA_APP_ID: dev.agentx
ALPHA_APP_NAME: "My Coder"
```

The workflow passes them to all three Alpha APK builds. Stable and beta use the defaults above.
APK filenames keep the `AntiGem-v<version>` prefix so the updater can locate each variant.

## 3. Change the app name

To change only the launcher and About name, omit the ID flag.

```bash
./scripts/build_all_apks.sh --app-name "My Coder"
```

Changing just the name keeps the same Android identity. Gradle generates `app_name` for each variant.
Adding another `app_name` in XML can cause a duplicate resource error.

Optional launcher entries still have their own labels in [strings.xml](../app/src/main/res/values/strings.xml).
The keys are `anti_term_name`, `interceptor_name` and `termux_name`. In-app copy lives in
[en.json](../app/src/main/assets/i18n/en.json).

## 4. Change the icon

The launcher icon is an **adaptive icon** (a foreground layer on a background layer), plus PNGs for old Android
versions:

| File | What it is |
|---|---|
| `app/src/main/res/drawable/ic_launcher_foreground.xml` | the icon's foreground (vector) |
| `app/src/main/res/drawable/ic_launcher_background.xml` | the icon's background (vector) |
| `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml` | put the two layers together (Android 8+) |
| `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png`, `ic_launcher_round.png` | PNG icons (Android 7) |

**The easy way:** in Android Studio, right-click `app/src/main/res` → **New → Image Asset**, choose
**Launcher Icons (Adaptive and Legacy)**, keep the name **`ic_launcher`**, pick your image and finish. It overwrites
exactly the files above. Because the name stays the same, the manifest needs no change.

The same `ic_launcher` is also used for the in-app app icon, the home-screen widgets and the Terminal and Interceptor
launcher entries, so they change with it.

Optional, for a complete rebrand:

| File | What it is |
|---|---|
| `app/src/main/res/drawable-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_notif_antigem.png` | the small notification icon (white-on-transparent PNGs; avoid XML vectors/adaptive icons so OEM SystemUIs like Infinix XOS don't reject them) |
| `app/src/main/res/drawable/splash_prism_animated.xml` | the animated logo of the start screen |
| `app/src/main/res/drawable/splash_wordmark.xml` | the "AntiGem" wordmark under it (Android 12+) |
| `app/src/main/res/drawable/splash_background.xml`, `res/values/splash_colors.xml` | the start screen's background |
| `app/src/main/res/drawable/ic_termux_foreground.xml`, `ic_termux_background.xml` | the icon of the "Termux" classic terminal entry |

---

## 5. Signing key

The release build signs with `app/release.jks` (`signingConfigs { create("release") { … } }` in
`app/build.gradle.kts`). That file is **not** in the repository (it is in `.gitignore`), so make your own:

```sh
keytool -genkeypair -v -keystore app/release.jks -alias mykey -keyalg RSA -keysize 4096 -validity 10000
```

Then set `storePassword`, `keyAlias` and `keyPassword` in `signingConfigs` to your values. Do not commit your keystore
or its passwords. Debug builds use Android Studio's debug key and need nothing.

---

## 6. Running next to the real AntiGem on one phone

The build selects local ports automatically. A custom release can run alongside stable AntiGem and AntiGem Dev.

| Build | Bridge | Hub | Browser MCP |
|---|---:|---:|---:|
| Release with `ai.antigem` | 1236 | 1237 | 8767 |
| Any debug build | 1238 | 1239 | 8768 |
| Alpha or any other release ID | 1240 | 1241 | 8769 |

Two apps in the same row can compete for the same ports. For example, a custom debug app shares ports
with AntiGem Dev, and a custom release shares ports with Alpha. Stop one before running the other.
On rooted phones, the Ubuntu chroot also uses the shared base directory `/data/local/antigem`.

## 7. Other things that still point at AntiGem

Before distributing your own build, review these separately.

- **Updates.** [AppUpdateManager.kt](../app/src/main/java/ai/antigem/data/updater/AppUpdateManager.kt) still
  reads AntiGem’s version feed and downloads its APKs. For your own updates, point both the feed and APK URLs
  at releases signed with your key and built with your ID.
- **Links.** The Alpha notice, About page and crash reporter still link to AntiGem’s releases and issue tracker.
- **Companion apps.** The flags apply to the main app. Termux:X11 and Termux:API are separate projects.

## 8. After installing the app

Open the new app and set up Linux in its own data directory. AntiGem adapts the Termux bootstrap, paths in
stable AntiGem backups and the bundled backup, restore and Git helper scripts to the installed ID.

Some `termux-tools` scripts in a restored environment may still refer to the original app. Reinstalling
`termux-tools` can refresh those scripts. Commands that explicitly target a class such as
`io.mycoder.app.TermuxService` can still fail because the Android classes remain under `ai.antigem.app`.

## 9. Check that it works

For the debug example, look for **My Coder** in the launcher. After local Linux setup, run this in its terminal.

```sh
echo "$PREFIX"
```

The expected path is `/data/data/io.mycoder/files/usr`. Substitute your own package ID if you chose another one.

## 10. Troubleshooting

| Symptom | What to do |
|---|---|
| Gradle rejects `-PappId` | Count the dots as characters and check the [ID rules](#1-choose-a-package-id). |
| The name changes but there is no second app | Set a distinct `--app-id` as well as `--app-name`. |
| A later build uses the default ID or name | Pass the flags again on each build. |
| Android reports an incompatible update or shared user | Use the signing key of the installed app, or choose a new ID for a separate installation. |
| The bridge fails while another build is running | Compare the [port assignments](#6-running-next-to-the-real-antigem-on-one-phone). |
