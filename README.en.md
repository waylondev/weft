<img src="docs/img/weft-icon-512.png" width="72" height="72" alt="Weft logo" />

# Weft

**Weaving many video sources into one screen.** A TV-first Android player: a thin host plus
pluggable providers, with all business logic in a pure-Kotlin layer — **adding a new source is one
module, and the UI never changes**. The same APK installs on phones.

[中文](README.md) · Home: <https://waylondev.github.io/weft/>

[![Weft demo](docs/img/demo-preview.gif)](docs/media/weft-demo.mp4)

[![Download the latest APK](https://img.shields.io/badge/Download_latest_APK-2ea44f?style=for-the-badge&logo=android&logoColor=white)](https://github.com/waylondev/weft/releases/latest)

[Product page](https://waylondev.github.io/weft/) ｜ [44-second real-device demo](docs/media/weft-demo.mp4) ｜ Apache-2.0 · minSdk 26

Three things that actually differ on a TV:

- **Remote control:** every key press has a deterministic landing. Focus chains are written down explicitly (navigation, row-to-row, in-row, entry landing) and unit-tested instead of being inferred from layout geometry.
- **Sources are plugins:** a new source is one module plus one registration line in `di/AppModule.kt`; home / search / detail / player are shared, and the UI never changes.
- **Data stays local:** favourites, history and offline cache live in one local store. Once you sign in to Bilibili, favouriting also writes to your default cloud folder (write-only, failures never roll back the local state); nothing is ever pulled back over the local store.

Install: grab `weft-*-release.apk` from Releases, or `adb install -r weft-<version>-release.apk`. The same APK installs on phones.

[![ci](https://github.com/waylondev/weft/actions/workflows/ci.yml/badge.svg)](https://github.com/waylondev/weft/actions/workflows/ci.yml)
[![license](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![latest release](https://img.shields.io/github/v/release/waylondev/weft?label=release)](https://github.com/waylondev/weft/releases/latest)

## What's different

| | The usual approach | Weft |
|---|---|---|
| Multi-source | One bespoke UI per source | Sources are plugins: one module + one registration line; home / search / detail / player are shared |
| Remote control | Focus inferred from layout geometry | Focus chains are explicit (navigation, row-to-row, in-row, entry landing) and unit-tested |
| Home | A dozen sections, each fetching its own feed | Two levels only: **Recommended** (real upstream feed) / **Trending** (pick a category) — one request on first paint |
| AI | A chat box that hands you made-up titles | Only "human sentence → search terms"; every item on screen comes from a real search |
| Data | History and favourites live in the cloud | A local unified store is the single source of truth; cloud folders are an optional write-only adapter, never a two-way sync |

## What it does

- **Home**: Recommended / Trending; Trending covers anime, film, games, knowledge, music, life, all-site and live; watched items disappear from the feed; resume and watch history live under *Mine*
- **Search**: searches the current source (picked from the brand switcher at top-left of Home); sort and query share a row; real pagination with no duplicate padding; empty state offers hot searches and recent queries; unsupported filters / sorts / AI are hidden rather than shown broken
- **Playback**: Media3 with candidate-fallback orchestration (switch bitrate, retry, fail fast on DRM), resume, speed, quality, subtitle tracks
- **Danmaku**: self-drawn layer with lane de-overlap; size / opacity / area adjustable and persisted; long videos fetched in segments
- **Highlights**: on-device danmaku-density ranking of the hottest moments, one tap from the control bar (fully local, no AI)
- **Detail / live / multi-part / comments / favourites / offline cache / source manager**: not-live-yet, no-stream and network failure are explained separately
- **AI (optional)**: one-sentence playlist building and long-sentence query splitting; with no gateway configured, no AI entry point appears at all

## Architecture

```
app/android-tv     TV app (Compose for TV, Media3)
ui/*               design tokens and shared focus / card / row components
core/*             model / provider contract / network / storage / playback orchestration / AI contract / local usage log
ai/openai          OpenAI-compatible implementation (own endpoint + key, off by default)
provider/*         one module per source
```

Three hard rules: `core/*` never depends on business or UI code (the one exception is `core/analytics`, a
pure-Android local usage log that needs `Context` for its private directory and toggle, and depends on no
other core module); `provider/*` never depends on UI or playback;
a new source = one module + one line in `di/AppModule.kt`.

## Built-in sources

| Source | Default | Notes |
|---|---|---|
| Bilibili | on | Recommended / Trending categories + live + related, segmented danmaku, comments, multi-part; QR login optionally reads cloud favourites / watch-later / history, likes are a logged-in, source-specific action, cloud never syncs back over local (playback currently capped at 720p) |
| AcFun | on | 12 ranking categories (10 items each, no upstream pagination) + search; 5 HLS renditions; danmaku (full pagination, advanced danmaku not rendered); multi-part episodes resolve per part |
| My playlist | off | Bring your own M3U; no playlist is bundled and none is licensed by this project |

Only these three are wired at runtime. Demo, PeerTube and Internet Archive modules still exist under
`provider/`; they were unstable or low quality in testing — add one line back in `di/AppModule.kt` to
enable them.

## Build and test

```bash
./gradlew allTests                        # unit tests for all KMP modules
./gradlew :app:android-tv:testDebugUnitTest
./gradlew :app:android-tv:assembleRelease # bring your own keystore
```

Everything provable without a device runs in CI: partial-failure semantics of aggregation,
fallback classification, danmaku segment parsing, AI intent/playlist parsing tolerance, the remote
nine-key state machine, control-bar auto-hide, and Home/Search view-model behaviour. Only "picture and
decode performance" needs hardware.

You can also look at the UI without a device:
`WEFT_SCREENSHOT=1 ./gradlew :app:android-tv:testDebugUnitTest --tests "*ScreenshotTest*"` renders real
Compose components into 1920×1080 PNGs under `build/screenshots/` (Robolectric + Compose UI Test,
skipped in CI).

## Documentation

- [Product page](https://waylondev.github.io/weft/) — every capability and trade-off on one page (the
  hero embeds a real device recording)
- `docs/media/weft-demo.mp4` — that demo video; drop a new file with the same name to update it, the HTML
  needs no edit
- `docs/provider-contract.md` — everything you need to add a source
- `docs/bilibili-api-reference.md` — Bilibili endpoint cheat sheet
- [Product & interaction principles](docs/product-principles.md) — direction, UX consistency, release
  regression checklist (read before changing UI)
- `docs/adr/` — decisions worth remembering

## AI setup

Settings → AI assistant → endpoint / model / API key → enable → "Test once". Any OpenAI-compatible
gateway works (OpenAI, DeepSeek, Qwen, a local Ollama). Only the sentence you type for that request
(≤200 chars) is sent; history, favourites and login state never leave the device.

## Disclaimer

- This project ships **no content, no playlists and no stream URLs**. Providers only call the public
  endpoints of the platforms they integrate; Weft is a client, not a content service.
- M3U playlists are user-supplied. The project does not host, authorise or vet any playlist content.
- Platform names, logos and content belong to their respective owners. Use the app in line with each
  platform's terms and your local law.

## About the name

**weft** is the thread a loom shoots across the warp: it produces no content of its own, it only ties
the threads into one cloth.

Apache-2.0.
