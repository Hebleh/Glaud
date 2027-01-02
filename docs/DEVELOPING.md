# Developing

## Setup

- Any JDK from 17 up, in `JAVA_HOME` or on the path. Android Studio's bundled one works. Gradle downloads JDK 25, which the desktop app needs.
- For the phone app only: the Android SDK, with `ANDROID_HOME` pointing at it. Gradle installs platform 37.2 if the licenses are accepted.
- Rust, for the helper in `native/capture`. Without it everything still builds, but computers only record the microphone, and Glaud does not restart by itself after a crash.
- Node 20 or later for the relay's tests; Node 22 for the Windows browser checks.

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
| `scripts/check.sh` | The next three rows, and that the phone app still compiles. **Run it before every push**, on Windows in Git Bash | 2 min |
| `gradlew jvmTest :desktopApp:test --parallel` | Everything except the large models. Draws each screen to `desktopApp/build/screens` | 1 min |
| The same with `-PlocalModels=false` | The base app on its own, as it is when local models are left out | 1 min |
| `node --test relay/test/*.test.mjs` | The relay script, against a stand-in for Google | 1 s |
| `gradlew modelTest` | Real speech and language models. Set `GLAUD_LONG=1` to add a 13-minute class | 2 min, or 6 with the long class |
| `gradlew :androidApp:connectedDebugAndroidTest` | Recording with the screen off, and how summaries look, on an emulator | 1 min |
| `scripts/torture-recording.sh emulator-5554` | Kills, crashes and fills up an emulator while it records, and cuts its power | 3 min |
| `scripts/stress-recording.sh <serial> 10` | Records while the phone browses, plays videos, rotates, goes offline and more, then checks that nothing is missing. **Safe on a real phone** | 10 min, or what you ask for |
| `scripts/stress-recording.sh <serial> 0 75` | The same for a phone that lies there for 75 minutes with the screen off, which is when phones stop apps | 75 min |
| `scripts/measure-load.sh <serial> 20` | Shows how much of the processor Glaud uses on a phone, thread by thread. Only looks, so it is **safe on a real phone** | as long as you ask for |
| `scripts/check-mac.sh` | Builds the Mac app, then has it record silence while it is killed, asked to quit and opened twice. Only on a Mac | 1 min |
| `python scripts/check-windows.py` | The same for the Windows app. Also closes the window during a recording and opens it again, reads the warnings that Windows gets, measures how much it uses in the background, pastes and drops pictures, hands files to Chrome and Edge, and imports and saves. Only on Windows | 4 min, or 1 min without the building |

`connectedDebugAndroidTest` uninstalls the app when it finishes, **which deletes its recordings**. The torture script wipes the app's data, and refuses to run on a real phone. Use an emulator for both.

An emulator records silence. To have something to check, start it with a steady tone as its microphone: add `-append-userspace-opt androidboot.audio.tinyalsa.simulate_input=true` to the `emulator` command. With `-no-window -no-audio` as well, it stays out of sight and makes no sound.

### On a phone with real recordings

`-Ptrial` builds a second app called **Glaud Trial**. It keeps its own recordings and its own folders for copies, so nothing can happen to the real ones, and any computer can install it:

