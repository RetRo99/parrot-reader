# Parrot

An ebook and audiobook reader for **Android**, **iPhone**, and **Web**, built with **Kotlin Multiplatform** and **Compose Multiplatform**.

Parrot reads books from your device, self-hosted servers ([Storyteller](https://gitlab.com/smoores/storyteller), [Audiobookshelf](https://www.audiobookshelf.org/), WebDAV, KoSync), Dropbox, OPDS catalogues, Hardcover, and Parrot Cloud — keeping your reading place, highlights, bookmarks, and statistics in sync across devices.

Current version: **1.0.3** · Release notes: [CHANGELOG.md](CHANGELOG.md)

## Features

### Reading & Listening
- **Multi-format reader**: EPUB, PDF, MOBI, and CBZ with custom fonts, font weight, text normalization, Day / Night / E-ink themes, margins, configurable tap zones, volume-button navigation, full-text search, and table of contents.
- **Audiobook player**: chapter navigation, mini player, sleep timer (with postpone), audio options (Skip silence, Volume boost +3/+6 dB, Smart rewind), lock-screen controls, background playback, and **Android Auto**.
- **Read along & linked audio**: synchronized text highlighting with narration for EPUB 3 Media Overlays and linked ebook + audiobook pairs.
- **On-device Read Aloud**: offline neural TTS voices (Kokoro and Supertonic) downloaded on demand with resumable, checksum-verified voice pack updates and ahead-of-time chapter preparation.
- **Offline English dictionary**: powered by Open English WordNet.
- **Bookmarks, highlights, notes, and saved words**: collected in one place and exportable.
- **Reading statistics**: time spent, reading sessions, streaks, and reading history (syncable across devices).
- **Starter classics**: ships with three public-domain Standard Ebooks editions (*Sherlock Holmes*, *Frankenstein*, *Pride and Prejudice*) so a fresh library is ready to read offline immediately.
- **Localized in 6 languages**: English, German, Spanish, French, Italian, and Portuguese.

### Book Sources & Sync
- **Local files**: import DRM-free EPUB, PDF, MOBI, CBZ, and audiobook files.
- **Self-hosted servers**: Storyteller, Audiobookshelf, WebDAV, and KoSync (multiple servers supported).
- **Dropbox**: read-only access to your Dropbox library on Android, iOS, and Web — books download on demand without requiring a Parrot account.
- **OPDS catalogues**: browse and download from Project Gutenberg, Calibre, Kavita, Komga, and other OPDS 1.x / 2.0 feeds (with offline page caching).
- **Hardcover & Parrot Cloud**: optional account for syncing reading position, reader settings, saved items, statistics, and book files across devices.
- **Smart conflict resolution**: quiet automatic settlement when one device is clearly newer and further, with a clear prompt only for genuinely ambiguous conflicts.
- **Profiles**: keep each person's libraries, servers, and reading progress separate.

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
- **Supabase (Cloud Sync)**: Replace `https://your-project.supabase.co` and `YOUR_SUPABASE_PUBLISHABLE_KEY` in `androidApp/src/main/AndroidManifest.xml`, `iosApp/iosApp/Info.plist`, and `web/app/src/wasmJsMain/resources/cloud-config.js` with your own Supabase instance. *(The hosted Parrot Cloud backend is maintained separately.)*
- **Dropbox**: Replace `YOUR_DROPBOX_APP_KEY` in `androidApp/src/main/AndroidManifest.xml`, `androidApp/src/debug/AndroidManifest.xml`, `iosApp/iosApp.xcodeproj/project.pbxproj`, and `web/app/src/wasmJsMain/resources/cloud-config.js` if you want Dropbox OAuth in your own build.
- **Release signing (Android)**: Create a `keystore.properties` file at the repo root with `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`.

## Project Structure

```text
├── androidApp/            # Android app shell, manifest, widgets, Android Auto, foreground services
├── iosApp/                # iOS Xcode project, Swift host, widgets
├── composeApp/            # Shared Compose Multiplatform entry point and DI wiring
├── web/                   # Kotlin/WasmJs web application
├── feature/
│   ├── auth/              # Server authentication
│   ├── books/             # Library shelf, book details, series
│   ├── catalogue/         # OPDS catalogue browsing and downloads
│   ├── cloud-account/     # Parrot Cloud account management
│   ├── dropbox/           # Dropbox folder picker and connection UI
│   ├── home/              # Home navigation and tabs
│   ├── login/             # Adding servers and sign-in flows
│   ├── onboarding/        # First-run onboarding
│   ├── reader/            # EPUB/PDF/MOBI/CBZ reader, audio player, read aloud, alignment
│   ├── saved/             # Bookmarks, highlights, notes, saved words
│   ├── settings/          # App and reader settings
│   ├── statistics/        # Reading statistics
│   └── sync/              # Cross-device sync
├── lib/
│   ├── analytics/         # Analytics abstraction
│   ├── cloud/             # Parrot Cloud client
│   ├── database/          # SQLDelight database and migrations
│   ├── dictionary/        # Offline English dictionary
│   ├── epub/, mobi/       # Ebook format parsers
│   ├── g2p/, packs/       # On-device G2P and downloadable voice/data packs
│   ├── hardcover/         # Hardcover integration
│   ├── network/, opds/    # Ktor networking and OPDS 1.x / 2.0 parsing
│   ├── preferences/       # DataStore preferences
│   ├── server/            # Common book-source abstraction
│   ├── server-*/          # Local, Storyteller, Audiobookshelf, Dropbox, WebDAV, KoSync, OPDS, Parrot Cloud
│   └── user/              # Profiles and server accounts
├── base/, base-ui/        # Shared utilities, design tokens, and UI components
├── baselineprofile/       # Android Baseline Profile generator
└── translations/          # Multi-language string resources
```

## Tech Stack

Kotlin Multiplatform, Compose Multiplatform, Koin (with annotations), Ktor, SQLDelight, DataStore, Readium, Coil, ONNX Runtime / sherpa-onnx for on-device speech, and Supabase for Parrot Cloud.

## License

Parrot is licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)**. See [LICENSE](LICENSE) for the full text.
