<div align="center">
  <img src="icon.png" alt="PhoneDive" width="128" />
  <h1>PhoneDive for Android 10+</h1>
  <p>Control your Android phone with your voice. Arabic and English.</p>
</div>

---

PhoneDive puts a small floating pill in the status bar. Talk to it, and it reads the screen and
does the step you asked for: open an app, tap a button, type a message, search inside an app,
scroll, or answer a question about what is on the screen. It works with a choice of AI providers
(Gemini Live, OpenAI Realtime, ChatGPT, DeepSeek, OpenRouter, Claude) and speaks its answers.

This repository is **not a fork**. It is a fresh copy of the source, based on the original
PhoneDive by [Omar Tamimi](https://github.com/tamtom) ([tamtom/phonedive](https://github.com/tamtom/phonedive)),
with the changes listed below. The original code is his.

## Source

The full source of this build (versionCode 28, versionName 1.2.6) is in
`phonedive-1.2.6-source.zip` in this repository: `android/` (the app), `bridge/` (the local
Claude bridge), `docs/`, `tools/`. Unzip it, then build with the steps below. It contains no
signing keys and no secrets.

## Android versions

- **Android 10 (API 29) and up.** `minSdk 29`, `targetSdk 36`.
- Runs on `armv7` and `arm64`, including phones with 2 GB of RAM.
- Tested on an Infinix HOT 9 Play running Android 10. Features that need a newer Android
  (screen capture, hardware echo cancellation) are guarded by version checks.

## What is different from the original

- **Runs on Android 10.** Every framework call added after API 29 sits behind a version guard:
  window insets, `maximumWindowMetrics`, receiver registration, clipboard, input connection.
- **The pill lives in the status bar**, beside the front camera, read from the display cutout in
  screen coordinates so it never lands under the camera and never jumps.
- **One dark theme.** A single palette across every screen, one accent, one danger colour,
  opaque cards, every text colour above 4.5:1 contrast. Suggestion chips are sized to their text
  and sit in one swipeable row.
- **Rules and memory.** Say «دي قاعدة: …» and the rule is written to `rules.md` immediately and
  read into every request, capped so it cannot crowd out the request. A rolling `memory.md`
  records what you asked, what was done and what failed. Both are plain text in the app's folder
  and can be read, edited and deleted in Settings.
- **Typed text is your own words.** For a write or a search the characters come from your
  sentence, not from the model's reply; the model only plans the step and picks the field.
- **Private apps.** Apps where the screen is never read or captured; the agent asks instead.
- **Updates inside the app.** A bottom sheet with the version and size, a real progress bar, and
  an install button. Every downloaded file is checked against the release signing certificate
  before it is offered.
- **Never cuts speech.** Replies are queued instead of interrupting the sentence being spoken.
- **Hardening.** Token and HMAC check on the local Claude bridge, no exported activities or
  receivers, crash logs in the app's own folder, no screen text in release logs.

## Build

```bash
cd android
./gradlew assembleRelease
```

Needs JDK 17+ and the Android SDK (compileSdk 37). Bring your own signing key; none is in this
repository.

## Credit and licence

PhoneDive was written by [Omar Tamimi](https://github.com/tamtom). The original project declares
no licence file, so no rights are granted to its code here; the MIT licence in this repository
covers only the modifications. See [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md).
