<div align="center">
  <img src="https://raw.githubusercontent.com/tamtom/phonedive/main/docs/assets/phonedive-banner.png" alt="PhoneDive: voice control for Android" width="100%" />
  <h3>Say it or type it. PhoneDive does it on your phone.</h3>
  <p>
    <a href="https://github.com/Abanoub-Nassif/phonedive-android10/releases/latest"><img src="https://img.shields.io/badge/Android-Download%20APK-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Download the latest APK" /></a>
  </p>
  <p>
    <img src="https://img.shields.io/github/v/release/Abanoub-Nassif/phonedive-android10?style=flat-square&label=Android%20release&color=3DDC84" alt="Latest Android release" />
    <img src="https://img.shields.io/badge/Android-10%20or%20later-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 10 or later" />
    <img src="https://img.shields.io/badge/minSdk-29-3DDC84?style=flat-square" alt="minSdk 29" />
    <img src="https://img.shields.io/badge/ABI-armv7%20%2B%20arm64-3DDC84?style=flat-square" alt="armv7 and arm64" />
    <img src="https://img.shields.io/badge/AI%20Providers-7%20Built--in-3B82F6?style=flat-square" alt="7 AI providers" />
    <img src="https://img.shields.io/badge/Language-Arabic%20%26%20English-06B6D4?style=flat-square" alt="Arabic and English" />
    <a href="https://github.com/tamtom/phonedive"><img src="https://img.shields.io/badge/Original-PhoneDive%20by%20Omar%20Tamimi-3B82F6?style=flat-square" alt="The original PhoneDive project" /></a>
  </p>
</div>

<table>
  <tr>
    <td width="300" align="center"><img src="https://raw.githubusercontent.com/tamtom/phonedive/main/docs/assets/demo-android.gif" alt="PhoneDive opens Settings on an Android phone, finds Dark theme and turns it on" width="280" /></td>
    <td>
      <h3>&ldquo;Open Settings and turn on Dark theme&rdquo;</h3>
      <p>PhoneDive looks at the screen, taps, types and checks the result. You watch the paper plane do it and can stop it at any time.</p>
      <ul>
        <li><b>Works in your apps.</b> It uses the same buttons you do.</li>
        <li><b>Voice or text.</b> Talk hands-free, or choose Type Only and skip the microphone.</li>
        <li><b>Your choice of AI.</b> Gemini Live, OpenAI Realtime, ChatGPT, DeepSeek, OpenRouter, Gemini Flash or Claude.</li>
        <li><b>Built for an older phone.</b> Runs on Android 10 and on phones with 2 GB of RAM.</li>
      </ul>
      <p><sub>Recording from the original PhoneDive: Android emulator, typed request. It is shown here until a recording of this build replaces it.</sub></p>
    </td>
  </tr>
</table>

<img src="https://raw.githubusercontent.com/tamtom/phonedive/main/docs/assets/screenshots.webp" alt="Four PhoneDive screens: the home screen, the list of AI options, a tap on the Dark theme switch, and the question before it deletes an alarm" width="100%" />

<p align="center">
  <img src="icon.png" alt="PhoneDive app icon" width="72" />
  <br />
  <sub>The images and the recording above are the original project's. Screenshots of this build will replace them.</sub>
</p>

### Screenshots from this build

| Home | AI providers | Provider settings |
|---|---|---|
| <img src="screenshot-home.jpg" width="240" /> | <img src="screenshot-providers.jpg" width="240" /> | <img src="screenshot-settings.jpg" width="240" /> |

<p align="center"><sub>From Abanoub's phone (Infinix HOT 9 Play, Android 10) on version 1.2.x. They will be replaced with screenshots of 1.2.6.</sub></p>

## Highlights

- **Live voice and screen.** The Live options hear you and see your screen at the same time. PhoneDive waits for each screen to settle before the next tap.
- **Instant commands.** *"Stop"*, *"wait"*, *"continue"*, *"be quiet"*, *"close this app"* and more run on the phone, without an AI call.
- **A pill in the status bar.** It sits beside the front camera, shows its state by shape and colour, and never covers the system icons.
- **Rules you give it once.** Say *"this is a rule: when I say X, do Y"* and it is written to `rules.md` straight away and read into every request, capped so it never crowds out what you asked.
- **A memory of what you asked.** `memory.md` keeps a short rolling record of requests, what was done and what failed. Both files are plain text you can read and edit in Settings.
- **Types your own words.** For a message or a search the characters come from your sentence, not from the model's reply. The model only plans the step and picks the field.
- **Private apps.** Pick apps where the screen is never read or captured; PhoneDive asks instead of guessing.
- **Updates inside the app.** A sheet with the version, the size, real download progress and an install button. Every downloaded file is checked against the release signing certificate first.
- **18+ voice languages.** Pick one, use Auto-detect, or add your own BCP-47 code. The app itself is in English and Arabic.
- **Asks before sensitive steps.** When PhoneDive asks for confirmation, silence means no. Detection depends on the AI and on what the screen shows, so watch sensitive tasks and stop before you enter private details.

