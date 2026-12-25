# Where to pick up

State on 25 December 2026, after a night and a day of work on the Mac. For whoever goes on, a person or an AI assistant, on any computer. Read [AGENTS.md](../AGENTS.md) first for the rules. Change this page as you go, and delete it when nothing is left.

## In short

- **Glaud works on a Mac**, and can now put **pictures** into recordings on all three systems, ask for a **name**, and hand everything to Gemini, ChatGPT or Claude.
- **Nothing of this has run on Windows yet.** That is the most important thing to do next.
- **No real class, no real call and no real voice** has been recorded yet, on any device.
- Nothing has been sent to a chat app so far, only filled in up to the Send button.

## Where things are

| Branch | Pull request | What |
|---|---|---|
| `mac-testing` | [1](https://github.com/Hebleh/Glaud/pull/1), into `pre-release` | Everything for the Mac. Merge this first |
| `pictures` | into `mac-testing` | Pictures, names, and what the chat apps get. Merge this second, after GitHub has pointed it at `pre-release` |

Neither is merged, because the owner wants to decide that. Both change `shared/src/commonMain`, which all three apps use.

**On the devices.** The Mac has the version from `pictures`. So does the phone, and that one was installed from the Mac. Every computer signs with a key of its own, so for now only this Mac can update Glaud on the phone. Do not remove the app to get around that, because its recordings would be gone. To try something from another computer, install a second app next to it, see [below](#on-a-phone).

## Do this next

### 1. On the PC, without anybody

Take the branch `pictures`. It includes `mac-testing`.

- [ ] **Tests:** `.\gradlew.bat jvmTest :desktopApp:test`. On the Mac these are 184, with 2 skipped. On Windows three more are skipped, because they need a Mac.
- [ ] **Record** ten minutes as a class, and ten as a meeting with something playing. Both are complete and play. Importing, the resampling of the computer's sound and saving files were changed on the Mac, and never ran on Windows.
- [ ] **Paste a picture without a file.** While it records, take a snip with Win+Shift+S and press Ctrl+V in Glaud. It lands at that moment.
- [ ] **Paste and drop files.** Copy a photo in the Explorer and press Ctrl+V, then drag one onto the window. One from the time of an earlier recording goes there by itself. Also try one that was copied from another drive: its time of creation is new, and Glaud has to use the older of the two times.
- [ ] **Text still works.** Ctrl+V in a text field pastes text, also with a picture on the clipboard before.
- [ ] **Hand over.** Press **Summarize in …** in a recording with pictures. Glaud says "Copied as … files". Paste into the chat site in Chrome and in Edge, and look whether all of them arrive.
- [ ] **Export notes** makes a folder with the text and the pictures. Open the text in something that shows Markdown.
- [ ] **The phone app** builds. Do not install it over the real one, see above.
- [ ] **The workflow for GitHub** that is ready on the PC can be pushed now. Only the owner's own login may do that.

The buttons can be pressed without anybody's mouse, see [below](#in-the-installed-computer-app).

### 2. With the phone plugged in and unlocked

- [ ] `scripts/stress-recording.sh <serial> 25`. It is loud and vibrates. The last try was stopped after 7 minutes, with nothing missing until then.
- [ ] An hour with the screen off, and a transcript made on the phone. The speech model is a download of 704 MB.
- [ ] Pairing with a computer over Wi-Fi, then a recording with pictures. The pictures and a changed name arrive too.

### 3. With the owner

- [ ] **Speak and listen.** Nobody has listened to a recording from the Mac yet. The steps are in [MAC.md](MAC.md#2-record-with-the-microphone), with earphones, the lid and a restart in [step 4](MAC.md#4-try-to-lose-a-recording).
- [ ] **Press Send once in each chat app**, with a recording that has pictures. Does the answer mention each picture at the right place? Does Gemini follow the instructions inside the PDF? If not, `shareForChat` in `MainActivity.kt` is the place to change.
- [ ] **A real class**, with a few photos of the board, on the phone and a computer at the same time.
- [ ] **A real call** in Zoom or Google Meet.
- [ ] **Turn on Glaud's notifications** on the Mac, under **System Settings**, **Notifications**.

### 4. For the owner to decide

- **Which computer updates the phone app?** One shared key for all of them would end the problem for good, and is on the list in [PLAN.md](PLAN.md#next). It takes removing Glaud from the phone once, after saving its recordings.
- **Summaries on a Mac with 16 GB:** they work, but memory gets tight. A chat app or the PC does it better.

### 5. Ideas for later

- Tell the paired computer when a picture was removed.
- Send a picture again that did not get through the relay.
- A PDF with the pictures on computers too. The library that draws the app cannot make one, so this takes another library.
- Read HEIC on Windows.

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

### The Mac, on `mac-testing`

The whole list is in the [pull request](https://github.com/Hebleh/Glaud/pull/1), and all measurements in [MAC.md](MAC.md#results). The most important things: the microphone gave only silence because the signature did not ask for it, updates lost the permissions, classes were recorded with AirPods, warnings could go unnoticed, the installer contained another app than the one that was tested, and recording a call took far too much power.

## What was tested

All on 25 December 2026, with the owner's MacBook Air (M3, macOS 26.6.2) and OnePlus (Android 17). Recordings were of a made-up lecture, computer voices or an empty room.

| What | How | Result |
|---|---|---|
| All automatic tests | On the Mac | 184, 2 skipped because they need Node.js and a sound file. All pass, also without the local models. Every new test was seen to fail when its code was broken |
| `scripts/check-mac.sh` | With the final code | All 21 pass |
| **Phone, while recording** | A real recording of 6 minutes and 15 seconds | Nothing missing. A photo taken with Glaud went to 00:42, one shared from the gallery to 01:21, a screenshot to 03:44, and a picture copied in Chrome to 06:02, each when it was taken. The same picture twice was added once |
| **Phone, microphone** | Photos in Glaud and in the camera app, then filming | Photos never took the microphone. Filming for 6 seconds did. Glaud said so and noted it |
| **Phone, chat apps** | The three real apps, up to the Send button | Everything arrives, see the [table](PICTURES.md#what-each-chat-app-gets). Sound for a 29-minute lecture takes 40 seconds to prepare |
| **Phone, the PDF** | Text read back out of it and compared | All 5,766 words intact, each picture below its line |
| **Phone, other ways out** | **Share as one file** and **Export notes** | One PDF of 0.9 MB, and a text with three pictures linked in place |
| **Mac, adding pictures** | The installed app, with the real clipboard | A screenshot file, a HEIC photo and two dropped files went to the right moments. A picture without a file went to the current moment of a running recording. Text on the clipboard was left alone |
| **Mac, handing over** | Seven files, six times | All seven on the clipboard every time |
| **Local summary with pictures** | Ternary Bonsai 27B, ten minutes with three pictures | The model mentioned none of them, although it was asked to. Glaud adds them since then |
| **Between devices** | Automatic tests only, directly and through a stand-in for the relay | Pictures and names arrive, and a picture that fails holds up nothing |

## What was not tested

- **Windows:** nothing at all.
- **Sending** in a chat app, and what the answer looks like. On computers, pasting several files into the websites.
- **Cmd+V pressed by a person**, and the window for saving notes. The helper pressed the keys from inside the app.
- **Pictures between real devices**, over Wi-Fi or the relay.
- **Phones other than the OnePlus**, and other camera apps than its own.
- **A class of hours with many pictures.** The code for more than nine is only covered by tests.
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
