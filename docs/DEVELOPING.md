# Developing

## Setup

- `JAVA_HOME` must point at any JDK from 17 up. Android Studio's bundled one works. Gradle downloads JDK 25, which the desktop app needs.
- The Android SDK with platform 37.2. Gradle installs it if the licenses are accepted.
- Rust, for the helper in `native/capture`. Without it everything still builds, but computers only record the microphone, and Glaud does not restart by itself after a crash.
- Node 20 or later, only for the relay's tests.

On a Mac:

```bash
xcode-select --install
curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh
./gradlew :desktopApp:run
```

macOS asks for microphone and system-audio access on the first recording. It ties the answer to the exact build, so it may ask again after you rebuild.

GitHub also builds the Mac app for every change. Open the latest run of **Check** under Actions and download **Glaud for Mac**. That build is not signed, so macOS refuses to open it at first. After copying it to Applications, run `xattr -dr com.apple.quarantine /Applications/Glaud.app` once.

## Tests

| Command | What it covers | Time |
|---|---|---|
| `gradlew :shared:jvmTest :desktopApp:test` | Everything except the large models. Runs the packaged llama.cpp with a 1 MB model, and draws each screen to `desktopApp/build/screens` | 1 min |
| `node --test relay/test/*.test.mjs` | The relay script, against a stand-in for Google | 1 s |
| `gradlew :shared:modelTest` | Real speech and language models. Set `GLAUD_LONG=1` to add a 13-minute class | 2 min, or 6 with the long class |
| `gradlew :androidApp:connectedDebugAndroidTest` | Recording with the screen off, and how summaries look, on an emulator | 1 min |
| `scripts/torture-recording.sh emulator-5554` | Kills, crashes, restarts and fills up an emulator while it records | 3 min |

`connectedDebugAndroidTest` uninstalls the app when it finishes, **which deletes its recordings**. The torture script wipes the app's data, and refuses to run on a real phone. Use an emulator for both.

To test on a phone that you record with, install both APKs over the existing app and start the tests by hand. That keeps the recordings:

```powershell
.\gradlew.bat :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest
adb install -r -t androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb install -r -t androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk
adb shell am instrument -w app.glaud.test/androidx.test.runner.AndroidJUnitRunner
```

### Files for the model tests

These tests are skipped when the files are missing. They all go in `models/`, which git ignores. The links and paths are in `ModelCatalog` (`ModelStore.kt`) and `LocalModel.kt`.

- `models/parakeet/`, `models/speaker/` and `models/summary/`
- `models/test/lecture.txt`, with `lecture-near.wav` and `lecture-far.wav` reading it aloud. Use a synthetic voice, never a real class. The far version is 34 dB quieter, with echo and noise.
- `models/test/3-two-speakers-en.wav`, from the sherpa-onnx speaker segmentation release.

### Scoring a real recording

`evaluate` runs any audio or video file through the whole pipeline and saves the transcript and summary. With a reference text it counts wrong words, and with a list of facts it counts how many the summary contains. Files other than WAV need ffmpeg.

```powershell
.\gradlew.bat :shared:evaluate --args="C:/audio/lecture.mp4 C:/audio/out reference=C:/audio/captions.txt model=computer"
```

The other options are listed at the top of `Evaluate.kt`. Good public sources are MIT OpenCourseWare on archive.org, which has captions, and the AMI Meeting Corpus, which has far microphones and hand-made transcripts. **Keep these files outside the repo**: they are recordings of real people.

### Phone to computer, without a phone

1. Put the models in `desktopApp/build/emulatorReceiver/models`.
2. Run `gradlew :desktopApp:emulatorReceiver`. It listens on this machine only, and prints a pairing link.
3. Copy an audio clip that mentions the Calvin cycle to `files/test/clip.m4a` in the emulator app's storage.
4. Run `RealPhoneTest` with the instrumentation argument `pairing` set to that link.

For the relay, run `node relay/test/serve.mjs <secret>` with the secret that `RealPhoneTest.usesTheRelay` expects, forward its port with `adb reverse`, and pass the address as the argument `relay`.

## How the parts fit

| Part | Where |
|---|---|
| Recording that survives trouble | `RecordingEngine.kt`, `Recorder.kt` and `OggOpus.kt` in `shared/.../audio`. The phone's service is `GlaudService.kt`, with `Recovery.kt` and `SecondCopy.kt` next to it |
| Microphones | `PhoneAudio.kt` and `DesktopAudio.kt` |
| Computer sound, and restarting after a crash | `native/capture`, a small Rust program |
| Speech and speakers | `shared/.../speech` |
| Summaries, questions, model downloads, job queue | `shared/.../ai`. Local models are in `ai/local`, see [LOCAL_MODELS.md](LOCAL_MODELS.md) |
| Packaged llama.cpp | `native/llama` downloads the official builds and keeps the files the server needs |
| Sending to another device | `shared/.../sync`: `Sender.kt` and `Mailbox.kt` for both, `Receiver.kt` and `SyncServer.kt` on computers. The script is in `relay/`, see [RELAY.md](RELAY.md) |
| Files on disk | `Library.kt`. Computers use `~/Glaud`, phones the app's private storage |
| Screens | `shared/.../ui` |
