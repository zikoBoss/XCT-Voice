# XCT Voice

<p align="center">
  <a href="https://github.com/zikoBoss/XCT-Voice/releases/tag/v1.7.0"><img src="https://img.shields.io/badge/Download-XCT--Voice--v1.7.0-2ea44f?style=for-the-badge" alt="Download XCT Voice v1.7.0"></a>
  <a href="https://xct.codes"><img src="https://img.shields.io/badge/XCT-xct.codes-111827?style=for-the-badge" alt="xct.codes"></a>
  <a href="https://www.zikoboss.me"><img src="https://img.shields.io/badge/ziko-www.zikoboss.me-7c3aed?style=for-the-badge" alt="zikoboss.me"></a>
  <a href="https://t.me/FZiko"><img src="https://img.shields.io/badge/Telegram-@FZiko-229ED9?style=for-the-badge" alt="Telegram @FZiko"></a>
</p>

<p align="center">
  <img src="https://skillicons.dev/icons?i=java,python,android,gradle" alt="Java, Python, Android, Gradle" height="48">
</p>
<p align="center">
  <img src="https://cdn.jsdelivr.net/gh/devicons/devicon/icons/java/java-original.svg" alt="Java" width="40" height="40">
  <img src="https://cdn.jsdelivr.net/gh/devicons/devicon/icons/python/python-original.svg" alt="Python" width="40" height="40">
  <img src="https://cdn.simpleicons.org/android" alt="Android" width="40" height="40">
  <img src="https://cdn.simpleicons.org/openjdk" alt="OpenJDK" width="40" height="40">
</p>

<p align="center"><b>Java · Python (Chaquopy) · Android SDK 34 · Gradle / AGP 8.5.2 · Opus audio</b></p>

Team voice and chat for the Free Fire lobby — hear your squad, talk back, read
team chat with player names, and play music into team voice. Each user signs in
with their own guest account, saved encrypted on their phone (Android Keystore).
English by default, with an Arabic toggle. Player names come from the XCT info
proxy. The bot core is embedded on-device with Chaquopy.

> **Source-available, not open-source.** Copyright © 2026 ziko · Boss · XCT.
> All rights reserved. See [LICENSE](LICENSE) — you may read this code and
> study it, but you may not copy, redistribute, modify, or publish derivative
> works without written permission. This repository exists to prove authorship
> and prior publication of **XCT Voice v1.7.0** (December 2026).

## Download (official APK)

