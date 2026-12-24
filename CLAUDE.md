# Glaud

Plaud-style recorder: Android phone (OnePlus 15), Mac (M3 Air, 16 GB) or Windows PC records, transcribes on-device, then summarizes with a local model or exports to a chat app. Mostly used for classes, so expect quiet voices, long recordings and work in the background. Decisions and status are in `docs/PLAN.md`; update it when one changes. Setup and test details are in `docs/DEVELOPING.md`.

## Commands (Windows dev machine)

- Test: `.\gradlew.bat :shared:jvmTest :desktopApp:test`
- Test with real models: `.\gradlew.bat :shared:modelTest`
- Build everything: `.\gradlew.bat :shared:jvmTest :desktopApp:test :androidApp:assembleDebug :desktopApp:createDistributable`
- Run desktop app: `.\gradlew.bat :desktopApp:run`
- Install on phone: `.\gradlew.bat :androidApp:installDebug`

Never run `connectedDebugAndroidTest` on the user's phone: it uninstalls the app, which deletes their recordings.

`packageDmg` only works on the Mac.

## Structure

- `shared/`: Kotlin Multiplatform (Android + JVM). UI, models, prompts. Put code here unless it needs a platform API.
- `androidApp/`, `desktopApp/`: entry points plus platform-only code such as the recording service and the tray.
- `native/capture/`: Rust helper that records what a computer is playing.

## Rules

- Audio never leaves the device unless the user starts an export or sync. No analytics.
- Never commit model files, recordings or transcripts of real people.
- Every summary goes through `buildSummaryPrompt`, both local and exported.
- Recording comes first: nothing may block, slow or stop it, and other work pauses while it runs.
- Tests that open a port bind to loopback and never announce themselves on the network.
- Load one model at a time: free the speech model before loading the language model.
- Kotlin, Gradle and AGP versions are tied together. Check the compatibility link in `gradle/libs.versions.toml` before bumping one.
