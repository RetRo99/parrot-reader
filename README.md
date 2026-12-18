# Parrot

An ebook and audiobook reader for **Android**, **iPhone**, and **Web**, built with **Kotlin Multiplatform** and **Compose Multiplatform**.

Parrot reads books from your device, self-hosted servers ([Storyteller](https://gitlab.com/smoores/storyteller), [Audiobookshelf](https://www.audiobookshelf.org/), WebDAV, KoSync), OPDS catalogues, Dropbox, and Parrot Cloud, keeping your reading progress, highlights, bookmarks, and statistics in sync across devices.

Release notes are in [CHANGELOG.md](CHANGELOG.md).

## Features

### Reading & Listening
- **EPUB, MOBI, and PDF reader** with custom fonts, font weight, Day / Night / E-ink themes, margins, configurable tap zones, full-text search, and table of contents.
- **Audiobook player** with chapter navigation, sleep timer, lock-screen controls, and Android Auto support.
- **Read along**: synchronized text highlighting with narration for books with Media Overlays or linked audio.
- **On-device Read Aloud**: offline neural TTS voices (Kokoro and Supertonic) downloaded on demand, with chapter preparation ahead of playback.
- **Offline English dictionary** powered by Open English WordNet.
- **Bookmarks, highlights, and saved words**, collected in one place and exportable.
- **Reading statistics**: time spent, sessions, streaks, and reading history.

### Book Sources & Sync
- **Local files**: import DRM-free EPUB, MOBI, PDF, and audiobook files.
- **Self-hosted servers**: Storyteller, Audiobookshelf, WebDAV, and KoSync (multiple servers supported).
- **OPDS catalogues**: Project Gutenberg, Calibre, Kavita, Komga, and other OPDS feeds.
- **Cloud & tracking**: Dropbox, Hardcover, and optional Parrot Cloud sync.
- **Profiles**: keep separate libraries, servers, and reading progress per profile.

## Platforms

| Platform | Requirements |
|---|---|
| **Android** | Android 10 (API 29) and later |
| **iOS** | iOS 18.2+ (Xcode + CocoaPods) |
| **Web** | Kotlin/WasmJs (`web/`) |

## Building from Source

### Prerequisites
- **JDK 17+** and the **Android SDK** (Android Studio includes both)
- **Xcode** and **CocoaPods** (for iOS)

### Android (Debug)
```bash
./gradlew :androidApp:assembleDebug
```

### Host Tests & Database Migration Verification
```bash
./gradlew testAndroidHostTest :lib:database:implementation:verifySqlDelightMigration --continue
```

### iOS
Open `iosApp/iosApp.xcworkspace` in Xcode, set `TEAM_ID` in `iosApp/Configuration/Config.xcconfig`, and run.

### Web (WasmJs)
```bash
./gradlew :web:app:compileKotlinWasmJs
```

## Optional Third-Party Configuration

Placeholder configuration files are included so debug builds compile out of the box without any external accounts:

- **Firebase**: Replace `androidApp/google-services.json` and `iosApp/iosApp/GoogleService-Info.plist` with your own Firebase project files if you want Analytics/Crashlytics.
- **Supabase (Cloud Sync)**: Replace `https://your-project.supabase.co` and `YOUR_SUPABASE_PUBLISHABLE_KEY` in `androidApp/src/main/AndroidManifest.xml`, `iosApp/iosApp/Info.plist`, and `web/app/src/wasmJsMain/resources/cloud-config.js` with your own Supabase instance. *(The Parrot Cloud backend is maintained separately.)*
- **Dropbox**: Replace `YOUR_DROPBOX_APP_KEY` in `androidApp/src/main/AndroidManifest.xml`, `androidApp/src/debug/AndroidManifest.xml`, `iosApp/iosApp.xcodeproj/project.pbxproj`, and `web/app/src/wasmJsMain/resources/cloud-config.js` if you want Dropbox OAuth in your own build.
- **Release signing (Android)**: Create a `keystore.properties` file at the repo root with `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`.

## Project Structure

- `androidApp/` — Android application shell, manifest, widgets, Android Auto, foreground services
- `iosApp/` — Xcode project, Swift host, widgets
- `composeApp/` — Shared Compose Multiplatform entry point and DI wiring
- `web/` — Kotlin/WasmJs web application
- `feature/` — Feature modules split into `domain`, `data`, and `ui`
- `lib/` — Shared libraries (EPUB, MOBI, database, dictionary, G2P, voice packs, server connectors)
- `base/` & `base-ui/` — Core utilities, design tokens, and shared UI components
- `translations/` — Multi-language string resources

## License

Parrot is licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)**. See [LICENSE](LICENSE) for the full text.
