# Glaud

Plaud-style recorder. An Android phone, a Mac or a Windows PC records, transcribes on the device, then summarizes with a local model or hands everything to a chat app. Mostly used for classes, so expect quiet voices, long recordings and work in the background.

Read `docs/PLAN.md` for decisions and status, and update it when one changes. Setup and tests are in `docs/DEVELOPING.md`.

## What matters most

1. **A recording is never lost**, during a class or afterwards, whatever crashes, fills up or gets killed.
2. **The transcript**, and handing it or the audio to a chat app.
3. Everything else. When local models, syncing or the relay fail, the first two must still work.

## Commands

On Windows. On a Mac, use `./gradlew`.

- Test: `.\gradlew.bat :shared:jvmTest :desktopApp:test`
- Test the relay script: `node --test relay/test/*.test.mjs`
- Test with real models: `.\gradlew.bat :shared:modelTest`
- Try to break recording on an emulator: `scripts/torture-recording.sh emulator-5554`
- Build everything: `.\gradlew.bat :shared:jvmTest :desktopApp:test :androidApp:assembleDebug :desktopApp:createDistributable`
- Run the desktop app: `.\gradlew.bat :desktopApp:run`
- Install on a phone: `.\gradlew.bat :androidApp:installDebug`

**Never run `connectedDebugAndroidTest` on a phone that has real recordings on it.** It uninstalls the app, which deletes them. For the same reason, never uninstall Glaud to get around a signature error.

`packageDmg` only works on a Mac, and `packageMsi` only on Windows.

## Structure

- `shared/`: Kotlin Multiplatform (Android + JVM). UI, models, prompts, syncing. Put code here unless it needs a platform API.
- `androidApp/`, `desktopApp/`: entry points plus platform-only code such as the recording service and the tray.
- `native/capture/`: Rust helper that records what a computer is playing, and restarts Glaud if it dies while recording.
- `native/llama/`: unpacks the official llama.cpp builds that are packaged with the apps.
- `relay/`: Google Apps Script that passes encrypted recordings on between networks.

## Rules

- Audio never leaves the device unless the user starts an export or sync. No analytics.
- Never commit model files, recordings or transcripts of real people.
- Every summary goes through `buildSummaryPrompt`, both local and exported.
- Recording comes first: nothing may block, slow or stop it, and other work pauses while it runs.
- Nothing may delete or change recorded audio, except the user. Deleted recordings stay in the bin for 30 days.
- Tests that open a port bind to loopback and never announce themselves on the network.
- Load one model at a time: free the speech model before loading the language model.
- Kotlin, Gradle and AGP versions are tied together. Check the compatibility link in `gradle/libs.versions.toml` before bumping one.

## Working on the local models

Read `docs/LOCAL_MODELS.md` first. It has the results so far, what to try next, and how to measure a change. Stay within `shared/src/commonMain/kotlin/app/glaud/ai/`, `native/llama/` and that document unless the task needs more. The rest of the app depends only on `LanguageModel` and `Device`.
