# Glaud

A Plaud-style recorder that uses hardware you already own. Record on an Android phone or a Mac, transcribe on the device, then summarize with a local model or hand the transcript to Gemini, ChatGPT or Claude.

**Status:** project setup. Both apps build and open to an empty home screen. Recording, transcription and summaries are not built yet. See [docs/PLAN.md](docs/PLAN.md).

## Layout

| Folder | What it holds |
|---|---|
| `shared/` | UI, transcript model and summary prompts used by both apps |
| `androidApp/` | Android app |
| `desktopApp/` | Mac app, which also runs on Windows for development |

## Build on Windows

Needs the Android SDK (platform 37.2) and `JAVA_HOME` pointing at JDK 21. Android Studio's bundled JDK works.

```powershell
.\gradlew.bat :shared:jvmTest
.\gradlew.bat :desktopApp:run
.\gradlew.bat :androidApp:installDebug
```

`installDebug` needs a phone with USB debugging on, or a running emulator.

## Build on the Mac

A `.dmg` can only be built on a Mac, and it needs a full JDK because Android Studio's copy has no `jpackage`.

```bash
brew install --cask temurin@21
./gradlew :desktopApp:run
./gradlew :desktopApp:packageDmg
```

Gradle also configures the Android app, so the Mac needs the Android SDK too. Installing Android Studio is the easiest way to get it.
