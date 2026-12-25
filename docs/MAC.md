# Finishing Glaud on a Mac

**Glaud works on a Mac, but has not been in a real class or call yet.** Everything that a Mac can test without anybody speaking, listening or carrying it around is done, see [Results](#results). This page has what is left, in the order to do it. Tick things off as you go, and write down what you find.

| Step | What |
|---|---|
| [1](#1-install-it) | Install it |
| [2](#2-record-with-the-microphone) | Record with the microphone |
| [3](#3-use-the-mac-for-other-things-meanwhile) | Use the Mac for other things meanwhile |
| [4](#4-try-to-lose-a-recording) | Try to lose a recording |
| [5](#5-check-the-warnings) | Check the warnings |
| [6](#6-record-calls) | Record calls |
| [7](#7-transcripts-and-chat-apps) | Transcripts and chat apps |
| [8](#8-summaries) | Summaries |
| [9](#9-phone-pc-and-other-networks) | Phone, PC and other networks |
| [10](#10-record-a-real-class) | Record a real class |
| [11](#11-finish-up) | Finish up |

**Working with an AI assistant?** Paste this to start it:

```text
Help me finish the Mac side of Glaud, a recorder app for classes and meetings. The code is in ~/glaud-code.

Read AGENTS.md and all of docs/MAC.md. What is left there needs me: speaking, listening, calls, AirPods, closing the lid.
Tell me what to do in one sitting at a time, then check the files afterwards and write the results down.

- Losing a recording is not acceptable. Recording and the raw transcript come before everything else.
- Say plainly what was tested and what was not.
- The repository is public. Keep recordings, transcripts and my email address out of it.
```

## Before you start

- **Steps 1 to 4 matter most.** Losing a recording is the one thing that must not happen. If something fails there, fix it before you go on.
- **When you test recording, open Glaud from Applications.** macOS gives permissions to whatever started the app. When it is started from a terminal, it uses the terminal's permissions, so the test says nothing.
- **A phone only accepts updates from a computer with [its key](DEVELOPING.md#the-phones-key).** Removing the app to get around that deletes its recordings.
- **Never commit recordings or transcripts.** This repository is public.

## 1. Install it

You need a Mac with an Apple chip and macOS 14.6 or later, and the tools from [CONTRIBUTING.md](../CONTRIBUTING.md#get-it-running).

- [ ] Quit Glaud, then build and install it. Use this for every update, too:

  ```bash
  scripts/install-mac.sh
  ```

- [ ] Open Glaud from Applications, go to **Settings** and download the speech model (704 MB).
- [ ] **Allow notifications.** macOS asks once, soon after the first start. On the first Mac they ended up switched off. The switch is under **System Settings**, **Notifications**, **Glaud**.
- [ ] Look around: sharp text, light and dark mode, a small window, and Cmd+C and Cmd+V in text fields. Cmd+W closes the window, and Cmd+comma opens the settings.
- [ ] **The icon in the menu bar is visible**, with as many icons as you usually have. macOS hides those that do not fit next to the notch.

**Permissions.** macOS asks for the microphone at the first recording, for the Mac's own sound at the first meeting, and perhaps for the local network when you connect a phone. It ties the answers to the app's signature. The script signs Glaud with a certificate that it makes once and keeps in `~/.glaud-signing`, so the answers stay after an update. Whoever has that folder can make an app that macOS takes for Glaud, so keep it to yourself.

If a switch in System Settings is on but Glaud still gets no sound, quit Glaud, reset the answers and try again:

```bash
tccutil reset Microphone app.glaud
tccutil reset AudioCapture app.glaud
```

**For other people's Macs**, build an installer with `./gradlew :desktopApp:packageDmg`. A Mac refuses to open it, because it is not signed by a registered developer. After copying Glaud to Applications, they run `xattr -dr com.apple.quarantine /Applications/Glaud.app` once, and macOS asks for the permissions again after each update. Avoiding both takes the Apple Developer Program, which costs money every year.

## 2. Record with the microphone

- [ ] **Speak, then play it back.** Your voice has the right speed and pitch, without crackling. Java converts the microphone's rate itself, and nobody has listened to the result yet.
- [ ] **Answer the question late.** Reset the permission as above, press **Record** and wait half a minute before you allow the microphone. The sound then starts by itself within 10 seconds, without stopping the recording.
- [ ] **Refuse the permission.** Reset it, record and choose **Don't Allow**. After about 24 seconds Glaud says that no sound is coming in. Then turn it on in System Settings. macOS may want to quit and reopen Glaud, which is refused until you press Stop.
- [ ] **A quiet, distant voice.** Play a lecture on your phone at the far end of a room, quietly. Glaud says that the voice is very quiet, and the transcript is still mostly right.
- [ ] **Buttons.** Mark, Pause, Resume and Stop work in the window and in the menu of the icon in the menu bar.

## 3. Use the Mac for other things meanwhile

- [ ] **Half an hour of normal use** on battery, with the window closed: browse, watch videos, switch between full-screen apps. Afterwards the length matches the clock, and the recording does not say "Could not be recorded".
- [ ] **Low Power Mode** on, for ten minutes.
- [ ] **Battery.** Write down how much an hour of recording takes.

If macOS slows Glaud down in one of these, the recording has holes or ends up too short. The stronger fix is to tell macOS from inside the app that it is busy, with `beginActivityWithOptions` of `NSProcessInfo`. `caffeinate` does not help, because it only speaks for itself.

## 4. Try to lose a recording

After each of these, everything up to that moment must be there. If a stretch is missing, the recording says "Could not be recorded" with the times.

- [ ] **Force Quit** it with Option, Command and Esc. macOS asks the app to end first, so the recording is finished properly, and Glaud stays closed. That is what happened when a program did the same.
- [ ] **Restart the Mac** while it records. macOS says that Glaud interrupted the restart. After you press Stop, the restart works.
- [ ] **Lose power**, by holding down the power button. When you open Glaud within 15 minutes, it goes on by itself. Later, it says that a recording was cut short and lets you continue it.
- [ ] **Close the lid** for a minute. The recording goes on by itself afterwards, with sound, and notes the gap. Nothing can be recorded while the lid is closed.
- [ ] **Close the lid with an external screen and power connected.** The Mac stays awake, but [Apple turns off a MacBook's own microphone](https://support.apple.com/guide/security/hardware-microphone-disconnect-secbbd20b00b/web). Glaud has to warn that no sound is coming in.
- [ ] **Put AirPods away.** Record a **Meeting** with them, then put them in their case. Glaud goes on with the Mac's own microphone within a few seconds.
- [ ] **Connect AirPods later.** Start without them, then connect them. Glaud stays with the Mac's own microphone. Listen to make sure.
- [ ] **A class with AirPods in your ears.** The card says "Recording with" and the Mac's own microphone.
- [ ] **Unplug a USB microphone or headset** while it records, if you have one.
- [ ] **Share the microphone.** Use dictation, Siri, Voice Memos and FaceTime while it records. Unlike on Android, both should get sound.

## 5. Check the warnings

Nobody looks at the window during a class. When something is wrong, Glaud therefore also puts an orange dot on its icon in the menu bar, sends a notification, and lets its icon in the Dock jump until you open it.

- [ ] **No sound.** Turn the input volume down to zero under **System Settings**, **Sound**, **Input**, and close the window. All three come after about 24 seconds.
- [ ] **Paused.** After three minutes, Glaud reminds you that nothing is being recorded.
- [ ] **A Focus, or sharing the screen** in a call, hides notifications. The orange dot and the jumping icon are still there.

## 6. Record calls

Meetings also record what the Mac plays, and classes do not. The switch **Include this computer's sound, for calls and online classes** is on the first screen, separately for each type.

- [ ] **Listen to a recorded sentence.** Put on headphones, record a **Meeting**, and run the command below. The card then says "This computer's sound is recorded too." When you play the recording, you hear the sentence, although the microphone could not.

  ```bash
  say "This is the other side of the call"
  ```

- [ ] **Refuse the permission for the Mac's sound.** After a minute, Glaud says once that it only hears the microphone so far. Allow it again: does the sound start by itself, or only with the next recording?
- [ ] **Zoom**, with a [test meeting](https://zoom.us/test) and then a real one, the longer the better. If you are alone, join from your phone in another room. Try it with each of these. You hear both sides, nothing is missing, and answers do not come before their questions.
  - [ ] The Mac's own speakers
  - [ ] AirPods
  - [ ] A USB headset, if you have one. An earlier version of the library recorded the headset's microphone instead of the other side
- [ ] **Google Meet**, in the browser you usually use. A pretend call in Chrome worked, see the [results](#results).
- [ ] **Connect or remove AirPods during a call.** The other side is back in the recording after about a second.
- [ ] **Another speaker in Zoom.** Glaud records the speaker that is chosen in macOS. If Zoom's own settings use another one, the other side is missing, and the card should say "No sound from this computer yet." Leave Zoom at "Same as System".

The code is in `native/capture`, and in `ComputerAudio.kt`.

## 7. Transcripts and chat apps

- [ ] **Pictures.** While it records, take a screenshot with Cmd+Shift+4, copy the file and press Cmd+V in Glaud. Also drop a photo on the window. Both land where they belong. All of it worked when a program did it, see [PICTURES.md](PICTURES.md).
- [ ] **Summarize in Gemini, ChatGPT or Claude.** The browser opens, and Cmd+V pastes the instructions with the whole transcript. If there are pictures, it attaches a text file and the pictures instead.
- [ ] **Copy as one file**, and **Send audio.** Cmd+V attaches the files in the chat. Pasting them works in Chrome and in the engine of Safari, but nobody has tried the chat apps themselves.
- [ ] **Export notes** saves a file, or a folder if there are pictures.
- [ ] **Import a voice memo** (M4A).
- [ ] **Record while it transcribes.** Transcribing pauses at once, and goes on after you stop.
- [ ] **Name a voice**, record it again, and see whether Glaud recognizes it.
- [ ] **Everything else** is the same code as on Windows: questions across recordings, renaming, continuing a recording, and the bin. One quick look is enough.

## 8. Summaries

This is a convenience, because the chat apps can summarize too. Do not spend long here.

- [ ] **Memory.** Download the summary model in the settings (5.4 GB on >12 GB Macs, 2.6 GB otherwise). The summary starts by itself after the transcript. On a MacBook Air M3 (16 GB) with `llama.cpp` `b13712`, Qwen3.5 9B uses `5.47 GB` on `MTL0` (`6.11 GB` total incl. host), stayed at `green` memory pressure with zero swap added when idle, and summarized a 49-minute lecture in `2m 54s` (earlier Bonsai 27B took `8m 05s` on `b13712` and turned `yellow`). If the Mac is tight on memory with many apps open, turn off **Summarize automatically after transcribing**. The choice is made by `LocalModel.choose` in `LocalModel.kt`, and [localModels](../localModels/README.md) has the full results.
- [ ] **Your own models**, if LM Studio or Ollama runs on the Mac: **Find on this computer** lists them.

If the model does not start, run the engine by hand to see why:

```bash
"$(find /Applications/Glaud.app -name llama-server)" -m ~/Glaud/models/summary/qwen3.5-9b-q4_0.gguf -c 16384 -fa on -ctk q8_0 -ctv q8_0 --port 8123
```

## 9. Phone, PC and other networks

**Phone to Mac**

- [ ] On the Mac, turn on **Transcribe and summarize recordings from my other devices**. macOS may ask about the local network, and its firewall about incoming connections. Allow both.
- [ ] Press **Show pairing code** and scan it with Glaud on the phone. Record something there. The transcript appears on the phone before the summary does.
- [ ] Connect both to another network, such as the phone's hotspot. They find each other again.
- [ ] Let the Mac sleep. The recording waits on the phone and arrives later.
- [ ] To keep the Mac ready, add Glaud under **System Settings**, **General**, **Login Items**.

**Mac to PC**

- [ ] On the PC, turn on the same switch and choose **Copy the code for another computer**. On the Mac, choose **Enter pairing code**. Send the code to yourself privately, because whoever has it can send recordings to that PC.
- [ ] Record on the Mac. The transcript comes back from the PC.

**From school**

- [ ] With [Tailscale](https://tailscale.com) on both devices. Pair them again while it is on.
- [ ] With the [relay](RELAY.md). Set it up on the computer that does the work, so on the PC if the PC summarizes. It has never run on Google's real servers.

## 10. Record a real class

- [ ] Record a whole class on battery, with the Mac in front of you and used as always. Let the phone record too, as a safety net. This step is done when nothing is missing on the Mac, and the transcript is good enough to study from.

Ask before you record. Laws and school rules vary.

## 11. Finish up

- [ ] **Go back to a released cpal.** The call recorder is built with a development version of that library, pinned to one commit, because the released one (0.18.2) records a USB headset's microphone instead of the call. After the next release, use it for both systems and delete `native/capture/macos`.
- [ ] **Test on GitHub's Macs.** A workflow that tests every change and builds the Mac app is ready, but not on GitHub yet. The owner of the repository has to push it from the PC. After that, let it run `scripts/check-mac.sh` too.
- [ ] Add what you found to the [results](#results), and update the status and the known limits in [PLAN.md](PLAN.md).
- [ ] Take out of this page what is done. Delete it when nothing is left.

## Testing without a person

For an AI assistant, or anyone who changes the Mac app. Read [AGENTS.md](../AGENTS.md) for the rules first.

**Automatic checks.** Quit Glaud, then run this after every change. It takes a little over a minute:

```bash
scripts/check-mac.sh
```

It runs the tests, builds the app, and has it record while it is killed, asked to quit and opened twice. It records silence into a folder of its own, so it touches neither your microphone nor your recordings. macOS may ask whether the terminal may record this Mac's sound and control Glaud. When a check fails, look here:

| What fails | Where to look |
|---|---|
| tests pass | The reports in `*/build/reports/tests` |
| may ask for the microphone | `desktopApp/mac.entitlements`. Without the entry for the microphone, macOS gives the app silence and never asks |
| the summary engine runs | `localModels/llama/build.gradle.kts`, which picks the files from the official llama.cpp build |
| this Mac's sound can be captured | `native/capture`. Run the helper by hand to see its message, see [below](#where-to-look). It needs speakers or headphones |
| continues a recording that was cut off | `recover` in `DesktopApp.kt` |
| starts again after being killed | `guardAgainstCrashes` in `DesktopAudio.kt`, and `guard` in `native/capture/src/main.rs` |
| does not quit while recording | `setQuitHandler` in `Main.kt` |
| opening it twice leaves only one | The lock file in `Main.kt` |
| closes when it has to, finishes the recording first | The shutdown hook in `Main.kt` |
| is not slowed down while hidden | `keepFullSpeedWhileHidden` in `Main.kt` |

It also draws every screen to `desktopApp/build/screens`. Look at the pictures when you change one.

**Record without anyone clicking.** Glaud goes on with a recording that was cut off, so it starts by itself when it finds something that looks like one. This uses the real microphone, so tell the person each time before you start. The first command must print nothing, because the rest would end a real recording:

```bash
pgrep -f Glaud.app/Contents/MacOS/Glaud
```

Then, in the folder with the code:

```bash
T=$(mktemp -d); ID=20260101-120000-test; mkdir -p "$T/recordings/$ID"
cp -cR ~/Glaud/models "$T/models"
sed -n '/^base64 --decode/,/^END/p' scripts/check-mac.sh | sed '1d;$d' | base64 --decode > "$T/recordings/$ID/audio.opus"
echo "{\"id\": \"$ID\", \"title\": \"Test\", \"kind\": \"Meeting\", \"createdAtMs\": 0}" > "$T/recordings/$ID/recording.json"
echo "$ID" > "$T/active"

open --env "JAVA_TOOL_OPTIONS=-Dglaud.home=$T" /Applications/Glaud.app # records right away
sleep 10; say "Photosynthesis takes place in the chloroplast"; sleep 3
pkill -TERM -f Glaud.app/Contents/MacOS/Glaud; sleep 5 # ends the recording properly

open --env "JAVA_TOOL_OPTIONS=-Dglaud.home=$T" /Applications/Glaud.app # transcribes it by itself
```

After a while, `transcript.json` in `$T/recordings/$ID` contains the sentence. `recording.json` next to it has the length and the gaps. A meeting records the Mac's sound too, even with the volume at zero, and `"kind": "Class"` leaves it out. Afterwards:

```bash
pkill -TERM -f Glaud.app/Contents/MacOS/Glaud; rm -r "$T"
```

Add `-Dglaud.fakeMicrophone=1` after the folder to record silence instead of the room.

**Press buttons in the installed app.** A helper can do that from the inside, see [DEVELOPING.md](DEVELOPING.md#trying-the-installed-app-without-a-person).

**Where your checks stop**

- The phone app uses the same code in `shared/src/commonMain`. If you change something there, say so in the pull request, so that the phone app is tested before merging.
- Work also goes on in `pre-release` on a PC. Fetch before you push, and never force a push. Both sides may edit [PLAN.md](PLAN.md).

**What already cost time**

- A check only proves something if it can fail. Break the code once and see it fail. One check here kept passing because it looked at old results.
- `open` gives Glaud its own permissions. The program inside the app, `./gradlew :desktopApp:run` and the call recorder by itself use the permissions of whatever started them, which is you.
- Whatever is set with `launchctl setenv` ends up in every app that is opened meanwhile, also your own. `open --env` only reaches the one.
- jpackage signs again when it makes the installer, without the entitlements, and Gradle's copying takes away the right to run from the helper programs. `desktopApp/build.gradle.kts` puts both right.
- Many things can be tested without a sound: play into a virtual device such as BlackHole, make a pretend headset out of it, or play while the Mac is muted.
- Gradle can bring back a broken result from its cache, even after `clean`. Add `--rerun` to the task.
- Early claims about how well things work turned out too good. Say what was measured, and on what.

## Where to look

| What | Where |
|---|---|
| Everything Glaud saves | `~/Glaud`, or `~/Glaud recordings` if the source code is in `~/Glaud` |
| Whether it is recording right now | `audio.opus` in the newest folder of `recordings` there grows every second |
| Length and gaps of a recording | `durationMs` and `gaps` in `recordings/<name>/recording.json` there |
| Errors of the window | `errors.txt` there |
| Why it does not even start | Run `/Applications/Glaud.app/Contents/MacOS/Glaud` in a terminal and read what it prints |
| Crashes | The Console app, **Crash Reports** |
| Why macOS refuses something | `/usr/bin/log stream --predicate 'process == "tccd"' \| grep -i glaud`, then try again in Glaud |
| What happens to notifications | `/usr/bin/log stream --predicate 'process == "usernoted"' \| grep app.glaud`. "Presenting … as none" means that they are switched off |
| Glaud and its helpers | `pgrep -fl -i glaud` |
| What keeps the Mac awake | `pmset -g assertions` |

**Try the call recorder by itself.** The first line it prints is `GLAUD`, the sample rate and the number of channels. After that comes sound, so only show the beginning. Here the terminal needs the permission, not Glaud:

```bash
sleep 5 | "$(find /Applications/Glaud.app -name glaud-capture)" system | head -c 20
```

## Results

All on a MacBook Air with M3, 16 GB and macOS 26.6.2, on 25 December 2026. Write down what happened, also when it went well. Leave out anything personal.

| What | Result |
|---|---|
| **Microphone** | The first build could not use it, because the entry for it was missing from the signature. Now macOS asks, and there is sound from the first moment. **Not tried:** answering late or refusing, and listening to a recording |
| **Length** | 233 s by the clock, 233.9 s saved |
| **Nearly three hours** | 2 hours and 46 minutes in a quiet room, with the screen off and locked for the last 78 minutes. It never fell behind the clock, not even while the summary model filled the memory. Memory stayed under 300 MB. It took 16 minutes of processor time, most of it for converting the Mac's own sound, which takes a tenth of that now |
| **Killed** with `kill -9` | Saving sound again after 1.9 s, with 1.3 s noted as missing. The window in front stayed in front |
| **Force Quit**, done by a program | macOS asks the app to end first. The recording was finished properly and plays, and Glaud stayed closed |
| **Quit** in the menu | Refused while recording, and the window says why |
| **Disk full** for a minute | 77 s by the clock, 77 s saved, with silence as the microphone |
| **Which microphone** | With a virtual one chosen in macOS, a class was recorded with the Mac's own, a meeting with the chosen one, and a recording that was already running stayed with what it had. The same rule is there for Bluetooth, but only a unit test has checked it |
| **A headset that goes away** | A pretend one lost its microphone in the middle of a class. The Mac's own took over within a second, with nothing missing |
| **No sound coming in** | After about 25 s the Dock icon jumps, and macOS shows no notification if they are off. Nobody has looked at the orange dot yet |
| **The Mac's own sound** | In the recording of a meeting, also with the volume at zero and muted. In a class recorded in the same minute it is missing, as it should be. **No real call yet** |
| **An hour of a pretend call** | The muted Mac played a lecture for an hour. All of it is in the recording, always 10 to 20 ms behind the microphone, so nothing drifts apart |
| **A pretend call in Chrome** | Twice for two minutes, with a pause. The sound went through WebRTC, as in Google Meet, with [a page made for that](../scripts/drive/call.html). The other person is complete in the recording, 0.12 to 0.15 s late, which is the delay of the call. Chrome heard the microphone just as well while Glaud recorded. The Mac was muted, and nobody spoke on this side |
| **Changing the speaker during a call** | Twice. The other side was back in the recording in less than a second |
| **A speaker that changes its quality** | As earbuds do when a call opens their microphone. A virtual one went from 48 to 16, 44.1 and back to 48 kHz while a tone played. The other side was missing for 0.4 to 0.5 s each time, and the pitch stayed right. **Not tried with real earbuds** |
| **Transcripts** | Computer voices only, so real ones will be worse. 65 s: 1.0% of the words wrong up close and 2.9% from far away. 13 minutes: 1.9%. An hour, made of the same 65 seconds 55 times: 0.4%, with nothing missing, and the text was there after 3 minutes. 29 minutes of an old lecture, 34 dB quieter, with echo and noise: 2.4%, one speaker found, as it should be. Speaker labels take longer than the text: 9 more minutes for the hour |
| **Interrupted transcripts** | A recording comes first, and the transcript goes on afterwards. Killed halfway, it continued where it was and came out the same |
| **Files for chat apps** | What Java puts on the clipboard, Chrome found only in part: no file with a space in its name, and only one of two. Now Chrome and Safari's engine both get all of them, and a transcript of 30,000 characters as text. Later it turned out that macOS often lost all but the first one or two, because the program that copied them had ended too early. Now it waits until all are there: seven files, six times out of six. **Not tried in the chat apps themselves** |
| **Pictures** | In the installed app, with the real clipboard: a screenshot file, a HEIC photo and two dropped files went to the right moments. Without a file, a picture goes to the current moment of a running recording. A helper pressed the keys, **not a person** |
| **45 photos at once** | Dropped onto a class of nearly three hours. All were in their places after 4 s, and ready for a chat app after another second, nine to a sheet. 120 photos filled 4 GB of memory at first, and now half a gigabyte |
| **Importing** | M4A, MP3, FLAC, MP4 and MOV work |
| **Updates** | After `scripts/install-mac.sh` had replaced the version in Applications, the microphone and the Mac's sound still worked without a question. When something goes wrong halfway, the old version stays in place |
| **Installer** for other Macs | Contains the tested app. Nobody has installed it by hand yet |
| **Icon in the menu bar** | There, to the right of the notch, with 13 icons in the menu bar |
| **Menus** | **Settings** and **Window**, **Close** work while recording. Nobody has pressed the shortcut keys yet |
| **Summaries** | On `local-model` (`llama.cpp` `b13712`, Metal `MTL0`, 26 December 2026): **Qwen3.5 9B Q4_0** summarized a 49-minute MIT biology lecture in `2m 54s` (`154.5 t/s` read, `14.93 t/s` write, `95.0%` KV reuse, `5.91 GB` peak RSS, `green` pressure, `0 MB` swap added; `75.4 ms` stop latency on kill with zero orphans). Across 9 `:localModels:evaluate` runs it averaged **`45.0/53 (84.9%)`** with 0 anti-facts (`bio` 17/18/18, `econ` 15/16/15, `meet` 11/13/12; mean `189 s / 231 s / 76 s`). Under identical `b13712` flags, **Qwen3.5 4B Q4_0** took `1m 51s` (`3.16 GB` RSS, `green`, `44.3/53`), while earlier **Ternary Bonsai 2.5 27B Q2_0** took `8m 05s` (`7.85 GB` RSS, `yellow`, `+111.6 MB` swap). When Safari, Claude, Antigravity, and a Gradle daemon were all open against a `1.47 GB` swap baseline, a cold 9B load briefly spiked to `red` (`+2.2 GB` swap) |
