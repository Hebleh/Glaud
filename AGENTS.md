# Glaud

Plaud-style recorder. An Android phone, a Mac or a Windows PC records, transcribes on the device, then summarizes with a local model or hands everything to a chat app. Mostly used for classes, so expect quiet voices, long recordings and work in the background.

Read `docs/PLAN.md` for decisions and status, and update it when one changes. Setup and tests are in `docs/DEVELOPING.md`.

**To find anything, start with `docs/MAP.md`.** It lists every page and every file in plain words, so search it before you search the code.

**To go on where the last person stopped, start with `docs/HANDOVER.md`.** It has the state of every branch and device, what was tested and what was not. How folders, notes and voices work, and how dates get into a calendar, is in `docs/FOLDERS.md`, and pictures and the chat apps are in `docs/PICTURES.md`.

**On a Mac, start with `docs/MAC.md`.** It has the automatic checks, how to test without a person, and what still needs one.

## What matters most

1. **A recording is never lost**, during a class or afterwards, whatever crashes, fills up or gets killed.
2. **The transcript**, and handing it or the audio to a chat app.
3. **It is light in the background.** It must not warm up a phone, drain its battery or slow down a computer. Heavy work goes through `Processor`, which pauses it during a recording, and text and speakers only ever get two threads, at a low priority where the system allows it. A Mac does not, see [PLAN.md](docs/PLAN.md#light-in-the-background). Measure a change before and after, on a phone with `scripts/measure-load.sh`, on a Mac [with one line](docs/MAC.md#testing-without-a-person).
4. Everything else. When local models, syncing or the relay fail, the first two must still work.

**Glaud is robust because it is simple.** When something keeps needing fixes, take it out or let it happen on a tap, instead of adding another rule.

## Commands

On Windows. On a Mac, use `./gradlew`.

- **Before every push: `scripts/check.sh`**, on Windows in Git Bash
- Test: `.\gradlew.bat jvmTest :desktopApp:test`
- Test the base app on its own: add `-PlocalModels=false`
- Test the relay script: `node --test relay/test/*.test.mjs`
- Test with real models: `.\gradlew.bat modelTest`
- Try to break recording on an emulator: `scripts/torture-recording.sh emulator-5554`
- Record while a phone is busy with other things, safe on a real one: `scripts/stress-recording.sh <serial> 10`. With the screen off for 75 minutes: `scripts/stress-recording.sh <serial> 0 75`
- Build everything: `.\gradlew.bat jvmTest :desktopApp:test :androidApp:assembleRelease :desktopApp:createDistributable`
- Run the desktop app: `.\gradlew.bat :desktopApp:run`
- Install on a phone: `.\gradlew.bat :androidApp:installRelease`
- Try something on a phone that has recordings on it: add `-Ptrial`, which makes a second app with recordings of its own
- Check the Windows app: `python scripts/check-windows.py`
- Check the Mac app: `scripts/check-mac.sh`
- Install on a Mac, or update: `scripts/install-mac.sh`

**Never run `connectedDebugAndroidTest` on a phone that has real recordings on it.** It uninstalls the app, which deletes them. For the same reason, never uninstall Glaud to get around a signature error. Do not install a new version while the phone is recording either, because Android stops the old one.

`packageDmg` only works on a Mac, and `packageMsi` only on Windows.

## Structure

**[docs/MAP.md](docs/MAP.md) shows what goes where.** Read it before you add or move anything, and keep it true. Every new file needs a line there.

- The base app is in `shared/`, in parts with a fixed order. A part only uses the ones above it, so a change cannot break recording. `StructureTest` checks that.
- Put code into `shared/src/commonMain` unless it needs a platform API.

## Rules

- Audio never leaves the device unless the user starts an export or sync. No analytics.
- Never commit model files, recordings or transcripts of real people.
- Every summary goes through `buildSummaryPrompt`, both local and exported.
- **The calendar belongs to the chat app.** Glaud never opens one, looks for meetings or asks about them. It only tells the chat app to list what was confirmed, and to add nothing before the user says yes.
- The base app must build, pass its tests and work without `localModels`. It only knows the interface in `LocalModels.kt`.
- A transcript never waits for a summary, here or on its way back from another device.
- Recording comes first: nothing may block, slow or stop it, and other work pauses while it runs.
- The Quick Settings and the home screen of a phone belong to the user. Neither Glaud nor a test puts anything there, not even for a minute.
- Nothing may delete or change recorded audio, except the user. Deleted recordings stay in the bin for 30 days.
- Tests that open a port bind to loopback and never announce themselves on the network.
- Load one model at a time: free the speech model before loading the language model.
- Kotlin, Gradle and AGP versions are tied together. Check the compatibility link in `gradle/libs.versions.toml` before bumping one.

## Working on the local models

Read `localModels/README.md` first. It has the results so far, what to try next, and how to measure a change. Stay within `localModels/`.