```bash
./gradlew :androidApp:assembleDebug -Ptrial
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

As a debug build, it lets you put a made-up recording into it, and read what is on its screen:

```bash
adb push demo /data/local/tmp/demo # a folder like the ones in recordings/, named like 20260101-120000-demo inside
adb shell "run-as app.glaud.trial cp -r /data/local/tmp/demo/. files/recordings/"
adb shell uiautomator dump /sdcard/ui.xml # then adb pull: every text on the screen, with its place, for adb shell input tap
```

- The folder needs a name like in the example, with four letters or digits at the end. Glaud leaves out all others.
- `uiautomator` reads whatever app is in front, also a private one. **Check that it is Glaud first**, for example with `adb shell dumpsys activity activities | grep topResumedActivity`. It finds nothing while something on the screen keeps moving, such as the level of a running recording.
- When Glaud Trial starts, Android may say that it is not "16 KB-compatible". Press **OK**. That is about the parts of the summary engine for the chip that runs models, and only test versions show it.
- **To record a voice without anybody there**, let the phone play one itself. A small Java class with an `AudioTrack`, turned into a `classes.dex` with `d8`, runs with `adb shell CLASSPATH=/data/local/tmp/classes.dex app_process / Say /data/local/tmp/voice.wav`. It plays at the volume that the phone is set to, so tell the owner first. `adb shell screenrecord` films the level meter meanwhile.
- OnePlus phones refuse to give permissions over adb. Glaud Trial needs one tap on the phone before it can record.
- **To send something to a computer without Wi-Fi**, start a second Glaud there with a folder of its own and `"receiveFromPhone": true` in its `settings.json`. After `adb reverse tcp:47800 tcp:47800`, the phone finds it at `127.0.0.1`. The link behind the code for pairing has the other values for `computer` in the trial app's `settings.json`. Add `"useMobileData": true` there, or it waits for Wi-Fi.
- **Never press Send** in somebody's chat app, use only made-up content, and empty the draft afterwards.
- The gallery and the share menu show private pictures and contacts. Read them as text, without screenshots.

To run the automatic tests on such a phone, install both APKs over the existing app and start them by hand. That keeps the recordings:

```powershell
.\gradlew.bat :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest
adb install -r -t androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb install -r -t androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk
adb shell am instrument -w app.glaud.test/androidx.test.runner.AndroidJUnitRunner
```

**A class that begins during a summary** can be tried on a phone with Glaud Trial, once the model for summaries is in it. The sound is made up, so this needs no microphone. It takes half a minute, and warms up the phone a little:

```powershell
.\gradlew.bat :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest -Ptrial
adb install -r -t androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb install -r -t androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk
adb shell am instrument -w -e class app.glaud.RealPhoneTest#aSummaryMakesRoomForARecording app.glaud.trial.test/androidx.test.runner.AndroidJUnitRunner
```

### Trying the installed app without a person

Tests cannot tell whether the installed app gets along with the clipboard, the signature or the browser. For that, Java can load [a helper](../scripts/drive/Driver.java) into it, which presses buttons, types, pastes and reads the window. The commands are at the top of its file.

**On Windows**, [`scripts/check-windows.py`](../scripts/check-windows.py) uses it on a hidden desktop with a clipboard and a taskbar of its own, so nobody has to stop working. `python scripts/check-windows.py pictures` runs one part with the app as it was last built. To try something new, write another part: `Glaud` in that file starts the app, presses buttons and waits for what the window says. Its `notifications()` lists what Windows would have shown.

**On a Mac**, [`scripts/drive/mac.py`](../scripts/drive/mac.py) does the same, with a pretend microphone. [MAC.md](MAC.md#testing-without-a-person) has an example. The mouse stays free, and the window can be behind others. Notifications do not come up on the screen, and `notifications()` lists them. But **pasting uses the real clipboard**, so ask whoever is at the computer first, and empty it when you are done.

Quit this Glaud afterwards, or opening the real one only brings this one to the front.

### A call without a second person

[`scripts/drive/call.html`](../scripts/drive/call.html) is a page that calls itself. The sound goes through WebRTC, as in Google Meet, and the other person reads out whatever you give it. Record a meeting while it runs. All of that voice then has to be in the recording, and the page shows whether the browser still hears the microphone. How to start it is at the top of the file.

**With a voice on each side**, you also find out whether the two stay together:

1. Write a talk in which two people take turns. Make one file for each of them, as long as the whole talk, with nothing but a little noise while the other one speaks.
2. Mute the computer. Glaud records what it plays all the same.
3. Play one file into the pretend microphone and let the page speak the other one, both from the same moment on. The page takes that as `call.html?at=` and the time in milliseconds since 1970.
4. In the transcript, every sentence is there, and no answer comes before its question.

### Files for the model tests

These tests are skipped when the files are missing. They all go in `models/`, which git ignores. The links and paths are in `SpeechModelFiles.kt` and `LocalModel.kt`.

- `models/parakeet/`, `models/speaker/` and `models/summary/`
- `models/test/lecture.txt`, with `lecture-near.wav` and `lecture-far.wav` reading it aloud. Use a synthetic voice, never a real class. The far version is 34 dB quieter, with echo and noise. The test of the summary model expects the Calvin cycle in it, a midterm, and a lab report that is due on Friday.
- `models/test/3-two-speakers-en.wav`, from the sherpa-onnx speaker segmentation release.

### Scoring a real recording

This transcribes any audio or video file and saves the result beside it. With a text of what was really said, it also counts the wrong words. Files other than WAV need ffmpeg. Add `-Pmodels=<folder>` if the models are somewhere else. A second run into the same folder uses the words from the first one, which is quick when only the speakers matter.

```powershell
.\gradlew.bat :shared:evaluate --args="C:/audio/lecture.mp4 C:/audio/out C:/audio/captions.txt"
```

With a file of names and terms after that, separated by commas, it also listens for them, and shows every sentence that this changes:

```powershell
.\gradlew.bat :shared:evaluate --args="C:/audio/lecture.mp4 C:/audio/out C:/audio/captions.txt C:/audio/terms.txt"
```

Try a list with words that never come up as well. None of them may turn up in the text.

For scoring summaries, see [localModels](../localModels/README.md#trying-another-model). Good public sources are MIT OpenCourseWare on archive.org, which has captions, and the AMI Meeting Corpus, which has far microphones and hand-made transcripts. **Keep these files outside the repo**: they are recordings of real people.

### Phone to computer, without a phone

1. Put the models in `desktopApp/build/emulatorReceiver/models`.
2. Run `gradlew :desktopApp:emulatorReceiver`. It listens on this machine only, and prints a pairing link.
3. Copy an audio clip that mentions the Calvin cycle to `files/test/clip.m4a` in the emulator app's storage.
4. Run `RealPhoneTest` with the instrumentation argument `pairing` set to that link.

For the relay, run `node relay/test/serve.mjs <secret>` with the secret that `RealPhoneTest.usesTheRelay` expects, forward its port with `adb reverse`, and pass the address as the argument `relay`.

### What already cost time

- **Run `jvmTest`, not only `:shared:jvmTest`.** A test in `localModels` did not even compile for a while, and nobody noticed.
- **The clipboard of a test is not the real one.** Copying several files always worked on a private clipboard, and mostly failed on the one that everybody uses.
- **Chat apps drop things without saying so.** Look at the draft, and at how its text ends.
- **A check that passes proves little until it has failed once.** One test for the sheet of pictures only looked along the diagonal, where a wrong order looks right.
- **A quiet tone is a bad test for lost sound**, because everything else that plays hides it. Play a known noise instead, and look for every half second of it in the recording.
- **Only put sound into the folder of a recording that Glaud wrote itself**, with **Import audio** or `OggOpusWriter`. Glaud reads Opus files of other programs with holes, so a test with one looks as if words were missing.
- **A test has to draw a screen on one thread**, as `DrawnScreens` does. With two, parts that load a moment later were sometimes missing, as if the app had lost them.
- **An icon with a description hides the text next to it**, on computers: a screen reader, and the helper above, then only find the icon. So an icon next to a text gets none.
- **Android has another engine for search patterns than Java.** On a Mac, `NSRegularExpression` is the same one, so a pattern can be tried there without a phone.

What only concerns Macs is in [MAC.md](MAC.md#testing-without-a-person).

Where everything is, and how to add something without breaking the rest, is in [MAP.md](MAP.md).
