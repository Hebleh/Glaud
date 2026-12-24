# Glaud

Plaud-style recorder: Android phone (OnePlus 15) or Mac (M3 Air, 16 GB) records, transcribes on-device, then summarizes with a local model or exports to a chat app. Decisions and milestones are in `docs/PLAN.md`; update it when one changes.

## Commands (Windows dev machine)

- Test: `.\gradlew.bat :shared:jvmTest`
- Build everything: `.\gradlew.bat :shared:jvmTest :androidApp:assembleDebug :desktopApp:assemble`
- Run desktop app: `.\gradlew.bat :desktopApp:run`
- Install on phone: `.\gradlew.bat :androidApp:installDebug`

`packageDmg` only works on the Mac, with a JDK that includes `jpackage`.

## Structure

- `shared/`: Kotlin Multiplatform (Android + JVM). UI, models, prompts. Put code here unless it needs a platform API.
- `androidApp/`, `desktopApp/`: thin entry points plus platform-only code such as audio capture.

## Rules

- Audio never leaves the device unless the user starts an export or sync. No analytics.
- Never commit model files, recordings or transcripts of real people.
- Every summary goes through `buildSummaryPrompt`, both local and exported.
- Load one model at a time: free the speech model before loading the language model.
- Kotlin, Gradle and AGP versions are tied together. Check the compatibility link in `gradle/libs.versions.toml` before bumping one.
