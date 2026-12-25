# Developing

## Setup

- Any JDK from 17 up, in `JAVA_HOME` or on the path. Android Studio's bundled one works. Gradle downloads JDK 25, which the desktop app needs.
- For the phone app only: the Android SDK, with `ANDROID_HOME` pointing at it. Gradle installs platform 37.2 if the licenses are accepted.
- Rust, for the helper in `native/capture`. Without it everything still builds, but computers only record the microphone, and Glaud does not restart by itself after a crash.
- Node 20 or later, only for the relay's tests.

On a Mac:

```bash
xcode-select --install
curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh
./gradlew :desktopApp:run
```

Started like this, Glaud uses the permissions of your terminal. To test recording, install it with `scripts/install-mac.sh`, which also keeps the permissions after a rebuild. The checks for a Mac are in [MAC.md](MAC.md#testing-without-a-person).

### The phone's key

Android only replaces an app with one that has the same key. Every computer makes its own, unless it has the shared one in `~/.glaud-signing/android.keystore` (on Windows `%USERPROFILE%\.glaud-signing\android.keystore`). With that file, everything it builds can update the Glaud on the phone, and no recordings are lost.

- Pass the file on privately, and **never through the repository**, which is public. Whoever has it can make an app that the phone takes for Glaud.
- An emulator or phone with a build from before that needs the old app removed once. **Never do that where real recordings are.**

## Tests

| Command | What it covers | Time |
|---|---|---|
| `gradlew jvmTest :desktopApp:test` | Everything except the large models. Draws each screen to `desktopApp/build/screens` | 1 min |
| The same with `-PlocalModels=false` | The base app on its own, as it is when local models are left out | 1 min |
| `node --test relay/test/*.test.mjs` | The relay script, against a stand-in for Google | 1 s |
| `gradlew modelTest` | Real speech and language models. Set `GLAUD_LONG=1` to add a 13-minute class | 2 min, or 6 with the long class |
| `gradlew :androidApp:connectedDebugAndroidTest` | Recording with the screen off, and how summaries look, on an emulator | 1 min |
| `scripts/torture-recording.sh emulator-5554` | Kills, crashes, restarts and fills up an emulator while it records | 3 min |
| `scripts/stress-recording.sh <serial> 10` | Records while the phone browses, plays videos, rotates, goes offline and more, then checks that nothing is missing. **Safe on a real phone** | 10 min, or what you ask for |
| `scripts/check-mac.sh` | Builds the Mac app, then has it record silence while it is killed, asked to quit and opened twice. Only on a Mac | 1 min |

`connectedDebugAndroidTest` uninstalls the app when it finishes, **which deletes its recordings**. The torture script wipes the app's data, and refuses to run on a real phone. Use an emulator for both.

An emulator records silence. To have something to check, start it with a steady tone as its microphone: add `-append-userspace-opt androidboot.audio.tinyalsa.simulate_input=true` to the `emulator` command. With `-no-window -no-audio` as well, it stays out of sight and makes no sound.

To look at a change on a phone that you record with, add `-Ptrial` to `installDebug` or `installRelease`. That makes a second app, **Glaud Trial**, with its own recordings and its own folders for copies. It also works from a computer that did not install the real one. How to fill it with something is in [HANDOVER.md](HANDOVER.md#on-a-phone).

To run the tests on such a phone, install both APKs over the existing app and start them by hand. That keeps the recordings:

```powershell
.\gradlew.bat :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest
adb install -r -t androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb install -r -t androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk
adb shell am instrument -w app.glaud.test/androidx.test.runner.AndroidJUnitRunner
```

### Trying the installed app without a person

Tests cannot tell whether the installed app gets along with the real clipboard, the signature or the browser. For that, Java can load [a helper](../scripts/drive/Driver.java) into it, which presses buttons, types, pastes and reads the window. The mouse stays free, and the window can be behind others. On a Mac:

```bash
D=$(mktemp -d); printf 'Premain-Class: Driver\nCan-Redefine-Classes: true\n' > "$D/manifest"
javac -d "$D/classes" scripts/drive/Driver.java && jar cfm "$D/driver.jar" "$D/manifest" -C "$D/classes" .
H=$(mktemp -d) # a folder of its own, so your recordings are left alone
open -n -g --env "JAVA_TOOL_OPTIONS=-Dglaud.home=$H -Dapple.awt.UIElement=true -javaagent:$D/driver.jar=$H" /Applications/Glaud.app
sleep 6; echo "says" >> "$H/commands"; sleep 2; cat "$H/driver.log"
```

On Windows, start `Glaud.exe` with the same `JAVA_TOOL_OPTIONS`, without the second option and with Windows paths. Nobody has tried that yet. The commands are at the top of the helper. Quit this Glaud afterwards, or opening the real one only brings this one to the front. **Pasting uses the real clipboard**, so ask whoever is at the computer first, and empty it when you are done.

### A call without a second person

[`scripts/drive/call.html`](../scripts/drive/call.html) is a page that calls itself. The sound goes through WebRTC, as in Google Meet, and the other person reads out whatever you give it. Record a meeting while it runs. All of that voice then has to be in the recording, and the page shows whether the browser still hears the microphone. How to start it is at the top of the file.

### Files for the model tests

These tests are skipped when the files are missing. They all go in `models/`, which git ignores. The links and paths are in `SpeechModelFiles.kt` and `LocalModel.kt`.

- `models/parakeet/`, `models/speaker/` and `models/summary/`
- `models/test/lecture.txt`, with `lecture-near.wav` and `lecture-far.wav` reading it aloud. Use a synthetic voice, never a real class. The far version is 34 dB quieter, with echo and noise.
- `models/test/3-two-speakers-en.wav`, from the sherpa-onnx speaker segmentation release.

### Scoring a real recording

This transcribes any audio or video file and saves the result. With a text of what was really said, it also counts the wrong words. Files other than WAV need ffmpeg.

```powershell
.\gradlew.bat :shared:evaluate --args="C:/audio/lecture.mp4 C:/audio/out C:/audio/captions.txt"
```

For scoring summaries, see [localModels](../localModels/README.md#trying-another-model). Good public sources are MIT OpenCourseWare on archive.org, which has captions, and the AMI Meeting Corpus, which has far microphones and hand-made transcripts. **Keep these files outside the repo**: they are recordings of real people.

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
| When to warn someone | `RecordingWatch.kt`. Phones show it with `Alerts.kt`, computers in the tray |
| Microphones | `PhoneAudio.kt` and `DesktopAudio.kt` |
| Computer sound, and restarting after a crash | `native/capture`, a small Rust program. On a Mac it is built from `native/capture/macos`, with a newer version of its library |
| Pictures, names and what each chat app gets | `shared/.../picture` and more, all listed in [PICTURES.md](PICTURES.md#in-the-code) |
| Speech and speakers | `shared/.../speech` |
| What is done when, one thing at a time | `Processor.kt`. Recordings come first, then transcripts, then summaries |
| What chat apps are asked, and finding passages for a question | `shared/.../prompt` |
| Summaries on the device | [`localModels/`](../localModels/README.md). The app finds it through `LocalModels.kt` |
| Sending to another device | `shared/.../sync`: `Sender.kt` and `Mailbox.kt` for both, `Receiver.kt` and `SyncServer.kt` on computers. The script is in `relay/`, see [RELAY.md](RELAY.md) |
| Files on disk, and model downloads | `shared/.../store`. Computers use `~/Glaud`, or `~/Glaud recordings` if the source code is in that place. Phones use the app's private storage |
| Screens | `shared/.../ui` |
