# Developing

## Setup

- `JAVA_HOME` must point at any JDK from 17 up. Android Studio's bundled one works. Gradle downloads JDK 25, which the desktop app needs.
- The Android SDK with platform 37.2. Gradle installs it if the licenses are accepted.
- Rust, for the call-audio helper in `native/capture`. Without it everything still builds, but computers only record the microphone.

On a Mac:

```bash
xcode-select --install
curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh
./gradlew :desktopApp:run
```

macOS asks for microphone and system-audio access on the first recording. It ties the answer to the exact build, so it may ask again after you rebuild.

## Tests

| Command | What it covers | Time |
|---|---|---|
| `gradlew :shared:jvmTest :desktopApp:test` | Everything except the models. Draws each screen to `desktopApp/build/screens` | 30 s |
| `gradlew :shared:modelTest` | Real speech and language models, on the CPU. Set `GLAUD_LONG=1` to add a 13-minute class | 1 min, or 5 with the long class |
| `gradlew :androidApp:connectedDebugAndroidTest` | Recording with the screen off, and how summaries look, on a phone or emulator | 45 s |

`connectedDebugAndroidTest` uninstalls the app when it finishes, **which deletes its recordings**. Use an emulator, not the phone you record classes with.

### Files for the model tests

These tests are skipped when the files are missing. They all go in `models/`, which git ignores. The model links and paths are in `ModelCatalog` (`ModelStore.kt`).

- `models/parakeet/`, `models/speaker/` and `models/gemma/`
- `models/test/lecture.txt`, with `lecture-near.wav` and `lecture-far.wav` reading it aloud. Use a synthetic voice, never a real class. The far version is 34 dB quieter, with echo and noise.
- `models/test/3-two-speakers-en.wav`, from the sherpa-onnx speaker segmentation release.

### Scoring a real recording

`evaluate` runs any audio or video file through the whole pipeline and saves the transcript and summary. With a reference text it also counts wrong words. Files other than WAV need ffmpeg.

```powershell
.\gradlew.bat :shared:evaluate --args="C:/audio/lecture.mp4 C:/audio/out reference=C:/audio/captions.txt model=E4B"
```

Other options are `kind=Meeting`, `steps=transcribe` and `ask=question`. Good public sources are MIT OpenCourseWare on archive.org, which has captions, and the AMI Meeting Corpus, which has far microphones and hand-made transcripts. **Keep these files outside the repo**: they are recordings of real people.

### Phone to computer, without a phone

1. Put the models in `desktopApp/build/emulatorReceiver/models`.
2. Run `gradlew :desktopApp:emulatorReceiver`. It listens on this machine only, and prints a pairing link.
3. Copy an audio clip that mentions the Calvin cycle to `files/test/clip.m4a` in the emulator app's storage.
4. Run `RealPhoneTest` with the instrumentation argument `pairing` set to that link.

## How the parts fit

| Part | Where |
|---|---|
| Recording, leveling, resampling | `shared/.../audio`, with microphones in `PhoneAudio.kt` and `DesktopAudio.kt` |
| Computer sound | `native/capture` streams it to the app over stdout |
| Speech and speakers | `shared/.../speech` |
| Summaries, questions, model downloads, job queue | `shared/.../ai` |
| Phone link | `shared/.../sync`. The server is in `jvmMain`, and the phone's side runs in `SyncWorker.kt` |
| Files on disk | `Library.kt`. Computers use `~/Glaud`, phones the app's private storage |
| Screens | `shared/.../ui` |
