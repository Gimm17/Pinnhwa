<div align="center">

<img src="./app/src/main/ic_launcher-playstore.png" alt="Pinnhwa Logo" width="120" height="120" />

# Pinnhwa

**A customized, feature-rich fork of [Futon](https://github.com/AppFuton/Futon) for Android — built for reliable manga/manhwa reading, Indonesian scanlation resilience, AI-assisted translation & recaps, Discord Rich Presence, reading streaks, and seamless broken-source migration.**

<p>
  <img src="https://img.shields.io/badge/Android-6.0%2B%20(API%2023--36)-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 6.0+" />
  <img src="https://img.shields.io/badge/Kotlin-Android-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Package-io.github.pinnwha.app-0F172A?style=for-the-badge" alt="Package ID" />
  <a href="https://github.com/AppFuton/Futon"><img src="https://img.shields.io/badge/Forked%20From-AppFuton%2FFuton-1E293B?style=for-the-badge&logo=github" alt="Forked from Futon" /></a>
  <a href="./LICENSE"><img src="https://img.shields.io/github/license/Gimm17/Pinnhwa?style=for-the-badge" alt="License" /></a>
</p>

</div>

---

## Overview

**Pinnhwa** builds on top of the open-source [Futon](https://github.com/AppFuton/Futon) (Kotatsu fork) manga and light novel reader, adding quality-of-life improvements, AI tools, library recovery workflows, and parser/network hardening tailored for daily manhwa and manga reading.

| Area | Highlights |
| --- | --- |
| **Library Recovery** | Scan Favorites for dead, missing, broken, or `404`/`521` sources and migrate **Automatically** (most complete healthy match) or **Manually** while preserving chapter read history & bookmarks |
| **Network & Parsers** | Automatic retry on transient `502`/`503`/`504`/`520–524` server errors, improved mirror switching, dynamic domain overrides, and updated Indonesian parser implementations |
| **AI Reader Suite** | In-reader page translation overlay + bubble transcript sheet, AI Story Recap per series, and AI Vibe Discovery (supports Gemini, OpenAI, OpenRouter, Anthropic & Custom endpoints) |
| **Discord Rich Presence** | Custom Application ID option, foreground presence service, live settings preview card, lifecycle sync across Manga, Novel & PDF readers, and NSFW incognito guard |
| **Stats & Gamification** | Daily reading streak calculator, milestone achievements dashboard, persona titles, and shareable Wrapped summary cards |
| **Custom Identity** | Dedicated **Pinnhwa** branding (`io.github.pinnwha.app`), custom app/shortcut/notification icons, `pinnhwa://` deep links, and safe debug key handling |

---

## What's New Beyond Upstream Futon

### 1. Automatic & Manual Source Replacement (History-Preserving)
When a source shuts down, returns `404` / `521`, gets marked broken, or loses chapters:
- **Library Broken Source Scanner (`Favorites → Fix broken sources`)**: Scans either the active Favorites category or the entire library to surface titles affected by missing/disabled/broken parsers, server downtime (`521`/DNS/SSL/timeout), `404`, or empty chapter lists—along with saved reading progress badges.
- **Auto or Manual Choice**: Available from the Favorites scanner sheet, multi-select ActionMode, manga Details menu, and the unavailable-manga error dialog (`MangaUnavailableDialog`).
- **Complete Match Scoring + Liveness Check**: Auto mode matches titles (`titleSimilarity`), prioritizes same-language then cross-language sources, verifies live chapter pages (first & last chapter), and selects the most complete healthy replacement.
- **Accurate Reading Progress & Bookmark Migration**: Uses cached Room chapters (`ChaptersDao`) and `HistoryChapterMapper` (matching `(volume, number)`, cross-volume number, title-parsed chapter numbers, or bounded `chaptersCount` fallback) so migrating to a source with more chapters keeps your exact read position and leaves newer chapters unread. Bookmarks and reader preferences are carried over as well.

### 2. Network Resilience & Indonesian Parser Upgrades
- **Transient Server Error Auto-Retry**: Retries `502`, `503`, `504`, `520`, `521`, `522`, and `524` responses with exponential backoff in both `ParserMangaRepository` and `PageLoader`.
- **Mirror Switcher & Domain Normalization**: Safely cleans user-entered URLs (`https://`, trailing paths/slashes) via `SourceDomainOverrides`, clears obsolete cached domains, and invalidates cached repositories immediately after source settings change.
- **Parser Overrides Included**:
  - `IkiruV1Parser` (updated v1 API endpoints)
  - `SoulScansV1Parser`
  - `CosmicScansV1Parser`
  - `SoftkomikV2Parser`
  - `ManhwaIndoV2Parser`
  - `RyukomikV2Parser`

### 3. AI Assistant Suite
Configure once in **Settings → AI** (supports **Gemini**, **OpenAI**, **OpenRouter**, **Anthropic**, or any **Custom OpenAI-compatible** endpoint; API keys are excluded from backups):
- **In-Reader Page Translation**: One-tap translate overlay (`AI_TRANSLATE` reader action) capturing either the current viewport or page image, rendering positioned translated speech bubbles plus an interactive **AI Transcript** bottom sheet.
- **AI Story Recap**: Generates cached character lists, key plot events, and cliffhanger recaps up to your current chapter from Manga Details.
- **AI Vibe Discovery**: Describe the mood, tropes, or story vibe you want from **Explore** and get tailored recommendations matched against sources.

### 4. Discord Rich Presence Enhancements
- Dedicated `DiscordPresenceService` notification and `DiscordLifecycleObserver` tracking across standard Manga Reader, Novel Reader, and PDF Reader.
- Configurable Discord Application ID with reset support, activity type switching, live preview widget in Discord Settings, and automatic incognito/NSFW suppression.

### 5. Reading Streak, Achievements & Wrapped
- Tracks consecutive reading days (`ReadingStreakCalculator`), unlocks tiered milestones across chapters read, streaks, and total pages (`AchievementCatalog`), and renders shareable **Wrapped** summary cards (`WrappedCardRenderer`).

---

## Core Inherited Capabilities

- **1,200+ Manga Sources & Light Novels** (plus Mihon/Tachiyomi extension compatibility)
- **Dual Manga & Light Novel Reader** with Webtoon, Standard, EPUB, CBZ, and vertical PDF support
- **Offline Downloads**, local storage indexing, encrypted/biometric app lock, and cross-device sync
- **External Trackers**: AniList, MyAnimeList, Shikimori, and Kitsu
- **Material You UI** adaptive across phones, foldables, and tablets

---

## Development Setup

### Prerequisites
- **JDK 17 or JDK 21** (Temurin recommended)
- **Android SDK** (`compileSdk` / `targetSdk` 36, `minSdk` 23)
- **Gradle Wrapper** (included via `./gradlew` / `.\gradlew.bat`)

### Build & Run

```bash
# 1. Clone the repository
git clone https://github.com/Gimm17/Pinnhwa.git
cd Pinnhwa

# 2. Build Debug APK
./gradlew assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk

# 3. Install via ADB
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Testing & Verification

```bash
# Run all JVM unit tests
./gradlew testDebugUnitTest

# Run targeted unit test suites
./gradlew testDebugUnitTest --tests "io.github.landwarderer.futon.alternatives.*"
./gradlew testDebugUnitTest --tests "io.github.landwarderer.futon.core.parser.*"
./gradlew testDebugUnitTest --tests "io.github.landwarderer.futon.ai.*"

# Run Android lint
./gradlew lintDebug
```

---

## Project Architecture Highlights

```text
app/src/main/kotlin/io/github/landwarderer/futon/
├── ai/                 # Multi-provider AI client, Room cache (DB v32), recap, vibe & page translation
├── alternatives/       # Broken source scanner, AutoFix & MigrateUseCase (HistoryChapterMapper)
├── core/
│   ├── parser/         # Updated ID parser overrides, SourceDomainOverrides, MirrorSwitcher & retry
│   └── util/ext/       # Transient HTTP 5xx/52x retry & unavailable source exception detection
├── details/            # Series details, AI Recap sheet & unavailable-source Auto/Manual actions
├── explore/            # Catalog discovery + AI Vibe Discovery screen
├── favourites/         # Library categories + toolbar broken-source fixer & batch replace
├── reader/             # Comic/Webtoon reader + AI translation bubble overlay & transcript sheet
├── scrobbling/discord/ # Discord RPC gateway, lifecycle observer & foreground service
└── stats/              # Streak calculator, achievements catalog & Wrapped card renderer
```

---

## Acknowledgements & License

- Upstream project: [AppFuton/Futon](https://github.com/AppFuton/Futon) & [Kotatsu](https://github.com/KotatsuApp/Kotatsu)
- Parsers ecosystem: [Kotatsu-Redo / kotatsu-parsers-redo](https://github.com/Kotatsu-Redo/kotatsu-parsers-redo)
- Licensed under the terms of the [LICENSE](./LICENSE) file in this repository.
