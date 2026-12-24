# Finishing Glaud on a Mac

**Glaud has now run on a Mac, but not yet in a real class or call.** This page has everything that is left to do there, in the order to do it. Tick things off as you go, and write what you find under [Results](#results).

What could be checked on a Windows PC:

- The app and its tests are mostly the same code on both, and the tests pass on Windows.
- The program that records calls compiles for Apple chips.
- The packaged llama.cpp and speech libraries are complete, signed and made for Apple chips.
- `scripts/check-mac.sh` ran from start to end, with stand-ins for the Mac's own commands.

None of this proves that it works on a Mac.

**Working with an AI assistant?** Paste this to start it:

```text
Take over the Mac side of Glaud, a recorder app for classes and meetings. Nobody has run it on a Mac yet.

1. Clone the mac-testing branch of https://github.com/Hebleh/Glaud into ~/glaud-code. Not into ~/Glaud, because the app keeps its recordings there.
2. Read AGENTS.md and all of docs/MAC.md, starting with "Taking over as an AI assistant".
3. Work through docs/MAC.md. Fix the microphone permission first (step 2), then run the automatic checks (step 3).

How I want you to work:
- Losing a recording, during a class or afterwards, is not acceptable. Recording and the raw transcript come before everything else.
- First do everything you can without me. Then tell me in one go what you need me for: permissions, speaking, calls, AirPods, closing the lid.
- Leave decisions for me until the rest is done. Say plainly what you tested and what you did not.
- Commit to mac-testing and push as you go. When you are done, open a pull request into pre-release, but do not merge it.
- The repository is public. Keep recordings, transcripts and my email address out of it.
- Do not build or install the phone app on the Mac. The phone and Windows are looked after on my PC.
```

| Step | What | Who |
|---|---|---|
| [1](#1-set-up) | Set up | You or an AI assistant |
| [2](#2-let-glaud-use-the-microphone) | **Fix a known bug: Glaud may not use the microphone** | You or an AI assistant |
| [3](#3-run-the-automatic-checks) | Run the automatic checks | You or an AI assistant |
| [4](#4-install-it) | Install it | You |
| [5](#5-record-with-the-microphone) | Record with the microphone | You |
| [6](#6-use-the-mac-for-other-things-meanwhile) | Use the Mac for other things meanwhile | You |
| [7](#7-try-to-lose-a-recording) | Try to lose a recording | You |
| [8](#8-check-the-warnings) | Check the warnings | You |
| [9](#9-record-calls) | Record calls | You |
| [10](#10-transcripts-and-chat-apps) | Transcripts and chat apps | You |
| [11](#11-summaries-on-the-mac) | Summaries on the Mac | You or an AI assistant |
| [12](#12-phone-pc-and-other-networks) | Phone, PC and other networks | You |
| [13](#13-record-a-real-class) | Record a real class | You |
| [14](#14-close-the-known-gaps) | Close the known gaps | You or an AI assistant |
| [15](#15-finish-up) | Finish up | You or an AI assistant |

## Before you start

- **Steps 2 to 7 matter most.** Losing a recording is the one thing that must not happen. If something fails there, fix it before you go on. If you have little time, steps 1 to 5 show whether the app works at all.
- **When you test recording, open Glaud from Applications.** macOS gives permissions to whatever started the app. When it is started from a terminal, it uses the terminal's permissions, so the test says nothing.
- **Quit Glaud before you install a new build**, and never do it while it records.
- **Do not install the phone app from the Mac.** A phone only accepts updates from the computer that installed Glaud first. Removing the app to get around that deletes its recordings.
- **Never commit recordings or transcripts.** This repository is public.

## 1. Set up

You need a Mac with an Apple chip and macOS 14.6 or later. The models alone take 8.4 GB. You do not need the Android SDK.

- [ ] Install Apple's command line tools:

  ```bash
  xcode-select --install
  ```

- [ ] Install a JDK, version 17 or later, such as [Temurin](https://adoptium.net) for Apple chips (aarch64). Gradle downloads the version that the app itself needs.
- [ ] Install Rust, then open a new terminal window:

  ```bash
  curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh
  ```

- [ ] Get this branch. Do not put it in `~/Glaud`, because that is where the app keeps its recordings:

  ```bash
  git clone -b mac-testing https://github.com/Hebleh/Glaud.git ~/glaud-code
  cd ~/glaud-code
  ```

- [ ] Keep your email address out of the public history. GitHub shows a private one to use instead under **Settings**, **Emails**:

  ```bash
  git config user.email "the address from that page"
  ```

- [ ] The first build downloads everything it needs, so it takes a while. To push your changes later, sign in with `gh auth login` ([GitHub CLI](https://cli.github.com)) or GitHub Desktop.

## 2. Let Glaud use the microphone

**As it is, the packaged app will most likely never get any sound.** The tool that builds it signs it with Apple's *hardened runtime*. macOS then refuses the microphone, [usually without asking anyone](https://developer.apple.com/forums/thread/741303), unless the signature says that the app needs it. Ours does not say so. This was found by reading the build tool's code, so confirm it first.

- [ ] Build the app and look at what its signature allows. `com.apple.security.device.audio-input` should be missing:

  ```bash
  ./gradlew :desktopApp:createDistributable
  codesign -d --entitlements - desktopApp/build/compose/binaries/main/app/Glaud.app
  ```

- [ ] Create `desktopApp/mac.entitlements`. The first three are the build tool's own defaults, which Java needs:

  ```xml
  <?xml version="1.0" encoding="UTF-8"?>
  <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
  <plist version="1.0">
  <dict>
      <key>com.apple.security.cs.allow-jit</key>
      <true/>
      <key>com.apple.security.cs.allow-unsigned-executable-memory</key>
      <true/>
      <key>com.apple.security.cs.disable-library-validation</key>
      <true/>
      <key>com.apple.security.device.audio-input</key>
      <true/>
  </dict>
  </plist>
  ```

- [ ] Use it in `desktopApp/build.gradle.kts`, inside `macOS { }`:

  ```kotlin
  entitlementsFile.set(project.file("mac.entitlements"))
  runtimeEntitlementsFile.set(project.file("mac.entitlements"))
  ```

- [ ] Build again, run the `codesign` command again, and check that the entry is there now. Commit. Gradle accepts these lines on Windows, but nobody has signed an app with them yet.

It is not known whether recording a call needs an entry of its own. Step 9 shows that.

## 3. Run the automatic checks

- [ ] Quit Glaud if it is open, then run:

  ```bash
  scripts/check-mac.sh
  ```

It runs the tests, builds the app, and has it record while it is killed, asked to quit and opened twice. It records silence into a folder of its own, so it touches neither your microphone nor your recordings. macOS may ask whether the terminal may record this Mac's sound and control Glaud. Allow both.

The script has never run on a real Mac, so when a check fails, first make sure that the check itself is right.

| What fails | Where to look |
|---|---|
| tests pass | The reports in `*/build/reports/tests` |
| may ask for the microphone | Step 2 |
| the summary engine runs | `localModels/llama/build.gradle.kts`, which picks the files from the official llama.cpp build |
| this Mac's sound can be captured | `native/capture`. Run the helper by hand to see its message, see [Where to look](#where-to-look). It needs speakers or headphones |
| continues a recording that was cut off | `recover` in `DesktopApp.kt`. If Glaud opened with your own recordings instead, it did not get the settings from `launchctl setenv` |
| starts again after being killed | `guardAgainstCrashes` in `DesktopAudio.kt`, and `guard` in `native/capture/src/main.rs` |
| does not quit while recording | `setQuitHandler` in `Main.kt` |
| opening it twice leaves only one | The lock file in `Main.kt` |
| closes when it has to, finishes the recording first | The shutdown hook in `Main.kt` |
| is not slowed down while hidden | `keepFullSpeedWhileHidden` in `Main.kt` |

- [ ] Look at the pictures of each screen in `desktopApp/build/screens`. Do they look right?

## 4. Install it

- [ ] Build the installer, open it and drag Glaud to Applications:

  ```bash
  ./gradlew :desktopApp:packageDmg
  open desktopApp/build/compose/binaries/main/dmg/*.dmg
  ```

- [ ] Open Glaud from Applications, go to **Settings** and download the speech model (704 MB).
- [ ] Look around: sharp text, light and dark mode, a small window, and Cmd+C and Cmd+V in text fields.

**Permissions.** macOS asks for the microphone at the first recording, for the Mac's own sound at the first meeting, and perhaps for the local network when you connect a phone. It ties each answer to the exact build, so it may ask again after an update. A switch in System Settings can also look on while it belongs to an older build. If in doubt, quit Glaud, reset the answers and try again:

```bash
tccutil reset Microphone app.glaud
tccutil reset AudioCapture app.glaud
```

If the second name is not accepted, remove Glaud by hand under **System Settings**, **Privacy & Security**, **Screen & System Audio Recording**.

**Sharing the file.** Somebody else's Mac will refuse to open it, because it is not signed by a registered developer. After copying it to Applications, they run `xattr -dr com.apple.quarantine /Applications/Glaud.app` once.

## 5. Record with the microphone

- [ ] **First recording.** Choose **Class**, press **Record** and speak. macOS asks for the microphone, and the level bar moves once you allow it.
- [ ] **Does the sound start by itself after you allow it**, without stopping the recording? Listen to it from the beginning. If it stays silent, that is a serious bug: someone would answer the question at the start of a class and still record nothing. `MicrophoneSource` in `DesktopAudio.kt` could then open the microphone again while it only delivers zeros.
- [ ] **Play it back.** Your voice has the right speed and pitch, without crackling. Java converts the microphone's rate itself, and nobody has heard the result.
- [ ] **Length.** Record for five minutes by the clock. Glaud shows the same length.
- [ ] **Refuse the permission.** Reset it as above, record and choose **Don't Allow**. After about 24 seconds Glaud says that no sound is coming in. Then turn it on in System Settings. macOS may want to quit and reopen Glaud, which is refused until you press Stop.
- [ ] **A quiet, distant voice.** Play a lecture on your phone at the far end of a room, quietly. Glaud says that the voice is very quiet, and the transcript is still mostly right.
- [ ] **Buttons.** Mark, Pause, Resume and Stop work in the window and in the menu of the icon in the menu bar.

## 6. Use the Mac for other things meanwhile

macOS slows down apps whose window is hidden, which it calls App Nap. This branch tells it not to, but only a Mac can show whether that works.

- [ ] **Close the window** with the red button while it records. The icon in the menu bar has a red dot. Clicking Glaud in the Dock brings the window back, and the recording has gone on.
- [ ] **The icon is visible.** On a MacBook, macOS hides icons that do not fit next to the notch. Check it with as many icons as you usually have, in light and dark mode.
- [ ] **App Nap.** Ten minutes after closing the window, open Activity Monitor, **Energy**. The column **App Nap** says No for Glaud.
- [ ] **Half an hour of normal use** on battery, with the window closed: browse, watch videos, switch between full-screen apps. Afterwards the length matches the clock, and the recording does not say "Could not be recorded".
- [ ] **Screen off and locked** for 15 minutes. It keeps recording, and the Mac does not fall asleep.
- [ ] **Low Power Mode** on, for ten minutes.
- [ ] **A busy Mac.** Run `./gradlew jvmTest --rerun-tasks` while it records.
- [ ] **Battery.** Write down how much an hour of recording takes.

If macOS slows Glaud down anyway, the recording has holes or ends up too short. The stronger fix is to tell macOS from inside the app that it is busy, with `beginActivityWithOptions` of `NSProcessInfo`. `caffeinate` does not help, because it only speaks for itself.

## 7. Try to lose a recording

After each of these, everything up to that moment must be there. If a stretch is missing, the recording says "Could not be recorded" with the times.

- [ ] **Kill it** while it records, with the command below. It starts again within a few seconds (1.8 on Windows), goes on with the same recording and shows a notification. Write down whether it jumps in front of what you are doing.

  ```bash
  pkill -9 -f Glaud.app/Contents/MacOS/Glaud
  ```

- [ ] **Force Quit** it with Option, Command and Esc. The same happens.
- [ ] **Cmd+Q, and Quit in the Dock.** Glaud refuses, opens its window and says "Still recording. Press Stop before you quit Glaud."
- [ ] **Restart the Mac** while it records. macOS says that Glaud interrupted the restart. After you press Stop, the restart works.
- [ ] **Lose power**, by holding down the power button. When you open Glaud within 15 minutes, it goes on by itself. Later, it says that a recording was cut short and lets you continue it.
- [ ] **Close the lid** for a minute. The recording goes on by itself afterwards, with sound, and notes the gap. Nothing can be recorded while the lid is closed.
- [ ] **Close the lid with an external screen and power connected.** The Mac stays awake, but [Apple turns off a MacBook's own microphone](https://support.apple.com/guide/security/hardware-microphone-disconnect-secbbd20b00b/web). Glaud has to warn that no sound is coming in.
- [ ] **Put AirPods away.** Start while they are connected, then put them in their case. Glaud goes on with the Mac's own microphone within a few seconds.
- [ ] **Connect AirPods later.** Start without them, then connect them. Glaud should stay with the Mac's own microphone. Listen to make sure.
- [ ] **Unplug a USB microphone or headset** while it records, if you have one.
- [ ] **Share the microphone.** Use dictation, Siri, Voice Memos and FaceTime while it records. Unlike on Android, both should get sound.
- [ ] **Fill the disk.** This uses a small disk inside a file, so that your own stays free. Quit Glaud, then open it with its recordings on that disk:

  ```bash
  hdiutil create -size 60m -fs HFS+ -volname GlaudSmall /tmp/small.dmg && hdiutil attach /tmp/small.dmg
  launchctl setenv JAVA_TOOL_OPTIONS "-Dglaud.home=/Volumes/GlaudSmall/Glaud"
  open /Applications/Glaud.app
  ```

  Start a recording, which already warns that the storage is almost full. Then fill the disk. Everything up to then is saved:

  ```bash
  dd if=/dev/zero of=/Volumes/GlaudSmall/fill bs=1m
  ```

  Make room again, and the recording goes on:

  ```bash
  rm /Volumes/GlaudSmall/fill
  ```

  Afterwards quit Glaud, and put everything back. Without this, Glaud keeps looking for its recordings on the small disk:

  ```bash
  launchctl unsetenv JAVA_TOOL_OPTIONS
  hdiutil detach /Volumes/GlaudSmall && rm /tmp/small.dmg
  ```

## 8. Check the warnings

Nobody looks at the window during a class. Glaud therefore also puts an orange dot on its icon in the menu bar and sends a notification.

- [ ] **Notifications appear at all.** Java still uses an old part of macOS for them, and it is not known whether current versions show them. macOS may first ask whether Glaud may send any.
- [ ] **No sound.** Turn the input volume down to zero under **System Settings**, **Sound**, **Input**, or unplug the microphone, and close the window. The orange dot and the notification come after about 24 seconds.
- [ ] **Paused.** After three minutes, Glaud reminds you that nothing is being recorded.
- [ ] **A Focus, or sharing the screen** in a call, hides notifications. Check that the orange dot is still there.

If notifications do not appear, send them with `osascript -e 'display notification "text" with title "Glaud"'` on a Mac. They go through `tray.sendNotification` in `Main.kt`.

## 9. Record calls

Meetings also record what the Mac plays, and classes do not. The switch **Include this computer's sound, for calls and online classes** is on the first screen, separately for each type.

- [ ] **Without a call first.** Put on headphones, record a **Meeting**, and run the command below. macOS asks whether Glaud may record the Mac's sound. The card then says "This computer's sound is recorded too." When you play the recording, you hear the sentence, although the microphone could not.

  ```bash
  say "This is the other side of the call"
  ```

- [ ] **Does the sound start by itself after you allow it**, or only with the next recording?
- [ ] **Refuse the permission.** After a minute, Glaud says once that it only hears the microphone so far.
- [ ] **Zoom**, with a [test meeting](https://zoom.us/test) and then a real one. If you are alone, join from your phone in another room. Try it with each of these. You hear both sides, nothing is missing, and answers do not come before their questions.
  - [ ] The Mac's own speakers
  - [ ] AirPods
  - [ ] A USB headset, if you have one. Before this branch, Glaud recorded the headset's microphone instead of the other side
- [ ] **Google Meet**, in the browser you usually use.
- [ ] **Connect or remove AirPods during a call.** The other side is back in the recording after about a second.
- [ ] **An hour-long call.** At the end, both sides still match.
- [ ] **Volume at zero.** Is the other side still recorded? Write down the answer.
- [ ] **Another speaker in Zoom.** Glaud records the speaker that is chosen in macOS. If Zoom's own settings use another one, the other side is missing, and the card should say "No sound from this computer yet." Leave Zoom at "Same as System".
- [ ] **A class with the switch off.** Play a video while it records. It is not in the recording, apart from what the microphone hears.

The code is in `native/capture`, and in `ComputerAudio` and `MixedSource` in `DesktopAudio.kt`.

## 10. Transcripts and chat apps

- [ ] **Transcribe** what you recorded so far. Note the length of each recording and the time it took. A 49-minute lecture took 16 minutes on the PC. A MacBook Air has no fan, so long work may get slower.
- [ ] **A text to compare with, without anyone speaking.** Save a page of text as `text.txt`, make a recording of it with the command below, and choose **Import audio**.

  ```bash
  say -f text.txt --data-format=LEI16@16000 -o ~/Desktop/test.wav
  ```

- [ ] **Record while it transcribes.** Transcribing pauses at once, and goes on after you stop.
- [ ] **Summarize in Gemini, ChatGPT or Claude.** The browser opens, and Cmd+V pastes the instructions with the whole transcript.
- [ ] **Copy as one file.** Cmd+V attaches the file in the chat, in Safari and in Chrome. It is not known whether they accept files that Java puts on the clipboard. If not, show the file in the Finder with `open -R`, so that it can be dragged. See `copyFiles` in `DesktopApp.kt`.
- [ ] **Send audio**, in the same way.
- [ ] **Export notes** saves a file.
- [ ] **Import a voice memo** (M4A). This will most likely fail, see [step 14](#14-close-the-known-gaps).
- [ ] **Name a voice**, record it again, and see whether Glaud recognizes it.
- [ ] **Everything else** is the same code as on Windows: questions across recordings, renaming, continuing a recording, and the bin. One quick look is enough.

## 11. Summaries on the Mac

This is a convenience, because the chat apps can summarize too. Do not spend long here.

- [ ] **Download the model** in the settings (7.7 GB) and summarize a class. Write down the time. Nothing has been measured on a Mac, and five minutes for a 50-minute class is only an estimate.
- [ ] **Memory.** The model takes 9.7 GB, which is a lot for a Mac with 16. Summarize with your usual apps open, and watch **Memory Pressure** in Activity Monitor. If it turns red or the Mac gets slow, switch Macs like this to the smaller Ternary Bonsai 9B, which takes 3.7 GB. The choice is made by `forComputer` in `LocalModel.kt`, and [localModels](../localModels/README.md) has the results of both.
- [ ] **Start a recording while it summarizes.** The model stops at once: `pgrep llama-server` prints nothing.
- [ ] **Quit while it summarizes.** `pgrep llama-server` prints nothing either.
- [ ] **Your own models**, if LM Studio or Ollama runs on the Mac: **Find on this computer** lists them.

If the model does not start, run the engine by hand to see why:

```bash
"$(find /Applications/Glaud.app -name llama-server)" -m ~/Glaud/models/summary/ternary-bonsai-2.5-27b.gguf -c 16384 --port 8123
```

## 12. Phone, PC and other networks

**Phone to Mac**

- [ ] On the Mac, turn on **Transcribe and summarize recordings from my other devices**. macOS may ask about the local network, and its firewall about incoming connections. Allow both.
- [ ] **Does the window freeze for some seconds** when you do that or open the settings? On some Macs, asking for the computer's own name takes five seconds. See `InetAddress.getLocalHost()` in `SyncServer.kt`. `scutil --get ComputerName` is quick, and gives a nicer name.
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

## 13. Record a real class

- [ ] Let it record for a whole night first. In the morning the length matches the clock, and the memory that Glaud uses in Activity Monitor has not kept growing.
- [ ] Record a whole class on battery, with the Mac in front of you and used as always. Let the phone record too, as a safety net. This step is done when nothing is missing on the Mac, and the transcript is good enough to study from.

Ask before you record. Laws and school rules vary.

## 14. Close the known gaps

These are known without testing. The most useful come first.

- [ ] **Import M4A and MP3 files.** Glaud needs ffmpeg for them. Even with ffmpeg from Homebrew it will most likely say that ffmpeg is missing, because apps that are not started from a terminal do not look in `/opt/homebrew/bin`. Every Mac can already convert these files, so try this before ffmpeg in `importAudioFile` in `DesktopAudio.kt`:

  ```bash
  afconvert -f WAVE -d LEI16@16000 -c 1 --mix memo.m4a memo.wav
  ```

- [ ] **Say which microphone is used.** macOS switches to AirPods when they connect, and Glaud uses what macOS uses when the recording starts. For a call that is right. For a class, the Mac's own microphones are probably better. Show the name on the card, and consider always using the built-in ones for classes, as the phone already does.
- [ ] **Keep permissions after an update.** macOS forgets them because each build is signed differently. For your own Mac, a certificate that you make yourself in Keychain Access (**Certificate Assistant**, type **Code Signing**) should be enough. Sign the finished app with it, using the same entitlements as in step 2. For other people's Macs you need the Apple Developer Program, which costs money every year.
- [ ] **Do not jump to the front after a crash.** If Glaud does that in step 7, start it with `open -n -g` in `guardAgainstCrashes`.
- [ ] **Usual Mac shortcuts.** Cmd+W should close the window, and Cmd+comma should open the settings.
- [ ] **Go back to a released cpal.** This branch builds the call recorder with a development version of that library, pinned to one commit, because the released one has the USB headset bug. After the next release, use it for both systems and delete `native/capture/macos`.
- [ ] **Test on GitHub's Macs.** A workflow that tests every change and builds the Mac app is ready, but not on GitHub yet. The owner of the repository has to push it from the PC. After that, let it run `scripts/check-mac.sh` too.

## 15. Finish up

- [ ] Fill in the [results](#results), including what failed.
- [ ] Update the status and the known limits in [PLAN.md](PLAN.md), the note about the pre-release in the [README](../README.md), and the speeds in [localModels](../localModels/README.md).
- [ ] Take out of this page what is done. Delete it when nothing is left.
- [ ] Bring in what changed on `pre-release` in the meantime, then run `scripts/check-mac.sh` once more. It includes all the tests:

  ```bash
  git fetch origin && git merge origin/pre-release
  ```

- [ ] Push, and open a pull request into `pre-release`:

  ```bash
  git push origin mac-testing
  gh pr create --base pre-release
  ```

## Taking over as an AI assistant

You take over from an assistant on a Windows PC, which could do everything except what needs a Mac. Read [AGENTS.md](../AGENTS.md) for the rules, then this page to the end.

**What matters to the owner, in this order**

1. A class is never lost, although the Mac is used for other things at the same time. The professor is often far away and quiet.
2. The transcript, and handing it to Gemini, ChatGPT or Claude with one paste or as one file. Most summaries will be made that way.
3. Both sides of a Zoom or Meet call, without a bot in the meeting.
4. Local summaries, and sending recordings to other devices. The local models are a separate job with [their own handover](../localModels/README.md), so only do step 11 here.

**What you can do alone**

Steps 1 to 3, then from step 14 the M4A import and the Mac shortcuts, and the computer's name from step 12. Then build the installer. Ask before you install software, and leave signing in and macOS's own questions to the person.

**What needs the person**

Prepare everything, then ask for one sitting at a time instead of interrupting for every step. macOS asks for its permissions again after each new build, so finish your changes first.

1. Steps 4, 5, 7 and 8: permissions, speaking, AirPods and closing the lid.
2. Step 9: calls, with headphones and a second device.
3. Step 12: the phone and the PC.
4. Steps 6, 10, 11 and 13 happen while they use the Mac as usual. Tell them what to watch for, and check the files afterwards.

**Record without anyone clicking**

Once the person has allowed the microphone and the Mac's sound, and has downloaded the speech model, you can test recording, calls and transcripts by yourself. This uses the real microphone, so tell them each time before you start.

**First make sure that Glaud is not running.** The commands below would end a real recording. This must print nothing:

```bash
pgrep -f Glaud.app/Contents/MacOS/Glaud
```

Glaud goes on with a recording that was cut off. So it starts recording by itself when it finds something that looks like one. Starting, ending and transcribing this way each worked on Windows, but this exact block has never run. Use it in the folder with the code:

```bash
T=$(mktemp -d); ID=20260101-120000-test; mkdir -p "$T/recordings/$ID"
cp -cR ~/Glaud/models "$T/models"
sed -n '/^base64 --decode/,/^END/p' scripts/check-mac.sh | sed '1d;$d' | base64 --decode > "$T/recordings/$ID/audio.opus"
echo "{\"id\": \"$ID\", \"title\": \"Test\", \"kind\": \"Meeting\", \"createdAtMs\": 0}" > "$T/recordings/$ID/recording.json"
echo "$ID" > "$T/active"
launchctl setenv JAVA_TOOL_OPTIONS "-Dglaud.home=$T"

open /Applications/Glaud.app # records right away
sleep 10; say "Photosynthesis takes place in the chloroplast"; sleep 3
pkill -TERM -f Glaud.app/Contents/MacOS/Glaud; sleep 5 # ends the recording properly

open /Applications/Glaud.app # transcribes it by itself
```

After a while, `transcript.json` in `$T/recordings/$ID` contains the sentence. `recording.json` next to it has the length and the gaps. A meeting records the Mac's sound too, and `"kind": "Class"` leaves it out. While headphones are connected, the sentence can only have come from the Mac's sound. Then put everything back:

```bash
pkill -TERM -f Glaud.app/Contents/MacOS/Glaud; launchctl unsetenv JAVA_TOOL_OPTIONS; rm -r "$T"
```

**Where your checks stop**

- The phone app uses the same code in `shared/src/commonMain`, and is only built on the PC. If you change something there, say so in the pull request, so that the phone app is built and tested before merging.
- The PC works on `pre-release`. Fetch before you push, and never force a push. Both sides may edit [PLAN.md](PLAN.md).

**What already cost time**

- A check only proves something if it can fail. Break the code once and see it fail. One check here kept passing because it looked at old results.
- `open` gives Glaud its own permissions. The program inside the app, `./gradlew :desktopApp:run` and the call recorder by itself use the permissions of whatever started them, which is you.
- Gradle can bring back a broken result from its cache, even after `clean`. Add `--rerun` to the task.
- Early claims about how well things work turned out too good. Say what was measured, and on what.

## What this branch already changes

All of this compiles or passes its tests on Windows. None of it has run on a Mac.

| Change | Why | Where | Confirmed by |
|---|---|---|---|
| Records the right thing with USB headsets | The library opened the headset's microphone instead of the call | `native/capture/macos`, `main.rs` | Step 9 |
| Refuses to quit while recording | Cmd+Q would have ended the recording without asking | `Main.kt`, `refuseToQuit` in `DesktopApp.kt` | Step 7 |
| Asks macOS not to slow it down | App Nap can delay an app by seconds | `keepFullSpeedWhileHidden` in `Main.kt` | Step 6 |
| Opens again after a crash with `open -n` | macOS can refuse to open an app that has only just died | `guardAgainstCrashes` in `DesktopAudio.kt` | Steps 3 and 7 |

## Where to look

| What | Where |
|---|---|
| Everything Glaud saves | `~/Glaud`, or `~/Glaud recordings` if the source code is in `~/Glaud` |
| Whether it is recording right now | `audio.opus` in the newest folder of `recordings` there grows every second |
| Length and gaps of a recording | `durationMs` and `gaps` in `recordings/<name>/recording.json` there |
| Errors of the window | `errors.txt` there |
| Why it does not even start | Run `/Applications/Glaud.app/Contents/MacOS/Glaud` in a terminal and read what it prints |
| Crashes | The Console app, **Crash Reports** |
| Why macOS refuses something | `log stream --predicate 'process == "tccd"' \| grep -i glaud`, then try again in Glaud |
| Glaud and its helpers | `pgrep -fl -i glaud` |
| What keeps the Mac awake | `pmset -g assertions` |

**Try the call recorder by itself.** The first line it prints is `GLAUD`, the sample rate and the number of channels. After that comes sound, so only show the beginning. Here the terminal needs the permission, not Glaud:

```bash
sleep 5 | "$(find /Applications/Glaud.app -name glaud-capture)" system | head -c 20
```

**Use another folder and no microphone**, to try something without touching your recordings. Quit Glaud first. The last line makes sure that it uses the usual folder the next time:

```bash
launchctl setenv JAVA_TOOL_OPTIONS "-Dglaud.home=/tmp/glaud-test -Dglaud.fakeMicrophone=1"
open /Applications/Glaud.app
launchctl unsetenv JAVA_TOOL_OPTIONS
```

## Results

Write down what happened, also when it went well. Leave out anything personal.

| Date | Step | Mac and macOS | Result |
|---|---|---|---|
| 2026-12-25 | 2 | M3, 16 GB, macOS 26.6.2 | The microphone entry was missing from the signature, as expected. With `mac.entitlements` macOS asks, and the microphone works. |
| 2026-12-25 | 3 | M3, 16 GB, macOS 26.6.2 | All 21 checks pass. Two failed at first, because packaging had taken away the right to run from `glaud-capture` and `llama-server`. |
| 2026-12-25 | 5 | M3, 16 GB, macOS 26.6.2 | Asked for the microphone and, 4 seconds later, for the Mac's sound. Sound was there from the first moment. **Not tried:** answering late or refusing, and listening to a recording. |
| 2026-12-25 | 5 | M3, 16 GB, macOS 26.6.2 | 233 s by the clock, 233.9 s saved. |
| 2026-12-25 | 6 | M3, 16 GB, macOS 26.6.2 | Went on recording with the window closed. Longer runs are not done yet. |
| 2026-12-25 | 7 | M3, 16 GB, macOS 26.6.2 | Killed with `kill -9`, with the real microphone: saving sound again after 1.9 s, 1.3 s noted as missing. Finder stayed in front and no window opened. |
| 2026-12-25 | 7 | M3, 16 GB, macOS 26.6.2 | **Quit** in the menu is refused while recording, and the window says why. |
| 2026-12-25 | 9 | M3, 16 GB, macOS 26.6.2 | A sentence played by the Mac is in the recording, also **with the volume at zero and muted**. No call has been tried. |
| 2026-12-25 | 10 | M3, 16 GB, macOS 26.6.2 | Speech model on a synthetic lecture of 65 s: 1.0% of the words wrong up close and 2.9% from far away, 18 and 31 times faster than real time. |
| 2026-12-25 | 14 | M3, 16 GB, macOS 26.6.2 | M4A, MP3, FLAC, MP4 and MOV convert with `afconvert`. Without `--mix` it drops one side of some stereo files. |
| 2026-12-25 | 14 | M3, 16 GB, macOS 26.6.2 | Signed with a certificate made on this Mac, the app kept its permissions after a new build. |
| 2026-12-25 | 14 | M3, 16 GB, macOS 26.6.2 | **Settings** and **Window**, **Close** work from the menu bar while recording. Nobody has pressed the shortcut keys yet. |
| 2026-12-25 | 4 | M3, 16 GB, macOS 26.6.2 | The app in the installer was signed without `mac.entitlements`, and its helper programs could not run. The installer now contains the app that was tested. Nobody has installed it by hand yet. |
| 2026-12-25 | 7 | M3, 16 GB, macOS 26.6.2 | Disk full for a minute, with silence as the microphone: 77 s by the clock, 77 s saved, nothing missing. |
| 2026-12-25 | 10 | M3, 16 GB, macOS 26.6.2 | A synthetic class of 13 minutes: 1.9% of the words wrong, 5 times faster than real time while the Mac also recorded. |
