<div align="center">

<img src="docs/images/hero.png" alt="bb10-t3-pocket hero banner" width="100%" />

# bb10-t3-pocket

**An unofficial, keyboard-first [T3 Code](https://github.com/pingdotgg/t3code) client built for BlackBerry Classic (BB10 / Android 4.3).**

[![Version](https://img.shields.io/badge/version-v0.1.0-68e2bc?style=flat-square&labelColor=1b2123)](https://github.com/DracoYan-111/bb10-t3-pocket/releases)
[![Min SDK](https://img.shields.io/badge/Android-4.3%20(API%2018)-3ddc84?style=flat-square&labelColor=1b2123)](#building-from-source)
[![License](https://img.shields.io/badge/license-MIT-blue?style=flat-square&labelColor=1b2123)](LICENSE)
[![Language](https://img.shields.io/badge/i18n-English%20%7C%20%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87-ffc275?style=flat-square&labelColor=1b2123)](README.zh-CN.md)

**English** · [简体中文](README.zh-CN.md)

</div>

---

## Why bb10-t3-pocket?

`bb10-t3-pocket` lets you monitor, read, reply to, and launch **T3 Code** threads directly from a **BlackBerry Classic (Q20)**—over local Wi-Fi or remotely over 4G via T3 Connect. Your models, developer tools, and repositories stay on your computer; no API keys or cloud intermediaries are needed on the phone.

- **Built for the 720×720 square screen & physical keyboard**: Full optical trackpad, D-pad, and QWERTY shortcut navigation (`P`, `N`, `L`, `I`, `T`, `B`, `R`, `X`, `Space`).
- **Fast sync over mobile & remote relays**: Streams bounded thread snapshots over **gzipped HTTP** (`/api/orchestration/threads/:id/bounded`, ~12× smaller than raw WebSocket snapshots) with a low-memory streaming `JsonReader`, then resumes live updates incrementally over WebSocket (`afterSequence`).
- **Native Markdown rendering (API 18)**: Zero-dependency `Spannable` renderer supporting headings, bold/italic/strikethrough, inline code pills, fenced code blocks with language labels, tables, task checklists, blockquotes, and links.
- **Instant bilingual UI**: Switch live between **English**, **简体中文**, and **Follow system** right from the pairing screen, Settings, or by pressing `L`—without restarting or disconnecting.
- **Tiny footprint**: Pure Java 8 + OkHttp 3.12.13 (TLS 1.2 enabled for Android 4.3), ~240 KB APK with zero bloated UI frameworks.

---

## Screenshots

<p align="center">
  <img src="docs/images/screenshots.png" alt="bb10-t3-pocket screenshots: English inbox, native Markdown rendering, and Chinese inbox" width="100%" />
</p>

---

## Architecture

<p align="center">
  <img src="docs/images/architecture.png" alt="bb10-t3-pocket architecture and gzip + incremental WebSocket sync pipeline" width="100%" />
</p>

1. **Initial thread load**: `Connection.fetchBounded()` fetches `GET /api/orchestration/threads/:id/bounded` with OkHttp's transparent gzip compression. `FrameReader.parseBounded()` streams directly from the HTTP body and skips bulky tool outputs (`nodes`, `visibleTurnItems`, checkpoints) before allocating Java objects on BlackBerry 10's small Dalvik heap.
2. **Live stream resume**: Immediately after parsing, `Session` subscribes via `orchestration.subscribeThread` using `afterSequence` + `eventLogId` + `requestCompletionMarker: true`, receiving a tiny `synchronized` frame (~67 bytes) and seamless live `message.updated` events.
3. **Compatibility fallback**: Older servers without `/bounded` automatically fall back to WebSocket `getThreadProjection` + `subscribeThread`.

---

## Quick Start

### 1. Install the APK on BlackBerry 10

Download `bb10-t3-pocket-0.1.0.apk` from [Releases](https://github.com/DracoYan-111/bb10-t3-pocket/releases) (or build from source below), copy it to your BlackBerry `Downloads` folder, and install it via the BB10 File Manager.

### 2. Generate a One-Time Pairing Code on Your Mac

Keep **T3 Code** running on your Mac and double-click `Pair.command` (or run it in Terminal):

```bash
./Pair.command              # Auto-detects system language (EN / ZH)
./Pair.command --lang en    # Force English output
./Pair.command --check      # Read-only address check without issuing a token
```

`Pair.command` detects both your **T3 Connect public HTTPS tunnel** (for 4G / remote Wi-Fi) and your **local LAN address** (for trusted home/office Wi-Fi), verifies the environment ID, and creates a 5-minute one-time pairing code scoped to `orchestration:read` and `orchestration:operate`.

### 3. Pair & Start Using

1. Open **T3 Pocket** on your BlackBerry.
2. Enter either the **Public HTTPS URL** or **LAN `IP:port`**, and enter the one-time pairing code.
   - You can also paste a full desktop pairing link (`https://.../pair#token=...`) into the address field and leave the code field empty.
3. Tap **Connect** (`连接电脑`). Existing threads load grouped by **Regular**, **Working**, and **Settled** (collapsed by default).

---

## Keyboard & Trackpad Shortcuts

| Screen | Controls |
| --- | --- |
| **Thread list** | Trackpad Up/Down to move · Center / Enter to open · Left / Back to go up |
| **Project filter** | Tap **All projects** or press `P` to filter by project |
| **Inline groups** | **Working** is expanded and **Settled** is collapsed by default; tap or press Center on a header to toggle |
| **Settled history** | Press `B` to jump to **Settled**, Center/Enter to expand, select **Load more** for older pages |
| **New thread** | Press `N` or tap `+` (uses project default model, or latest thread model) |
| **Language** | Press `L` in the thread list, tap `EN`/`中文` on the pairing screen, or open **Settings → Language** |
| **Reading** | `I` or Center to reply · `T` top · `B` bottom · `Space` page down · `Shift + Space` page up |
| **Composer** | `Enter` to send · `Shift + Enter` for newline · `Back` to exit input |
| **Sync & Stop** | `R` to reconnect or retry sync · `X` (or square icon) to stop an active run |

---

## Building from Source

Requires **JDK 17**, Android SDK **`platforms;android-18`**, and **`build-tools;35.0.0`** (configurable via `JAVA_HOME`, `ANDROID_HOME`, and `BUILD_TOOLS`).

```bash
# Run protocol, i18n, Markdown, and state unit tests
./test/check.sh

# Build and sign dist/bb10-t3-pocket-0.1.0.apk (API 18, v1 + v2 signatures)
./build.sh
```

### Local Mock Server (Development)

```bash
bun test/fixture.mjs
```

Starts a loopback-only mock T3 v2 server on port `46984`. In an Android emulator, connect to `10.0.2.2:46984` with pairing code `demo`.

---

## Security & Privacy

- **Plaintext HTTP guard**: Plaintext `http://` is restricted strictly to private IPv4 / loopback addresses and prompts before connecting. Public hosts require `https://` with valid TLS certificates.
- **No cloud accounts on device**: Remote access reuses your Mac's existing T3 Connect tunnel with scoped bearer tokens (`orchestration:read`, `orchestration:operate`).
- **Token storage & revocation**: The bearer token is stored in Android's private `SharedPreferences`. Re-pairing clears it locally; if your device is lost, revoke `T3 Pocket` in T3 Code's client settings on your computer.
- **No transcript persistence**: Conversation messages are kept in memory only and never written to disk.

---

## Project Structure

```text
bb10-t3-pocket/
├── AndroidManifest.xml
├── Pair.command                  # macOS bilingual pairing & address checker
├── build.sh                      # Zero-Gradle javac + d8 + apksigner build
├── docs/images/                  # README visuals & screenshots
├── res/drawable-xhdpi/           # Lucide UI icons
├── src/top/dracoyan/t3pocket/
│   ├── PocketActivity.java       # UI, keyboard/trackpad navigation, language switcher
│   ├── Session.java              # Connection lifecycle, bounded HTTP + WS sync
│   ├── Connection.java           # OkHttp 3.12 client, TLS 1.2, gzip /bounded fetch
│   ├── FrameReader.java          # Streaming JsonReader skipping heavy tool payloads
│   ├── Markdown.java             # Native API 18 Markdown-to-Spannable renderer
│   ├── I18n.java                 # Live English / Simplified Chinese localization
│   ├── Inbox.java                # Thread, message, and settled pagination state
│   ├── Feed.java                 # Inline Working / Settled list ordering
│   ├── ThreadRows.java           # Custom square-screen list adapter
│   ├── Ui.java                   # Shared views & transcript builder
│   ├── Wire.java                 # Orchestration v2 RPC & pairing link parser
│   └── Tls12.java                # TLS 1.2 socket factory for Android 4.3
└── test/
    ├── Checks.java               # Pure-JVM unit tests (i18n, Markdown, protocol, state)
    ├── check.sh
    └── fixture.mjs               # Local mock T3 v2 server
```

---

## License

`bb10-t3-pocket` is released under the [MIT License](LICENSE).

Third-party notices:
- **OkHttp 3.12.13** & **Okio 1.15.0** — Apache License 2.0 ([LICENSE-Apache-2.0.txt](LICENSE-Apache-2.0.txt))
- **Lucide Icons 0.468.0** — ISC License ([LICENSE-lucide](LICENSE-lucide))
