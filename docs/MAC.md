# Finishing Glaud on a Mac

**Glaud works on a Mac, but has not been in a real class or call yet.** On 1 January 2027, nearly all of this page was simulated, with computer voices and a pretend microphone, see [Results](#results). What a simulation cannot show is still open. This page has that, in the order to do it. Tick things off as you go, and write down what you find.

| Step | What |
|---|---|
| [1](#1-install-it) | Install it, and look around |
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

Nobody there? [Most of it can be simulated](#if-nobody-is-at-the-mac).

**Working with an AI assistant?** Paste this to start it:

```text
Help me finish the Mac side of Glaud, a recorder app for classes and meetings. The code is in ~/glaud-code.

Read AGENTS.md and all of docs/MAC.md. First test what has changed since the newest results there, without me.
The rest needs me: speaking, listening, calls, earbuds, closing the lid. Tell me what to do in one sitting at a time, then check the files afterwards and write the results down.
If I say that I will not do anything by hand, follow "If nobody is at the Mac" instead.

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

The first Mac has the version of 1 January and the speech model. For an update, and for another Mac, quit Glaud and run this. A new Mac also needs the speech model (704 MB), which is under **Settings** in Glaud.

```bash
scripts/install-mac.sh
```

- [ ] **Allow notifications.** macOS asks once, soon after the first start. The switch is under **System Settings**, **Notifications**, **Glaud**. On the first Mac they were off for a week, and are on since 2 January.
- [ ] **Let Glaud through a Focus**, such as Do Not Disturb. While one is on, macOS puts the warnings into the Notification Center and shows them to nobody. Under **System Settings**, **Focus**, choose the one that you use, and add Glaud under **Allowed Apps**. Each Focus has a list of its own. On the first Mac, Glaud is allowed in Do Not Disturb.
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

- [ ] **Speak, then play it back.** Your voice has the right speed and pitch, without crackling. Java converts the microphone's rate itself. That went well with a computer voice from the Mac's own speakers, see [Results](#this-version), but nobody has listened to a recording yet.
- [ ] **Answer the question late.** Reset the permission as above, press **Record** and wait half a minute before you allow the microphone. The sound then starts by itself within 10 seconds, without stopping the recording.
- [ ] **Refuse the permission.** Reset it, record and choose **Don't Allow**. After a few seconds Glaud says that no sound is coming in, and after 24 that it may not be allowed to use the microphone. Then turn it on in System Settings. macOS may want to quit and reopen Glaud, which is refused until you press Stop.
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
- [ ] **Lose power**, by holding down the power button. Up to five seconds before that are missing. When you open Glaud within 15 minutes, it goes on by itself. Later, it says that a recording was cut short and lets you continue it.
- [ ] **Close the lid** for a minute. The recording goes on by itself afterwards, with sound, and notes the gap. Nothing can be recorded while the lid is closed.
- [ ] **Close the lid with an external screen and power connected.** The Mac stays awake, but [Apple turns off a MacBook's own microphone](https://support.apple.com/guide/security/hardware-microphone-disconnect-secbbd20b00b/web). Glaud has to warn that no sound is coming in.
- [ ] **Put earbuds away.** Record a **Meeting** with them, then put them in their case. Glaud goes on with the Mac's own microphone within a few seconds.
- [ ] **Connect earbuds later.** Start without them, then connect them. Glaud stays with the Mac's own microphone. Listen to make sure.
- [ ] **A class with earbuds in your ears.** The card says "Recording with" and the Mac's own microphone.
- [ ] **Unplug a USB microphone or headset** while it records, if you have one.
- [ ] **Share the microphone.** Use dictation, Siri, Voice Memos and FaceTime while it records. Unlike on Android, both should get sound.
- [ ] **Go on with another device**, see [DROPS.md](DROPS.md). Talk while the Mac records, press **Stop** as if it had died, and go on with the phone half a minute later. On the phone, open that recording, choose **Combine with another one** and **Send this one**, and get the file to the Mac. Open it with **Import audio**, which needs no ffmpeg. Its name has to stay as it is. Then open the first one on the Mac and choose **Combine with another one**. It should offer the one from the phone first, say how much is missing, and give you one recording with one transcript. Listen to the place where they meet.
- [ ] **The same with both running for a minute.** Nothing is missing then, and up to five seconds are there twice.

## 5. Check the warnings

Nobody looks at the window during a class. When something is wrong, Glaud therefore also puts an orange dot on its icon in the menu bar, sends a notification, and lets its icon in the Dock jump until you open it.

With a Focus on, the notification only comes up if Glaud is [allowed in it](#1-install-it).

- [ ] **No sound.** Turn the input volume down to zero under **System Settings**, **Sound**, **Input**, and close the window. The dot comes after about 4 seconds, and the other two after 24.
- [ ] **Paused.** After three minutes, Glaud reminds you that nothing is being recorded.
- [ ] **Sharing the screen** in a call hides notifications. The orange dot and the jumping icon are still there.
- [ ] **In front, with the window closed.** Glaud stays the app in front until you click on another one. The notification has to come up then too, and a click on it opens the window.

## 6. Record calls

Meetings also record what the Mac plays, and classes do not. The switch **Include this computer's sound, for calls and online classes** is on the first screen, separately for each type.

- [ ] **Listen to a recorded sentence.** Put on headphones, record a **Meeting**, and run the command below. The card then says "This computer's sound is recorded too." When you play the recording, you hear the sentence, although the microphone could not.

  ```bash
  say "This is the other side of the call"
  ```

- [ ] **Refuse the permission for the Mac's sound.** After a minute, Glaud says once that it only hears the microphone so far. Allow it again. Now the sound should start by itself within half a minute.
- [ ] **Zoom**, with a [test meeting](https://zoom.us/test) and then a real one, the longer the better. If you are alone, join from your phone in another room. Try it with each of these. You hear both sides, nothing is missing, and answers do not come before their questions.
  - [ ] The Mac's own speakers
  - [ ] Bluetooth earbuds
  - [ ] A USB headset, if you have one. An earlier version of the library recorded the headset's microphone instead of the other side
- [ ] **Google Meet**, in the browser you usually use. A pretend call in Chrome worked, see the [results](#results).
- [ ] **Connect or remove earbuds during a call.** The other side is back in the recording after about a second.
- [ ] **Another speaker in Zoom.** Glaud records the speaker that is chosen in macOS. If Zoom's own settings use another one, the other side is missing, and the card should say "No sound from this computer yet." Leave Zoom at "Same as System".

The code is in `native/capture`, and in `ComputerAudio.kt`.

## 7. Transcripts and chat apps

- [ ] **Pictures.** While it records, take a screenshot with Cmd+Shift+4, copy the file and press Cmd+V in Glaud. Also drop a photo on the window. Both land where they belong. All of it worked when a program did it, see [PICTURES.md](PICTURES.md).
- [ ] **Summarize in Gemini, ChatGPT or Claude.** The browser opens, and Cmd+V pastes the instructions with the whole transcript. If there are pictures, it attaches a text file and the pictures instead.
- [ ] **Copy as one file**, and **Send audio.** Cmd+V attaches the files in the chat. Pasting them works in Chrome and in the engine of Safari, but nobody has tried the chat apps themselves.
- [ ] **Export notes** saves a file, or a folder if there are pictures.
- [ ] **Import a voice memo** (M4A).
- [ ] **Record while it transcribes.** Transcribing pauses at once, and goes on after you stop.
- [ ] **Folders and notes.** Make a folder for a class and record in it. Write a note while it records, and press Enter. Is it in the summary, in the right place?
- [ ] **Voices.** Add somebody in the folder, record a talk between the two of you, and click each name once while that person talks. The transcript then has both names, and so does the next recording, without a click. Try it with more people, and from further away.
- [ ] **Dates for your calendar.** Say "How about Wednesday at four?", let somebody else say "Works for me", and press **Summarize in Gemini**. Does the answer list that meeting with the right date, and ask whether to add it? When you say "I have to check first" instead, it should not list it. The chat app has to be [connected to your calendar](FOLDERS.md#dates-for-your-calendar).
- [ ] **Names and terms.** Click the pencil next to the name of a folder, and type a few that come up in that class, such as the professor's name. **Transcribe again** corrects the transcripts that are there. New recordings in the folder use them from the start. It worked with computer voices, see the [results](#results). Are they right now, and is nothing changed that was right before?
- [ ] **Everything else** is the same code as on Windows: questions across recordings, renaming, continuing a recording, and the bin. One quick look is enough.

## 8. Summaries

This is a convenience, because the chat apps can summarize too. Do not spend long here.

- [ ] **Memory.** Download the summary model in the settings (5.4 GB, or 2.6 GB on a Mac with 8 GB of memory) and record a class with your usual apps open. Then press **Summarize on this device**. It needs about 6 GB. On a Mac with 16 GB, macOS stayed at the green level when little else was open, and turned red for a moment with many apps open. It only starts by itself if you turn on **Summarize automatically after transcribing**. The choice of the model is made by `choose` in `LocalModel.kt`, and [localModels](../localModels/README.md) has the results.
- [ ] **Your own models**, if LM Studio or Ollama runs on the Mac: **Find on this computer** lists them.

If the model does not start, run the engine by hand to see why:

```bash
"$(find /Applications/Glaud.app -name llama-server)" -m ~/Glaud/models/summary/qwen3.5-9b-q4_0.gguf -c 16384 -fa on -ctk q8_0 -ctv q8_0 --port 8123
```

## 9. Phone, PC and other networks

**Phone to Mac**

- [ ] On the Mac, turn on **Transcribe recordings from my other devices**. macOS may ask about the local network, and its firewall about incoming connections. Allow both.
- [ ] Press **Show pairing code** and scan it with Glaud on the phone. Record something there. The transcript appears on the phone, and so do the folders and voices from the Mac, and the other way round. **Both need the same new version for that.**
- [ ] Record on the phone and on a tablet, both paired with the Mac, then choose **Combine with another one** on the Mac. Neither of the two comes back from the phone or the tablet afterwards.
- [ ] Connect both to another network, such as the phone's hotspot. They find each other again.
- [ ] Let the Mac sleep. The recording waits on the phone, and arrives up to 15 minutes after the Mac is awake again, or at once when you open Glaud on the phone.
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

**Automatic checks.** Quit Glaud, then run this after every change. It takes a minute and a half:

```bash
scripts/check-mac.sh
```

It runs the tests, builds the app, and has it record while it is killed, asked to quit and opened twice. It records silence into a folder of its own, so it touches neither your microphone nor your recordings. macOS may ask whether the terminal may record this Mac's sound and control Glaud. When a check fails, look here:

| What fails | Where to look |
|---|---|
| tests pass | The reports in `*/build/reports/tests` |
| may ask for the microphone | `desktopApp/mac.entitlements`. Without the entry for the microphone, macOS gives the app silence and never asks |
| the summary engine runs | `localModels/llama/build.gradle.kts`, which picks the files from the official llama.cpp build |
| this Mac's sound can be captured | `native/capture`. Run the helper by hand to see its message, see [below](#where-to-look). It needs speakers or headphones. This check only shows that the helper starts. Whether it hears anything, only Glaud can tell, because the terminal usually lacks the permission |
| continues a recording that was cut off | `recover` in `DesktopApp.kt` |
| has everything on the disk after six seconds | `forceOntoStorage` in `Storage.kt`. It makes a copy of a disk while Glaud records on it, which has only what a power cut would leave |
| starts again after being killed | `guardAgainstCrashes` in `DesktopAudio.kt`, and `guard` in `native/capture/src/main.rs` |
| does not quit while recording | `setQuitHandler` in `Main.kt` |
| opening it twice leaves only one | The lock file in `Main.kt` |
| closes when it has to, finishes the recording first | The shutdown hook in `Main.kt` |
| is not slowed down while hidden | `keepFullSpeedWhileHidden` in `Main.kt` |

It also draws every screen to `desktopApp/build/screens`. Look at the pictures when you change one.

**Press buttons and record.** [`scripts/drive/mac.py`](../scripts/drive/mac.py) starts a copy of the app with a folder of its own, presses buttons in it, and reads what its window and its icon say. Your recordings and your mouse are left alone. It needs Xcode's command line tools and the [Java](DEVELOPING.md) that also builds the app.

```python
# python3 -i scripts/drive/mac.py
glaud = Glaud("/tmp/try").start()
glaud.press("Record")
play({"BlackHole 2ch": "lecture.wav"}).wait()
glaud.press("Stop")
glaud.text() # the transcript, once it is there
glaud.quit()
```

What is played into a virtual sound device, such as [BlackHole](https://github.com/ExistentialAudio/BlackHole), is the microphone of that copy. **Nobody is recorded that way, and no setting of the Mac changes.** To use the real microphone, tell the person first, and open Glaud by hand.

- `Glaud("/tmp/try", microphone="silence")` records nothing at all, and needs no virtual device.
- `glaud.do("close")` closes the window, and [`Driver.java`](../scripts/drive/Driver.java) has more of these, such as dropping pictures and choosing from the menu of the icon.
- Speech comes from `say -o lecture.wav --data-format=LEI16@48000 "..."`. Keep the text, and you can count what is missing afterwards.

**Combine two recordings without a second device.** Record the same lecture with two copies, one from the start and one from the middle. Stop both, close them, and copy the folder of one recording into `recordings` of the other copy. There, press the title of one, **Combine with another one**, the other one, and **Combine**. The new recording has the sound of both, what is missing between them in `gaps`, and one transcript. The two are in `trash`.

**Copy and paste in a browser.** This takes the real clipboard, so ask first, and empty it afterwards. Start Chrome with a profile of its own and `--remote-debugging-pipe`. `Input.dispatchKeyEvent` with the command `paste` pastes into a page. With `copy`, on a page that is nothing but a picture, it does the same as **Copy image**. For Safari's engine, a few lines of Swift show a `WKWebView`. It takes the action `paste:`, and its menu has the item `WKMenuItemIdentifierCopyImage`.

**Measure how light it is.** This shows the share of one processor core and the energy over 45 seconds. Wait until a recording has run for a minute, because it takes more until Java has warmed up:

```bash
top -l 2 -s 45 -pid "$(pgrep -f Glaud.app/Contents/MacOS/Glaud)" -stats command,cpu,power | tail -1
```

**Where your checks stop**

- The phone app uses the same code in `shared/src/commonMain`. If you change something there, say so in the pull request, so that the phone app is tested before merging.
- Work also goes on in `pre-release` on a PC. Fetch before you push, and never force a push. Both sides may edit [PLAN.md](PLAN.md).

**What already cost time**

- **Two apps called Glaud.** A search also found the one that `gradlew` had built, and somebody opened it instead of the one in Applications. The next build would have replaced it, also while it records. Builds now go into a folder that ends in `.noindex`, which searches leave out, and both scripts leave no app there. If you build or copy one for a test, delete it right after.
- A check only proves something if it can fail. Break the code once and see it fail. One check here kept passing because it looked at old results.
- While a second copy of Glaud runs with a folder of its own, opening Glaud can bring up that copy. Tell the person, and look for their recordings before you delete the folder.
- The window names the microphone that is chosen in macOS, also when a pretend one is used. Which one is really on, `mac.py` asks macOS before each recording and right after it begins.
- **Never let a virtual device go away during a recording.** Glaud then does what it should, and takes the Mac's real microphone.
- **A real microphone is never completely silent.** When one sends nothing but zeros for ten seconds, Glaud takes it for dead and opens it again, which costs a tenth of a second each time. In the pretend call that made the recording 3.4 seconds shorter than the clock. Nothing was lost, because it only happened while the microphone was silent. To avoid it, add a little noise to what the pretend one plays.
- **Two players at once** make a mixture of two sentences, and Glaud then writes nonsense. A whole pretend class had to be repeated because the player of a short try was still running. `mac.py` ends its players by itself. `pgrep -fl play` shows others.
- BlackHole passes on exactly what is played. The virtual device that Microsoft Teams installs adds a hiss at times, and the one of Zoom passes nothing on.
- To see what a power cut leaves, copy a whole disk image. A copy of the files has what macOS still keeps in its memory.
- The Mac locks itself after a few minutes without anybody. Recording goes on, but a test that needs the screen does not. `caffeinate -dimsu -t 3600` prevents that for an hour.
- `open` gives Glaud its own permissions. The program inside the app, `./gradlew :desktopApp:run` and the call recorder by itself use the permissions of whatever started them, which is you.
- Whatever is set with `launchctl setenv` ends up in every app that is opened meanwhile, also your own. `open --env` only reaches the one.
- jpackage signs again when it makes the installer, without the entitlements, and Gradle's copying takes away the right to run from the helper programs. `desktopApp/build.gradle.kts` puts both right.
- Glaud does its work on threads that Java does not know about, so nothing that is set for a Java thread reaches all of it. `ps -M` lists every thread with its priority.
- Many things can be tested without a sound: play into a virtual device such as BlackHole, or play while the Mac is muted.
- Gradle can bring back a broken result from its cache, even after `clean`. Add `--rerun` to the task.
- Early claims about how well things work turned out too good. Say what was measured, and on what.

## If nobody is at the Mac

Most steps above need a person. Without one, this comes closest. **Write "simulated" next to such a result, and leave the real step open**, because what is in the last column can still go wrong.

Leave these out. Nobody could undo the first three, and nobody is there to agree to the last one:

- **Do not reset a permission** with `tccutil`. Only a person can give it back, and the next class would be silent.
- **Do not put the Mac to sleep, restart it or log out.** Nobody would wake it up again.
- **Do not press Send** in a chat app, and save nothing in a calendar.
- **Do not record with the Mac's own microphone.**

[`scripts/drive/mac.py`](#testing-without-a-person) presses the buttons, and plays computer voices into a pretend microphone. Keep what was said, and when. Then you can count what is missing.

| Step | Do this instead | What stays open |
|---|---|---|
| [2](#2-record-with-the-microphone) | Play a lecture, and then the same one 34 dB quieter with echo and noise. The length is right, and so are the words. For a late answer, begin half a minute after **Record** | How a real voice sounds, and the questions that macOS asks |
| [3](#3-use-the-mac-for-other-things-meanwhile) | Record for half an hour with the window closed, while other programs calculate. The length has to match the clock. If `pmset -g batt` says that the Mac runs on its battery, measure that too | Low Power Mode, and the battery while it is plugged in |
| [4](#4-try-to-lose-a-recording), losing power | `scripts/check-mac.sh` does it, with a copy of a disk | What a disk does when it really loses power |
| 4, closing the lid | Freeze Glaud and its helpers for a minute with `kill -STOP`, then `kill -CONT`. It goes on with sound, and notes the gap | Sleep, which also switches the microphone off and on |
| 4, earbuds | Only with somebody who agrees, because Glaud then takes the Mac's own microphone: take away the pretend one during a recording | Bluetooth |
| 4, another device, and [9](#9-phone-pc-and-other-networks) | A second copy is the phone. It sends its recording to the installed app through the address of the Mac on its Wi-Fi, and then the two are combined. The firewall may only know the app in Applications | A real phone, and Wi-Fi |
| [5](#5-check-the-warnings) | Record silence for half a minute. Then press **Pause** and wait for three. `glaud.do("tray")` says what the icon shows, and `glaud.notifications()` what it would have shown. With `notifications=True`, macOS gets them for real, and [its log](#where-to-look) says what became of them | Whether anybody notices |
| [6](#6-record-calls) | [A pretend call](DEVELOPING.md#a-call-without-a-second-person) for half an hour, with two voices that answer each other, one on each side. Nothing is missing, and no answer comes before its question | Zoom and Google Meet themselves |
| [7](#7-transcripts-and-chat-apps) | Give what `buildSummaryPrompt` makes for a chat app to a model that does not know what was said. The answer has every note and picture in the right place, and only dates that were confirmed | What the real chat apps answer, and whether they ask before they add a date |
| [10](#10-record-a-real-class) | Play a class of an hour with several voices to two copies at once, with notes, pictures and taps on names meanwhile. Kill one of them, freeze it, and let it die before the end. Then combine the two | A real room |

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
| What happens to notifications | `/usr/bin/log stream --predicate 'process == "usernoted" OR process == "NotificationCenter"' \| grep app.glaud`. "Presenting … as none" means that they are switched off, "muted by DND" that a Focus hides them, and "Denying message" that macOS refuses [Java's way](PLAN.md#decisions) |
| Glaud and its helpers | `pgrep -fl -i glaud` |
| What keeps the Mac awake | `pmset -g assertions` |

**Try the call recorder by itself.** The first line it prints is `GLAUD`, the sample rate and the number of channels. After that comes sound, so only show the beginning. Here the terminal needs the permission, not Glaud:

```bash
sleep 5 | "$(find /Applications/Glaud.app -name glaud-capture)" system | head -c 20
```

## Results

All on a MacBook Air with M3, 16 GB and macOS 26.6.2. Write down what happened, also when it went well. Leave out anything personal.

### This version

1 and 2 January 2027, with [one recording out of two](DROPS.md). **Everything was simulated**, with made-up content and computer voices. They were played into a pretend microphone, and only once into the real one. Nobody spoke or listened, so the steps above stay open. What went wrong is fixed, and listed in [HANDOVER.md](HANDOVER.md#fixed-on-the-mac).

| What | Result |
|---|---|
| **Speaking** | 65 seconds of a lecture have the right speed and no crackles, and every word is right. 34 dB quieter, with echo and noise, Glaud says that the voice is very quiet, and 1.0% of the words are wrong |
| **The Mac's own microphone**, with the same lecture from the Mac's own speakers, once | 73.2 seconds went by and 73.2 are saved. The speed is right, there are no crackles, and one of 207 words is missing. The microphone was off again after **Stop** |
| **Answering late** | Half a minute of nothing, and then the voice. Glaud warns after 3 seconds, and is content again 0.4 seconds after the voice begins. Nothing of it is missing |
| **Refusing** | A copy that macOS does not let use the microphone records silence. The icon and the window warn after 3 seconds |
| **The buttons** in the window and in the menu of the icon, also with the window closed | 29.9 seconds saved of 30.0 |
| **Killed** | Recording again after 1.0 second, with 1.5 seconds missing |
| **Killed for good**, together with the program that starts it again | Opened 25 seconds later, it went on by itself and noted the gap. Opened 16 minutes later, the recording was finished and had its transcript, and **Continue recording** worked |
| **Losing power** | 2 to 5 seconds are missing, in six tries. Before, it was up to 23 seconds, and recordings of less than 20 seconds were lost completely, see [DROPS.md](DROPS.md) |
| **Force Quit** | Finished properly, and Glaud stays closed |
| **A restart of the Mac**, as macOS asks for it | Refused while it records, and the window says why. After **Stop**, Glaud closes |
| **The lid**, as 20 seconds in which Glaud was frozen | Goes on at the right speed and notes the gap, 0.2 seconds off at most. **The Mac did not really sleep** |
| **Earbuds**, as a pretend microphone that goes away | Goes on after 2.3 seconds with another one, and notes the gap |
| **The Mac locked itself** for 24 minutes, with the screen off | All recordings of that time have the right length |
| **Warnings** | The orange dot after 3 to 4 seconds of silence, and the notification after 22 to 24. After three minutes of a pause, "Recording is still paused". **Nobody would have seen the notifications**, because they were switched off for Glaud on this Mac until 2 January |
| **Notifications**, on 2 January, after they were allowed | macOS takes them: after 24 seconds of silence, and when Glaud is back after a crash, which took a second. A click opens the window. If the same warning comes again, it is shown again, and only the newest one stays. With Do Not Disturb on, macOS first hid them all. Since the owner has allowed Glaud there, **a warning is on the screen for five seconds**. Nobody was asked whether they noticed it |
| **Killed ten times** while it recorded, on 2 January: five times in peace, and five copies at once while every processor core was busy | Recording again after 0.8 to 1.7 seconds. macOS got the message about it all ten times, and also shows one that Glaud sends 0.03 seconds after its start |
| **A quiet voice with a tap on Record** in its first second, 41 dB quieter than usual | Every word of 22 seconds is right, also the first ones |
| **Combine two recordings** | With both running for a while, and with 31 seconds between them: no word is missing, the mark stayed, the gap and the note about it are in the right place, and both originals are in the bin. Where the first one broke off in the middle of a word, the transcript has a piece of nonsense |
| **A call of half an hour**, in Chrome, with the page made for that. Two voices answered each other 258 times, one of them through WebRTC and the muted speakers | Every turn is in the transcript, with 2.2% of the words wrong, and 99.5% of the words went to the right one of the two. The other side was 0.1 to 0.3 seconds late from beginning to end, so no answer comes before its question. The transcript was there two minutes after **Stop** |
| **The Mac's own sound** at the start of a meeting, 51 times, also with all processor cores busy or a language model at work | It was there within a second, except once. Then macOS said that all was well and sent nothing but silence. Glaud now starts to listen again after half a minute of that. In the app, it then heard a voice after 0.7 seconds |
| **Another device, while the Mac is away.** Glaud was closed on the Mac when a second copy, as the phone, wanted to hand over a recording | It waits and says so. The Mac got it by itself 14 minutes after it was back, because the other device tries every 15 minutes, or at once when somebody opens Glaud there. The text was back 10 seconds later. When the other copy was closed right after sending, it had the text as soon as it was opened again |
| **A whole class** of 51 minutes: a professor, and then a group of four with a date that was agreed, one that stayed open and a due date that was corrected. Three pictures, two notes, a mark and names came in meanwhile. Glaud crashed after 13 minutes, the lid was closed for 25 seconds after 21, and after 45 minutes the Mac died | The Mac has everything except 2.6 and 25.4 seconds, and the time after it died. 1.6% of its 7,896 words are wrong, most of them in those gaps. The pictures, notes and the mark are at most 0.6 seconds off. Opened again a quarter of an hour later, it said that everything up to then is saved, and finished the recording by itself. Its transcript was there 167 seconds later |
| **The phone as a safety net**, as a second copy in the same class, paired with the Mac over the address of its Wi-Fi | 51 minutes arrived after 0.3 seconds, and their text was back after 192. Combined, nothing is missing between the two. 1.3% of the 8,936 words are wrong, most of them because five seconds are [there twice on purpose](DROPS.md#how-it-puts-them-together) where one takes over from the other. Neither of the two came back from the phone |
| **Who was speaking** in that class | 93.5% of the words have the right name. The professor always does. Two of the four in the group have computer voices that sound alike, and became one. Two others kept a number, because the clicks on their names came a second after they had begun to talk. Then the one before still counts as well, and Glaud asks afterwards |
| **What a chat app gets** of it, answered by the AI assistant that ran these tests, before it saw the solution. No chat app was used | 20 of 20 facts: the meeting with its place, the corrected due date, the midterm, the day without a class, what will be in the exam and what will not, who does what, the numbers on the board, and both notes. Nothing that was only suggested was taken for agreed |
| **A quiet voice**, in 35 pieces that begin in the middle of a sentence, 41 dB quieter than close up | 2 of the first words are missing, and 0.9% of all. Before, it was 18 words, and 2.4% of all |
| **Closing the window** while it records, and using the menu of the icon meanwhile | Time, marks and the pause are right as soon as it is open again |
| **Recording while a summary is written** | The engine was gone 0.4 seconds after **Record**, and not there while it recorded. It came back 5 seconds after **Stop**, and the summary was finished a minute and a half later |
| **A folder with 60 terms**, 8 of which were said | The summary has those 8, and none of the other 52 |

### 27 December 2026

With [folders, notes and voices](FOLDERS.md). Everything with made-up content, computer voices, and silence as the microphone.

| What | Result |
|---|---|
| **Automatic checks** | `scripts/check.sh` and `scripts/check-mac.sh` pass. Of 288 tests, two did not run, because one needs Node and the other a sound file |
| **Buttons in the installed app**, pressed by a program | A folder with a professor and a group, a recording in it, a note, taps on names. The recording is called like the folder, the note is at the second where it was begun, and the transcript comes by itself, while a summary does not. A new name for the folder reached all its recordings, and a new name for a person all transcripts. After a voice was forgotten, Glaud asked again who that is |
| **Two classes** of 91 and 59 seconds with four voices, imported into the folder | 8 seconds for the text and the speakers of both. 0.8% and 1.7% of the words are wrong, and every sentence but one stray word went to the right person. After one tap for each name in the first class, the second had all four by itself |
| **Their summaries**, with Qwen3.5 9B | 46 seconds and about a minute. Who suggested what, the agreement and the task from the note are right, and the open meeting is not listed as agreed |
| **A lecture of 29 minutes** by one voice | One speaker, up close and from far away, 34 dB quieter with echo and noise. 1.4% and 2.4% of the words are wrong. Finding the speakers took 46 seconds, as long as before |
| **Older versions as the other device** | Two programs on this Mac, connected with each other: every recording, picture and transcript arrived in every combination |
| **Recording with the window closed**, of silence | 1.9% of one core, as before |

### 26 December 2026

With everything that was fixed on the PC and the phone, before there were folders.

| What | Result |
|---|---|
| **Automatic checks** | `scripts/check.sh` and `scripts/check-mac.sh` pass. Of 236 tests, two did not run, because one needs Node and the other a sound file |
| **Recording with the window closed** | 3.5% of one core after the first minute, as a class and as a meeting, nearly all of it on the efficient cores, and 4 milliwatts. With silence instead of the microphone, as on the PC, it was 1.9%, and the PC took 0.8%. Three recordings at once for three and a half minutes were complete, two of them with the microphone, which still worked after the update without a question. Nobody spoke |
| **The text of an hour** | In the installed app, 2 minutes and 13 seconds with 2.0 cores. It used to take 3 minutes with four threads |
| **The speakers of that hour** | 1 minute and 36 seconds more, also with 2.0 cores. It used to take 9 minutes |
| **The Mac meanwhile** | Stayed usable and cool enough, see [PLAN.md](PLAN.md#light-in-the-background) |
| **Words** | Computer voices only, so real ones will be worse. 65 s: 1.0% wrong up close, and 2.4% from far away. 13 minutes from far away: 1.6%. 29 minutes of an old lecture, 34 dB quieter, with echo and noise: 2.4%. An hour, made of the same 65 seconds 55 times: 0.4%, with nothing missing |
| **Speakers** | One in each of these lectures, as it should be. In a made-up talk between two voices, both were found, and 96% of the words went to the right one. With four voices, two women who sound alike became one person, and 85% of the words went to the right one, up close and from far away |
| **Names and terms** | With a list of 29, 26 of 35 names and terms were right instead of 14, and 3.1% of all words were wrong instead of 5.8%. Computer voices, three minutes of difficult sentences. Nothing was made up, and nothing got lost. Looking for them took 12.7 seconds more, after 9.9 for the usual transcript. In the installed app, a program typed the name and the list and pressed **Transcribe again**: twelve corrections, and no other word changed. A second recording with the same name got the list by itself |
| **The window** | Closed during a recording and opened again: the time goes on and is right. While it is closed and no sound comes in, the icon in the menu bar says so and has an orange dot. That was read from inside the app, **nobody has looked at it**. The level has not been checked |
| **Pictures** | Dropped on the window while it recorded: a HEIC photo, a JPEG, two screenshots and a formula without a background. All went to the right second, the formula is on white, no place or other hidden data is left, and the same ones again were recognized. |
| **Pasting pictures** | With the real clipboard. As files, a HEIC photo, a screenshot, and three at once went to the right second of a lecture from the day before. Without a file, a picture goes to the current moment of a running recording, within a second: a screenshot, and photos and formulas copied in Chrome and in Safari's engine, also out of web apps. Formulas without a background are on white. Cells of a spreadsheet and plain text are not taken for pictures. What Firefox copies was only imitated |
| **Text and files for chat apps** | Copied in the installed app, and pasted into a page made for that, in Chrome 159 and in Safari's engine. The text of three hours, 189,000 characters, arrived whole. So did ten files at once, 8 out of 8 times, and five with 56 MB of sound, 3 out of 3 times. All of it is still there after Glaud has been closed. **Not tried in Safari itself, or in the chat apps** |

### Earlier versions

From 25 December 2026. The automatic checks repeat a few of these, such as killing Glaud and asking it to quit. The rest has not been tried again.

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
| **Interrupted transcripts** | A recording comes first, and the transcript goes on afterwards. Killed halfway, it continued where it was and came out the same |
| **45 photos at once** | Dropped onto a class of nearly three hours. All were in their places after 4 s, and ready for a chat app after another second, nine to a sheet. 120 photos filled 4 GB of memory at first, and now half a gigabyte |
| **Importing** | M4A, MP3, FLAC, MP4 and MOV work |
| **Updates** | After `scripts/install-mac.sh` had replaced the version in Applications, the microphone and the Mac's sound still worked without a question. When something goes wrong halfway, the old version stays in place |
| **Installer** for other Macs | Contains the tested app. Nobody has installed it by hand yet |
| **Icon in the menu bar** | There, to the right of the notch, with 13 icons in the menu bar |
| **Menus** | **Settings** and **Window**, **Close** work while recording. Nobody has pressed the shortcut keys yet |
| **Summaries** | With Qwen3.5 9B, a real biology lecture of 49 minutes took about 3 minutes when nothing else was running, and the summary has 17 to 18 of the 20 points on a checklist. The engine takes 5.9 GB, and macOS stayed at the green level. In the installed app, a made-up lecture of 45 minutes took 1 minute and 45 seconds. Meanwhile a third of the memory stayed free, after 73% before, and it used about 2% of the battery. **It does get in the way of a game:** while one was running, reading a lecture of 45 minutes alone took over 2 minutes, and only 17% of the memory was free. A recording that starts stops the model within 0.1 seconds, and nothing is left behind |