This repository is **not a fork**. It is a fresh copy of the source, based on the original [PhoneDive](https://github.com/tamtom/phonedive) by [Omar Tamimi](https://github.com/tamtom), with the changes below. The original code is his; the MIT licence here covers only the modifications. [Test and measure phone control](docs/phone-control-checks.md)

---

## Supported AI Providers

| Provider | Mode | Highlights | Auth |
|---|---|---|---|
| **Skydive** | Live screen, voice or typed requests | Experimental OpenAI integration, separate from the ChatGPT planner | Eligible account with Skydive access |
| **Gemini Live** | Full-duplex voice + vision | Real-time `BidiGenerateContent` WebSocket, live screen frames, silent-action mode, session resumption | Free / paid Gemini API key |
| **OpenAI Realtime** | Full-duplex voice + vision | `gpt-realtime` WebSocket GA protocol, transcription locked to your language, live tool calls | OpenAI API key |
| **OpenRouter** | Streaming multimodal turns | Searchable live model picker, pricing tags, backup model failover | OpenRouter API key |
| **ChatGPT** | Streaming multimodal turns | Official OpenAI SIWC PKCE OAuth (`Responses API`) with live model & reasoning pickers | Your ChatGPT subscription |
| **DeepSeek** | Fast streaming turns | Line-by-line execution with prompt-cache-friendly layout & adaptive thinking | DeepSeek API key |
| **Gemini Flash** | Streaming multimodal turns | Fast vision + OCR planning with adaptive thinking | Gemini API key |
| **Claude Code** | Local streaming bridge | Runs your local `claude` CLI over `127.0.0.1:8765` (Termux or USB `adb reverse`), behind a token check | Your Claude Pro/Max login |

## Android vs iOS Engine

The iOS app in `ios/` is unchanged from the original, so this table describes the original engines.

| Capability | Android (`android/`) | iOS (`ios/`) |
|---|---|---|
| **Screen Vision** | Accessibility tree + API 34+ screenshots + Set-of-Marks (`#N`) + split-screen awareness | On-device screen capture + Apple Vision OCR + Set-of-Marks (`#N`) |
| **Touch & Typing** | `AccessibilityService` + `AccessibilityInputConnection` | Embedded loopback `NEPacketTunnelProvider` + Rust `idevice` HID & Unicode paste |
| **Voice & Echo Defense** | Android 13+ hardware AEC pipe + self-echo filter + Silero VAD + offline *"Hey Jarvis"* | Full-duplex Live AEC/NS + Apple `SFSpeechRecognizer` + Gemini STT |
| **App Launching** | PackageManager & Android Intents + split-screen launch + cross-script matching | Direct `AppService` launch + `InstProxyShim` full installed-app discovery |
| **Triggers & Overlay** | Status-bar pill, Volume-Down PTT, Quick Settings Tile, Widget, Default Assistant | Dynamic Island & Lock Screen Live Activity, Control Center widget, Action Button & Siri `AppIntents` |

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
1. Open **[Latest Release](https://github.com/Abanoub-Nassif/phonedive-android10/releases/latest)** on your Android phone and install `PhoneDive.apk`. It is signed with the project's release key, so every newer version installs over the previous one as an update, and your settings stay.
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

Install PhoneDive from the [public TestFlight beta](https://testflight.apple.com/join/A5Wsd5dq) — that is the original project's iPhone app, unchanged here. It needs iOS 27 or later. Pair on a trusted Wi-Fi network and check the target before connecting an assistant. The local VPN can interrupt another VPN. Review the Developer Mode and download prompts.

#### Build from source with Xcode 27

```bash
# 1. Configure your personal Bundle ID and Apple Developer Team ID (gitignored)
cp ios/Config/Local.xcconfig.example ios/Config/Local.xcconfig

# 2. Bootstrap & build native Rust runtime, generate Xcode project, and install to connected iPhone
bash tools/ios-build.sh
```

1. On your iPhone, enable **Settings → Privacy & Security → Developer Mode**.
2. Open **PhoneDive → Pair** once (starts the local loopback tunnel and pairs on-device). After first-time pairing, unplug your Mac — PhoneDive runs standalone on your iPhone.

See [ios/README.md](ios/README.md) for detailed iOS build options and [docs/termux.md](docs/termux.md) for running the Claude bridge on-device.

---

## Security & Privacy

- **Encrypted local secrets.** API keys and OAuth tokens stay on-device in the **Android Keystore (AES-GCM)**. Local config files (`android/local.properties`, `ios/Config/Local.xcconfig`) are gitignored and never checked in.
- **Screen sharing.** AI services may receive visible notifications, screen content, requests and shared audio. Review the selected assistant, bridge and optional backups before starting. End the session before opening private content.
- **Private apps.** Apps you list are never read or captured: no screen text, no screenshot, no frame.
- **No unwanted cloud audio.** Smart PTT keeps the microphone off at rest; *"Hey Jarvis"* wake word detection and Silero VAD run locally on-device.
- **Local-only bridge.** `bridge/claude-bridge.mjs` binds exclusively to `127.0.0.1`, requires a token and answers `401` before reading a request body.
- **Release logs.** Screen text is not written to the log in release builds; only lengths.

---

## Repository Structure

```text
phonedive-android10/
├── .github/   # GitHub Actions CI (inherited from the original; not used by this build)
├── android/   # Kotlin Android app (AccessibilityService, status-bar pill, rules & memory, AI options)
├── ios/       # Swift 6 iOS app, Live Activity widget, loopback tunnel & Rust idevice FFI (unchanged)
├── bridge/    # Optional localhost bridge for your own Claude Code CLI login
├── docs/      # Parity matrix, Termux guide & brand assets
└── tools/     # Android (dev.sh) and iOS (ios-build.sh, iphone.sh) developer CLI scripts
```

See [NOTICE.md](NOTICE.md) for attributions and bundled open-source models, and [LICENSE](LICENSE)
for the licence covering the modifications.