| Source | Link |
|---|---|
| GitHub Release (this repo) | [XCT-Voice-v17.apk — v1.7.0](https://github.com/zikoBoss/XCT-Voice/releases/tag/v1.7.0) |
| XCT tools board | [xct.codes — XCT VOICE](https://xct.codes/tool/9) |
| Direct APK mirror | [xct.codes/uploads/XCT-Voice-v17.apk](https://xct.codes/uploads/XCT-Voice-v17.apk) |

- **Package:** `codes.xct.voice` · **versionCode:** 17 · **versionName:** 1.7.0 · **ABI:** `arm64-v8a`
- **File SHA-256:** `ba18e6b63ef17e22066847c7cea4ea528dd86c39777aeebe314e8ff010f4a5c1`
- **Signing certificate SHA-256:** `3b9f24ced842025d1ed5d3d162387471afd7a29ab6933c34780dbac4e7774607` (author release key, APK v2 — not the Android debug key)

> Only install APKs from this repository, [xct.codes](https://xct.codes), or the author. Modified copies are blocked by the app's anti-tamper checks.

## XCT links

| Site | URL |
|---|---|
| XCT tools board | [https://xct.codes](https://xct.codes) |
| XCT Voice page | [https://xct.codes/tool/9](https://xct.codes/tool/9) |
| Author (ziko) | [https://www.zikoboss.me](https://www.zikoboss.me) |
| Telegram (author) | [@FZiko](https://t.me/FZiko) |
| Telegram (XCT team) | [@XcT_v_TeaM](https://t.me/XcT_v_TeaM) |

## Features

- **Team voice** — live mic/speaker audio (Opus) with the squad, mic on/off and
  hear on/off persisted per user; mic is off by default on first entry.
- **Team chat** — live lobby chat with nicknames/colors, join/leave/reconnect
  notices, and a floating overlay bubble usable over the game.
- **Music into voice** — play local audio files (and resolved links) into the
  team voice channel, with play/pause/next/prev/stop controls.
- **Guest login** — sign in with your own guest UID/password; credentials are
  encrypted with an Android Keystore AES-GCM key and never leave the phone
  except to log in to your own account.
- **Player names** — lobby UIDs are resolved to nicknames via the XCT info proxy.
- **Bilingual UI** — English default, Arabic toggle (`t("EN", "عربي")` throughout).
- **Background bot** — foreground service with a persistent notification keeps
  the session alive in-game (Start / Stop / Restart).

## Architecture

```
MainActivity / OverlayService   UI: login, chat, music picker, floating bubble
        │  HTTP (loopback only)
BotService ──► xctcore.py ──► embedded bot core (Flask on 127.0.0.1:8000)
        │            │
AccountStore    AudioBridge (UDP loopback 19001/19002, Opus decode/encode)
Guard           anti-tamper + anti-instrumentation checks before core start
Vault           branding / endpoints / indicator strings (see Security)
```

| Component | File | Role |
|---|---|---|
| `MainActivity` | `java/codes/xct/voice/MainActivity.java` | Login UI, chat view, settings, music dialog, Telegram contact |
| `OverlayService` | `java/codes/xct/voice/OverlayService.java` | Floating bubble over the game (mic/hear/music/chat) |
| `BotService` | `java/codes/xct/voice/BotService.java` | Foreground service hosting the embedded core (Start/Stop/Restart) |
| `AudioBridge` | `java/codes/xct/voice/AudioBridge.java` | Mic capture (16 kHz PCM + AEC/NS) and Opus speaker playback |
| `MusicPlayer` | `java/codes/xct/voice/MusicPlayer.java` | Local-file playback into team voice; link resolving via the core |
| `ChatColors` | `java/codes/xct/voice/ChatColors.java` | Chat styling / nickname colors |
| `AccountStore` | `java/codes/xct/voice/AccountStore.java` | AES-GCM (Android Keystore) encrypted guest credentials |
| `CoreClient` | `java/codes/xct/voice/CoreClient.java` | HTTP client for the loopback core + info proxy |
| `AppState` | `java/codes/xct/voice/AppState.java` | Shared UI state (mute flags, chat buffer, prefs) |
| `Guard` | `java/codes/xct/voice/Guard.java` | Anti-tamper + anti-Frida/Xposed checks (see below) |
| `Vault` | `java/codes/xct/voice/Vault.java` | Branding/endpoints/indicators — public build has **no secrets** |
| `xctcore.py` | `python/xctcore.py` | Chaquopy wrapper: loads the (private) core, serves Flask on loopback |
| `*_pb2.py` | `python/*_pb2.py` | Protobuf definitions for the game login protocol |

## Security model

The published APK is hardened; this public source mirrors its structure
without giving away the keys that make the hardening work:

- **Encrypted credentials** — guest UID/password are encrypted at rest with an
  Android Keystore AES-GCM key (`AccountStore`), `allowBackup=false`.
- **Loopback-only core** — the embedded Python core binds `127.0.0.1:8000` and
  audio bridges use UDP loopback; cleartext is allowed only to loopback
  (`network_security_config.xml`). Everything else must be HTTPS.
- **Anti-tamper (`Guard`)** — package-name and launcher-label checks always
  enforce; the release signing-certificate SHA-256 is compared when set
  (empty = log-only). Any re-sign (e.g. after an MT Manager edit) changes the
  certificate and the core refuses to start.
- **Anti-instrumentation (`Guard`)** — debugger/tracer attachment, Xposed
  bridge classes, and Frida/Xposed libraries or threads mapped into the
  process block startup; weaker signals (Frida ports/files) block only in
  combination, so a genuine phone is never bricked by a false positive.
  Root/emulator signals are log-only.
- **Obfuscated release** — R8 minification + resource shrinking; Chaquopy
  classes are kept by name (native/Python access requires it).
- **Encrypted core (release only)** — in shipped builds the Python core is
  delivered encrypted and decrypted in memory with an HMAC integrity check.
  **The encrypted payload and both key halves are deliberately absent from
  this repository** (`_coreblob.py`, `Vault.coreKey()`, and the second half
  in `xctcore.py`). Publishing them would let anyone decrypt and steal the
  core — exactly what this repository is meant to prevent.

## What's intentionally NOT here (no secrets)

This repository contains **no** passwords, API keys, tokens, keystores, or
private endpoints. Specifically:

| Item | Public repo | Release APK / private tree |
|---|---|---|
| Player-info proxy URL | `YOUR-PROXY.example.com` placeholder | real endpoint in private `Vault` |
| Core key half A (`Vault.coreKey()`) | `""` | real value, private |
| Core key half B (`xctcore._B`) | `[]` | real value, private |
| Encrypted core (`_coreblob.py`) | absent | present, encrypted |
| Signing cert SHA-256 (`Vault.certHash()`) | `""` (log-only) | set from release keystore |
| Keystore passwords | env vars only (`XCT_KS_*`) | never committed (see `.gitignore`) |
| Hardening tools (`tools/gen_hardening.py`, `set_cert.py`) | absent | private — contain key halves |

## Building

Requirements: JDK 17, Android SDK 34, Gradle (AGP 8.5.2), Chaquopy 15.0.1
(Python 3.11; pip: flask, httpx, pycryptodome, protobuf, protobuf-decoder,
aiohttp, yt-dlp). The app targets `arm64-v8a` only (`libopus.so` included).

```bash
# Debug build (UI compiles/runs; the bot core will refuse to load because
# the private encrypted core and keys are not part of this repo):
./gradlew :app:assembleDebug

# Release build (author only — needs the private keystore + core):
export XCT_KS_FILE=/path/to/release.keystore
export XCT_KS_PASS='***'
export XCT_KEY_ALIAS='***'
export XCT_KEY_PASS='***'
./gradlew :app:assembleRelease
```

`app/build.gradle` reads the keystore exclusively from environment variables.
Never commit `*.keystore`, `*.jks`, `local.properties`, or `.env` files —
they are covered by `.gitignore`.

## FAQ

**Q: The repo is missing `_coreblob.py` — is the source incomplete / broken?**

A: No — it is **intentionally** incomplete, by design. `_coreblob.py` is the
encrypted bot core. Publishing it together with its two key halves would let
anyone decrypt it and steal the core, which is exactly what this repository
exists to prevent. The file, both key halves (`Vault.coreKey()` and
`xctcore._B`), the real proxy endpoint, and the signing-certificate hash stay
in the author's private build tree and are never published. A public build
therefore compiles the full UI but refuses to load a core
(`bot core not included in this public build`) — use the official signed APK
from [Releases](https://github.com/zikoBoss/XCT-Voice/releases/tag/v1.7.0) or
[xct.codes](https://xct.codes/tool/9) instead.

**Q: Can I fork this and build my own working version?**

A: You may read and study the code (see [LICENSE](LICENSE)), but copying,
redistributing, or building derivative works requires the author's written
permission. In practice a fork also cannot become a working copy without the
private core and keys above — and any re-signed modified copy is blocked by
`Guard`'s signing-certificate check.

**Q: Where do I get the app?**

A: Only from the official sources linked in [Download](#download-official-apk)
above. If an APK claiming to be XCT Voice comes from anywhere else, it is not
the author's build.

## Permissions

`RECORD_AUDIO`, `INTERNET`, media-read (music files), foreground-service
types (`dataSync|microphone`), `POST_NOTIFICATIONS`, `SYSTEM_ALERT_WINDOW`
(floating bubble), and `WAKE_LOCK` (background session). See
`AndroidManifest.xml`.

## Version history

- **v1.7.0 (v17)** — anti-instrumentation hardening in `Guard` (Frida/Xposed/
  debugger signals); live mic/speaker audio + music wired into team voice.
- **v1.5.0 (v15)** — release hardening: R8 obfuscation, encoded `Vault`
  strings, encrypted Python core with HMAC integrity, anti-tamper checks,
  env-only signing config.

## Author

by **ziko · Boss · XCT** — [www.zikoboss.me](https://www.zikoboss.me) · [xct.codes](https://xct.codes) · Telegram [@FZiko](https://t.me/FZiko)

## License

Copyright © 2026 ziko · Boss · XCT. All rights reserved. Source-available
for reading/reference only; no copying, redistribution, or derivative works
without prior written permission. See [LICENSE](LICENSE).
