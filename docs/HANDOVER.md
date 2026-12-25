# Where to pick up

State on 25 December 2026, after a night and a day of work on the Mac. **The PC takes over from here, and the phone with it.** For whoever goes on, a person or an AI assistant. Read [AGENTS.md](../AGENTS.md) first for the rules. Change this page as you go, and delete it when nothing is left.

## In short

- **Glaud works on a Mac and on the phone.** It can now put **pictures** into recordings, ask for a **name**, and hand everything to Gemini, ChatGPT or Claude.
- **Nothing of this has run on Windows yet.** That is the most important thing to do next.
- **No real class, no real call and no real voice** has been recorded yet, on any device.
- Nothing has been sent to a chat app so far, only filled in up to the Send button.

## Where things are

| Branch | Pull request | What |
|---|---|---|
| `mac-testing` | [1](https://github.com/Hebleh/Glaud/pull/1), into `pre-release` | Everything for the Mac. Merge this first |
| `pictures` | [2](https://github.com/Hebleh/Glaud/pull/2), into `mac-testing` | Pictures, names, and what the chat apps get. Merge this second, after GitHub has pointed it at `pre-release` |

Neither is merged, because the owner wants to decide that. Both change `shared/src/commonMain`, which all three apps use.

**On the devices.** The Mac and the phone both have the version from `pictures`. The phone has five test recordings from 25 December in it, which can go, and the Mac has none.

## Do this next

### 1. Take over the phone

The phone only accepts updates with the key of the first installation, which came from the Mac. The phone carries a copy of that key, in a place that only a computer with USB debugging can read.

1. Plug the phone into the PC, and have its owner accept **Allow USB debugging** on it.
2. Take the key, look whether it arrived, and only then remove it from the phone. In PowerShell:

   ```powershell
   mkdir -Force "$HOME\.glaud-signing"
   adb pull /data/local/tmp/glaud-android.keystore "$HOME\.glaud-signing\android.keystore"
   (Get-Item "$HOME\.glaud-signing\android.keystore").Length # 2618
   adb shell rm /data/local/tmp/glaud-android.keystore
   ```

3. From now on, everything that the PC builds can update the app on the phone:

   ```powershell
   .\gradlew.bat :androidApp:assembleRelease
   adb shell "dumpsys activity services app.glaud | grep -c isForeground=true" # 0, or it is recording
   adb install -r androidApp\build\outputs\apk\release\androidApp-release.apk
   ```

- **Never remove Glaud from the phone**, whatever Android says. Its recordings would be gone. `INSTALL_FAILED_UPDATE_INCOMPATIBLE` means that the key is not where it should be.
- **Never install while the phone records.** That ends the recording.
- Keep the key off the internet, and out of this public repository. More about it is in [DEVELOPING.md](DEVELOPING.md#the-phones-key).
- An emulator on the PC with an older Glaud needs that one removed once.
- On the Mac, a build with this file was accepted by the phone as an update. **Nobody has done it on the PC yet.**

### 2. On the PC, without anybody

Take the branch `pictures`. It includes `mac-testing`.

- [ ] **Tests:** `.\gradlew.bat jvmTest :desktopApp:test`. On the Mac these are 188, with 2 skipped. On Windows three more are skipped, because they need a Mac.
- [ ] **Record** ten minutes as a class, and ten as a meeting with something playing. Both are complete and play. Importing, the resampling of the computer's sound and saving files were changed on the Mac, and never ran on Windows.
- [ ] **Paste a picture without a file.** While it records, take a snip with Win+Shift+S and press Ctrl+V in Glaud. It lands at that moment.
- [ ] **Paste and drop files.** Copy a photo in the Explorer and press Ctrl+V, then drag one onto the window. One from the time of an earlier recording goes there by itself. Also try one that was copied from another drive: its time of creation is new, and Glaud has to use the older of the two times.
- [ ] **Text still works.** Ctrl+V in a text field pastes text, also with a picture on the clipboard before.
- [ ] **Hand over.** Press **Summarize in …** in a recording with pictures. Glaud says "Copied as … files". Paste into the chat site in Chrome and in Edge, and look whether all of them arrive.
- [ ] **Export notes** makes a folder with the text and the pictures. Open the text in something that shows Markdown.
- [ ] **The workflow for GitHub** that is ready on the PC can be pushed now. Only the owner's own login may do that.

The buttons can be pressed without anybody's mouse, see [below](#in-the-installed-computer-app).

### 3. With the phone

- [ ] **An hour or more with the screen off.** Start and stop it with the tile, and compare the length with a clock. The longest recording so far took 25 minutes, with the screen on. **This is the most important open test**, because phones stop apps when nobody looks. Let Glaud Trial transcribe something meanwhile, and it also shows whether a busy phone loses sound.
- [ ] **A phone call that comes in** while it records, answered and not answered. `scripts/stress-recording.sh` can only do that on an emulator.
- [ ] **Pairing with the PC over Wi-Fi**, then a recording with pictures. Over a cable it works, see below.
- [ ] **A summary made on the phone**, with Gemma 4 E4B, a download of 4.2 GB. Never tried on a real one.

### 4. With the owner

- [ ] **Speak and listen, on the Mac.** Nobody has listened to a recording from it yet. The steps are in [MAC.md](MAC.md#2-record-with-the-microphone).
- [ ] **Try to lose a recording on the Mac**: put the earbuds away in the middle of it, close the lid for a minute, and restart. Glaud has to refuse the restart until someone presses Stop. The steps are in [MAC.md](MAC.md#4-try-to-lose-a-recording).
- [ ] **Press Send once in each chat app**, with a recording that has pictures. Does the answer mention each picture at the right place? Does Gemini follow the instructions inside the PDF? If not, `shareForChat` in `MainActivity.kt` is the place to change.
- [ ] **A real class**, with a few photos of the board, on the phone and a computer at the same time.
- [ ] **A real call** in Zoom or Google Meet. [A pretend one](DEVELOPING.md#a-call-without-a-second-person) works on the Mac.
- [ ] **Turn on Glaud's notifications** on the Mac, under **System Settings**, **Notifications**.

### 5. For the owner to decide

- **Summaries on a Mac with 16 GB:** they work, but memory gets tight. A chat app or the PC does it better.

### 6. Ideas for later

- Tell the paired computer when a picture was removed.
- Send a picture again that did not get through the relay.
- A PDF with the pictures on computers too. The library that draws the app cannot make one, so this takes another library.
- Read HEIC on Windows.
- Fewer pictures on a sheet. Chat apps make large pictures smaller, so nine photos of a board on one may be hard to read.

## What was done

### Pictures, names and chat apps, on `pictures`

How all of it works is in [PICTURES.md](PICTURES.md). In short:

- **Pictures** from the camera, the gallery, a screenshot, the clipboard, or dropped on the window. Glaud reads when they were taken and puts them there, in a running recording as well as in an old one.
- Every recording now notes **what the clock said** at the start and after each pause and gap. Older ones are worked out from when they began and what is missing.
- The transcript, the summary, exported notes and every chat app get to know **which picture belongs where**. When a local model leaves some out, Glaud adds them.
- **Names:** asked for when something is shared, with earlier names one tap away. They become the names of the files.
- **The phone hands everything straight to the chat app.** Before, it copied the text, and the keyboard could cut it off.
- Pictures and new names **go along to the paired computer**, directly and through the relay.
- `-Ptrial` builds a second phone app, and `scripts/drive` presses buttons in the computer app.

Found and fixed on the way:

- A program that copied several files on a Mac ended too early, so that often only one arrived. This one is on `mac-testing`, because sending audio needs it too.
- A picture that could not be read or was refused would have kept a transcript from coming back, and a new name that failed would have held up new recordings.
- On Windows, a copied file would have counted as made at the time of copying.
- Small screenshots kept what is hidden in them, such as a place.
- On computers, pictures piled up in the memory. Adding 120 photos took 4.1 GB, and 3 GB of that stayed. Now it is half a gigabyte.
- A folder in `recordings` that someone had copied or renamed kept Glaud from starting at all. Now it is left alone.
- With 45 photos, the PDF for Gemini had 50 MB. Now it has 15, and the pictures are sharper.
- On the phone, a chat app opened on top of Glaud, in the same window. Now it has its own.

### The Mac, on `mac-testing`

The whole list is in the [pull request](https://github.com/Hebleh/Glaud/pull/1), and all measurements in [MAC.md](MAC.md#results). The most important things: the microphone gave only silence because the signature did not ask for it, updates lost the permissions, classes were recorded with AirPods, warnings could go unnoticed, the installer contained another app than the one that was tested, and recording a call took far too much power.

## What was tested

All on 25 December 2026, with the owner's MacBook Air (M3, macOS 26.6.2) and OnePlus (Android 17). Recordings were of a made-up lecture, computer voices or an empty room.

| What | How | Result |
|---|---|---|
| All automatic tests | On the Mac | 188, 2 skipped because they need Node.js and a sound file. All pass. Every new test was seen to fail when its code was broken |
| `scripts/check-mac.sh` | With the final code | All 21 pass |
| **Phone, 25 minutes in use** | `scripts/stress-recording.sh`: 78 rounds of browsing, videos, maps, photos, rotating, power saving and flight mode | 1,528 s went by, 1,530 s are saved. Android never muted the microphone. This was the version before the last four fixes, which change nothing about the sound |
| **Phone, pictures while recording** | A real recording of 6 minutes and 15 seconds | Nothing missing. A photo taken with Glaud went to 00:42, one shared from the gallery to 01:21, a screenshot to 03:44, and a picture copied in Chrome to 06:02, each when it was taken. The same picture twice was added once |
| **Phone, transcribing by itself** | The made-up lecture, 29 minutes | The text was there after 2 minutes, the speaker labels after 11. 99.7% of the words are the same as from the Mac. It took up to 2 GB of memory, and the battery reached 43 °C |
| **Phone to Mac** | Over a cable, with three pictures | Arrived within seconds. The transcript came back the same after 7 minutes. With the connection cut in the middle, only the rest was sent, and the sound is the same to the last byte. A new name and another picture went along with the next recording |
| **Phone, microphone** | Photos in Glaud and in the camera app, then filming | Photos never took the microphone. Filming for 6 seconds did. Glaud said so and noted it |
| **Phone, chat apps** | The three real apps, up to the Send button | Everything arrives, see the [table](PICTURES.md#what-each-chat-app-gets). Sound for a 29-minute lecture takes 40 seconds to prepare |
| **Phone, the PDF** | Text read back out of it and compared | All 5,766 words intact, each picture below its line |
| **Phone, 45 photos** | A class of nearly three hours, handed to Gemini | A PDF of 15 MB after 7 seconds. The number on every photo matches its line. The way back to Android's own pictures works too |
| **Phone, going back to Glaud** | From each chat app, with something ready to be sent | Glaud's icon always shows Glaud. ChatGPT and Claude still have the draft afterwards. Gemini starts over when it is opened from its icon |
| **Phone, other ways out** | **Share as one file** and **Export notes** | One PDF of 0.9 MB, and a text with three pictures linked in place |
| **Mac, adding pictures** | The installed app, with the real clipboard | A screenshot file, a HEIC photo and two dropped files went to the right moments. A picture without a file went to the current moment of a running recording. Text on the clipboard was left alone |
| **Mac, handing over** | Seven files, six times | All seven on the clipboard every time |
| **Local summary with pictures** | Ternary Bonsai 27B, ten minutes with three pictures | The model mentioned none of them, although it was asked to. Glaud adds them since then |
| **Mac, everything else** | See [MAC.md](MAC.md#results) | A pretend call through WebRTC, 45 photos at once, a speaker that changes its quality, nearly three hours of recording, and more |
| **Through the relay** | Automatic tests, with a stand-in for Google | Pictures and names arrive, and a picture that fails holds up nothing |

## What was not tested

- **Windows:** nothing at all.
- **Sending** in a chat app, and what the answer looks like. On computers, pasting several files into the websites.
- **Cmd+V pressed by a person**, and the window for saving notes. The helper pressed the keys from inside the app.
- **A real phone recording for longer than 25 minutes, or with the screen off.**
- **A phone call during a recording** on a real phone.
- **Real Wi-Fi, Tailscale and the relay with Google** itself.
- **The Mac with a person at it:** earbuds, the lid, a restart, and listening to a recording.
- **Phones other than the OnePlus**, and other camera apps than its own.
- Everything in the lists above that is not ticked.

## How to test without a person

### On a phone

With `-Ptrial`, Gradle builds a second app called **Glaud Trial**. It keeps its own recordings, so nothing can happen to the real ones, and any computer can install it:

```bash
./gradlew :androidApp:assembleDebug -Ptrial
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

As a debug build, it lets you put a made-up recording into it:

```bash
adb push demo /data/local/tmp/demo # a folder like the ones in recordings/, named like 20260101-120000-demo inside
adb shell "run-as app.glaud.trial cp -r /data/local/tmp/demo/. files/recordings/"
adb shell uiautomator dump /sdcard/ui.xml # then adb pull: every text on the screen, with its place, for adb shell input tap
```

- The folder needs a name like in the example, with four letters or digits at the end. Glaud leaves out all others.
- **To send something to a computer without Wi-Fi**, start a second Glaud there with a folder of its own and `"receiveFromPhone": true` in its `settings.json`. After `adb reverse tcp:47800 tcp:47800`, the phone finds it at `127.0.0.1`. The link behind the code for pairing has the other values for `computer` in the trial app's `settings.json`. Add `"useMobileData": true` there, or it waits for Wi-Fi.
- **Never press Send** in somebody's chat app, use only made-up content, and empty the draft afterwards.
- The gallery and the share menu show private pictures and contacts. Read them as text, without screenshots.
- `uiautomator` finds nothing while something on the screen keeps moving, such as the level of a running recording.

### In the installed computer app

[`scripts/drive/Driver.java`](../scripts/drive/Driver.java) presses buttons from the inside, while the window can stay behind others. How to start it is in [DEVELOPING.md](DEVELOPING.md#trying-the-installed-app-without-a-person).

## What already cost time

- **Run `jvmTest`, not only `:shared:jvmTest`.** A test in `localModels` did not even compile for a while, and only `scripts/check-mac.sh` noticed.
- **The clipboard of a test is not the real one.** Copying several files always worked on a private clipboard, and mostly failed on the one that everybody uses.
- **Chat apps drop things without saying so.** Look at the draft, and at how its text ends.
- **A check that passes proves little until it has failed once.** One test for the sheet of pictures only looked along the diagonal, where a wrong order looks right.
- `JAVA_TOOL_OPTIONS` set with `launchctl setenv` stays in every program opened afterwards. Use `open --env`, and `unset` it in the terminal.
