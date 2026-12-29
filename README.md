<div align="center">
  <img src="icon.png" alt="PhoneDive for Android 10 and up" width="128" />
  <h3>Say it or type it. PhoneDive does it on your phone.</h3>
  <p>
    <a href="https://github.com/Abanoub-Nassif/phonedive-android10/releases/latest"><img src="https://img.shields.io/badge/Android-Download%20APK-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Download the APK for Android" /></a>
    <a href="https://github.com/tamtom/phonedive"><img src="https://img.shields.io/badge/Original-PhoneDive%20by%20Omar%20Tamimi-3B82F6?style=for-the-badge" alt="The original PhoneDive project" /></a>
  </p>
  <p>
    <img src="https://img.shields.io/badge/Android-10%20or%20later-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 10 or later" />
    <img src="https://img.shields.io/badge/minSdk-29-3DDC84?style=flat-square" alt="minSdk 29" />
    <img src="https://img.shields.io/badge/ABI-armv7%20%2B%20arm64-3DDC84?style=flat-square" alt="armv7 and arm64" />
    <img src="https://img.shields.io/badge/AI%20Providers-7%20Built--in-3B82F6?style=flat-square" alt="7 AI providers" />
    <img src="https://img.shields.io/badge/Language-Arabic%20%26%20English-06B6D4?style=flat-square" alt="Arabic and English" />
  </p>
</div>

<table>
  <tr>
    <td>
      <h3>&ldquo;Open Settings and turn on Dark theme&rdquo;</h3>
      <p>PhoneDive looks at the screen, taps, types and checks the result. You watch it work and can stop it at any time.</p>
      <ul>
        <li><b>Works in your apps.</b> It uses the same buttons you do.</li>
        <li><b>Voice or text.</b> Talk hands-free, or choose Type Only and skip the microphone.</li>
        <li><b>Your choice of AI.</b> Gemini Live, OpenAI Realtime, ChatGPT, DeepSeek, OpenRouter, Gemini Flash or Claude.</li>
        <li><b>Built for an older phone.</b> Runs on Android 10 and on phones with 2 GB of RAM.</li>
      </ul>
    </td>
  </tr>
</table>

## Highlights

- **A pill in the status bar.** It sits beside the front camera, shows its state by shape and colour, and never covers the system icons.
- **Live voice and screen.** The Live options hear you and see your screen at the same time. PhoneDive waits for each screen to settle before the next tap.
- **Instant commands.** *"Stop"*, *"wait"*, *"continue"*, *"be quiet"*, *"close this app"* and more run on the phone, without an AI call.
- **Rules you give it once.** Say *"this is a rule: when I say X, do Y"* and it is written to `rules.md` straight away and read into every request, capped so it never crowds out what you asked.
- **A memory of what you asked.** `memory.md` keeps a short rolling record of requests, what was done and what failed. Both files are plain text you can read and edit in Settings.
- **Types your own words.** For a message or a search the characters come from your sentence, not from the model's reply. The model only plans the step and picks the field.
- **Private apps.** Pick apps where the screen is never read or captured; PhoneDive asks instead of guessing.
- **Updates inside the app.** A sheet with the version, the size, real download progress and an install button. Every downloaded file is checked against the release signing certificate first.
- **Asks before sensitive steps.** When PhoneDive asks for confirmation, silence means no. Detection depends on the AI and on what the screen shows, so watch sensitive tasks and stop before you enter private details.

This repository is **not a fork**. It is a fresh copy of the source, based on the original [PhoneDive](https://github.com/tamtom/phonedive) by [Omar Tamimi](https://github.com/tamtom), with the changes below. The original code is his; the MIT licence here covers only the modifications.

---

## Supported AI Providers

| Provider | Mode | Highlights | Auth |
|---|---|---|---|
| **Gemini Live** | Full-duplex voice + vision | Real-time `BidiGenerateContent` WebSocket, live screen frames, silent-action mode, session resumption | Free / paid Gemini API key |
| **OpenAI Realtime** | Full-duplex voice + vision | `gpt-realtime` WebSocket GA protocol, transcription locked to your language, live tool calls | OpenAI API key |
| **ChatGPT** | Streaming multimodal turns | Official OpenAI SIWC PKCE OAuth (`Responses API`) with live model & reasoning pickers | Your ChatGPT subscription |
| **OpenRouter** | Streaming multimodal turns | Searchable live model picker, pricing tags, backup model failover | OpenRouter API key |
| **DeepSeek** | Fast streaming turns | Line-by-line execution with prompt-cache-friendly layout & adaptive thinking | DeepSeek API key |
| **Gemini Flash** | Streaming multimodal turns | Fast vision + OCR planning with adaptive thinking | Gemini API key |
| **Claude Code** | Local streaming bridge | Runs your local `claude` CLI over `127.0.0.1:8765` (Termux or USB `adb reverse`), behind a token check | Your Claude Pro/Max login |

## What is different from the original

| Area | Original | This build |
|---|---|---|
| **Minimum Android** | API 30 (Android 11) | **API 29 (Android 10)**, every newer framework call behind a version guard |
| **Overlay** | Floating orb you drag around | **Pill docked in the status bar** beside the front camera, read from the display cutout in screen coordinates |
| **Theme** | Light UI | One dark palette, one accent, one danger colour, opaque cards, all text above 4.5:1 contrast |
| **Rules & memory** | — | `rules.md` and `memory.md` in the app's folder, written and read on the phone |
| **Typed text** | Taken from the model's reply | Taken from your own sentence (`Dictation`), the model only picks the field |
| **Privacy** | — | Private apps list where the screen is never read or captured |
| **Updates** | Opens the release page in a browser | Bottom sheet with progress, certificate-checked download, in-app install |
| **Speech** | A new reply can interrupt the last one | Replies are queued, never cut mid-sentence |
| **Bridge** | `127.0.0.1:8765` open | Token + HMAC check on `/health`, `401` before reading a body |

## Quick Start

### Android (Android 10–16 / API 29–36)

#### Option A: Download Prebuilt APK
1. Open **[Latest Release](https://github.com/Abanoub-Nassif/phonedive-android10/releases/latest)** on your Android phone and install `PhoneDive.apk`.
2. Enable phone control, test one tap, then connect an assistant. Choose Type Only to skip microphone access.

#### Option B: Build from Source
```bash
cd android
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```
Bring your own signing key: no keystore is in this repository.

#### Where to find PhoneDive in Android Accessibility Settings
The menu name depends on your phone brand:

| Phone Brand | Where PhoneDive is listed in **Settings → Accessibility** |
|---|---|
| **Samsung** | **Installed apps** |
| **Xiaomi, Redmi, POCO** | **Downloaded apps** |
| **OnePlus, Oppo, Realme** | **Downloaded apps** or **Installed services** |
| **Pixel, Motorola, Nothing** | **Downloaded apps** |
| **Vivo, iQOO** | **Installed services** |
| **Infinix, Tecno, itel** | **Installed apps** or **Downloaded apps** |

> **Switch greyed out or "Restricted setting" (Android 13+)?**
> 1. Open **Settings → Apps → PhoneDive**.
> 2. Tap the **⋮** menu (top right) → **Allow restricted settings** and confirm with your PIN/fingerprint.
> 3. Return to **Accessibility** and turn **PhoneDive Controls** ON.

### iPhone (iOS 27+)

The iOS app in `ios/` is unchanged from the original. Build and install instructions are in the
[original project](https://github.com/tamtom/phonedive) and [ios/README.md](ios/README.md).

---

## Security & Privacy

- **Encrypted local secrets.** API keys and OAuth tokens stay on-device in the Android Keystore. Local config files (`android/local.properties`) are gitignored and never checked in.
- **Screen sharing.** AI services may receive visible notifications, screen content, requests and shared audio. Review the selected assistant and bridge before starting. End the session before opening private content.
- **Private apps.** Apps you list are never read or captured: no screen text, no screenshot, no frame.
- **No unwanted cloud audio.** Smart PTT keeps the microphone off at rest; wake-word detection and VAD run locally on-device.
- **Local-only bridge.** `bridge/claude-bridge.mjs` binds to `127.0.0.1`, requires a token and answers `401` before reading a request body.
- **Release logs.** Screen text is not written to the log in release builds; only lengths.

---

## Repository Structure

```text
phonedive-android10/
├── android/   # Kotlin Android app (AccessibilityService, overlay pill, rules & memory, 7 AI options)
├── bridge/    # Optional localhost bridge for your own Claude Code CLI login
├── docs/      # Termux guide, parity notes & brand assets
└── tools/     # Developer CLI scripts
```

See [NOTICE.md](NOTICE.md) for attributions and bundled open-source models, and [LICENSE](LICENSE)
for the licence covering the modifications.
