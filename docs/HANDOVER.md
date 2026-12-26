# Where to pick up

State on 26 December 2026, after a night on the Mac, a day and a half on the PC and the phone, and another day on the Mac. For whoever goes on, a person or an AI assistant. Read [AGENTS.md](../AGENTS.md) first for the rules. Change this page as you go, and delete it when nothing is left.

## In short

- **Glaud works on the phone, on Windows and on a Mac.** It records, transcribes, takes pictures and names, and hands everything to Gemini, ChatGPT or Claude.
- **No real class, no real call and no real voice** has been recorded yet, on any device. That is the most important thing to do next, and it takes a person.
- **Nothing has been sent to a chat app** so far, only filled in up to the Send button.

## Where things are

**Everything but the newest is in `pre-release`.** Start a branch from there for whatever comes next, see [CONTRIBUTING.md](../CONTRIBUTING.md#how-we-work). 1 to 4 went into it, and their branches are done:

| Pull request | What |
|---|---|
| [1](https://github.com/Hebleh/Glaud/pull/1) | Everything for the Mac |
| [2](https://github.com/Hebleh/Glaud/pull/2) | Pictures, names, what the chat apps get, light work in the background, [a map of the code](STRUCTURE.md), and what turned up on Windows and on the phone |
| [3](https://github.com/Hebleh/Glaud/pull/3) | That version tested and measured on a Mac. The app itself is unchanged |
| [4](https://github.com/Hebleh/Glaud/pull/4) | New models for summaries on the device, and a newer engine for them, see [localModels](../localModels/README.md) |
| [5](https://github.com/Hebleh/Glaud/pull/5) | [Names and terms](PLAN.md#names-and-terms) that Glaud listens for, and small fixes for pictures. **Open, on the branch `word-lists`** |

| Device | What is on it |
|---|---|
| Phone | The version of pull request 2. No speech model yet. Only test recordings, which can go |
| Mac | The branch `word-lists`, with the speech model. No recordings |
| PC | Nothing installed. `.\gradlew.bat :desktopApp:packageMsi` makes the installer |

The Mac and the PC both have [the phone's key](DEVELOPING.md#the-phones-key), so both can update the app on it. **Never remove Glaud from the phone and never install while it records.** How to do it safely is in [DEVELOPING.md](DEVELOPING.md#on-a-phone-with-real-recordings).

## Do this next

### Without anybody

- [ ] **On the PC: pull request 5 on Windows and on the phone.** The code for the phone was only compiled so far. Run `scripts/check.sh`, then put the new version on the phone. Give a recording a few names and terms with the pencil next to its name, and tap **Transcribe again**. How much longer does it take than without, does the phone stay cool, and are the terms right? Do it with a class of an hour as well, because the second look takes longer than the first.
- [ ] **On the PC: does all of the heavy work have a low priority?** On a Mac, only one of its two threads can get one, because the speech model starts the other by itself, see [PLAN.md](PLAN.md#light-in-the-background). Windows gives new threads the usual priority too, so it is probably the same there. Process Explorer shows the priority of each thread. If the PC stays fine meanwhile, only correct the documents.
- [ ] **On the PC: a whole class summarized on the phone.** So far, the engine has only answered one short question there. `:localModels:modelTest` and [the test app](../localModels/README.md#measuring-on-a-phone) leave the real Glaud alone. How long does it take, how warm does the phone get, and does it stop at once when a recording starts?
- [ ] **On the PC: which model does a computer without its own graphics card get?** The settings show it. The small one is right there, see [the known limits](PLAN.md#known-limits).

### With the owner

- [ ] **A minute on the phone first**, with the screen off, because this version has only recorded on emulators. Then **a long one without the cable**, for the battery. Tell the owner before anything that warms it up. OxygenOS warns about every app that works hard, also about a test.
- [ ] **A real class**, with a few photos of the board, on the phone and a computer at the same time.
- [ ] **A real call** in Zoom or Google Meet, on the PC and on the Mac. [A pretend one](DEVELOPING.md#a-call-without-a-second-person) works on the Mac.
- [ ] **Press Send once in each chat app**, with a recording that has pictures. Does the answer mention each picture at the right place? Does Gemini follow the instructions inside the PDF? If not, `shareForChat` in `Phone.kt` is the place to change.
- [ ] **Paste several files into the chat websites**, in the browser that is used every day.
- [ ] **A phone call that comes in** while the phone records, answered and not answered. `scripts/stress-recording.sh` can only do that on an emulator.
- [ ] **Pair the phone with a computer over Wi-Fi**, then record with pictures. Windows asks whether Glaud may receive connections, and has to be allowed to on public networks too. Over a cable it works.
- [ ] **Speak, listen, and try to lose a recording on the Mac**: earbuds, lid and restart. The steps are in [MAC.md](MAC.md#2-record-with-the-microphone).

### For the owner to decide

- **Tests on GitHub:** the workflow is ready on the PC, on the branch `github-checks`. Only the owner's own login may push it: `git push origin github-checks:pre-release`.
- **A license.** Without one, nobody else may use the code.
- **Summaries on a Mac with 16 GB:** the new model needs 6 GB instead of 10, but that still slows down a game or many open programs, and it starts by itself after every transcript. The switch is in the settings. A chat app or the PC does it without that.

### Ideas for later

- A PDF with the pictures on computers too. The library that draws the app cannot make one, so this takes another library.
- Read HEIC on Windows.
- Fewer pictures on a sheet. Chat apps make large pictures smaller, so nine photos of a board on one may be hard to read.
- Names and terms in the search. It looks for similar spellings already, but does not know the list.
- One gentle thread instead of two on a Mac. It would use less than half the power and hardly slow anything down, but take twice as long. The numbers are in [PLAN.md](PLAN.md#light-in-the-background).

## Fixed on the PC and the phone

These turned up after the first night on the Mac:

- When a second recording was handed to a chat app, the files of the first one were deleted, also while a browser was still uploading them. Now they stay for an hour.
- A transparent picture, such as a copied formula, was unreadable in a chat app with a dark background. Now it is on white.
- A picture copied in Firefox was taken for text.
- A long name made paths that Windows refuses. Names of files now end after 60 characters.
- A picture that the paired computer could not take at first was never sent again.
- If a virus scanner had a file open at the wrong moment, Glaud could have gone on recording by itself at the next start.
- If another program was using the clipboard of Windows for a moment, copying ended with Glaud's window gone. Now it tries again.
- A picture whose file was missing stopped the export of the whole recording. Now it goes without that picture.
- A recording that was still on its way from another device attracted pictures that belong somewhere else.
- Text that the paired computer sent ahead could cost a name that somebody had just given a speaker on the phone.
- When Glaud died within the first second of a recording, it did not go on by itself.
- Transcribing warmed up the phone and drained it. How light it is now is in [PLAN.md](PLAN.md#light-in-the-background).
- Work that became possible during a recording switched the phone's service away from the microphone, and Android may not allow the way back while another app is in front.

These were in the first version of pull request 4, and turned up when it was checked on the Mac:

- When the first recording or the settings were opened, Glaud asked the engine what the device can do, on the thread that draws the screen. The first time after a while that took 5.6 seconds on the Mac, so the window would have stood still for 3 seconds, together with the Record button. Now it only asks when the settings offer a download, in the background.
- If the answer took longer than 3 seconds, Glaud picked a model without it, and deleted the other one. A download of up to 5 GB could be gone after a slow start. Now whatever is there stays.
- An hour of Czech could not be summarized at all, because the text was measured as if it was English. Now the engine counts for itself.
- In Greek, Russian, Bulgarian and Ukrainian, only one task of a summary was left. Tasks for "the next meeting" and those without an owner were left out in every language.
- "S$5-S$10" lost its dollar signs.

And these before pull request 5:

- A photo from a pause went into the paused recording, even if another one was running at that time.
- A picture that was removed on the phone stayed on the paired computer. One that was removed on the computer came back with the next change on the phone.
- A picture that got lost in the relay was never sent again.
- One left-over picture was sent to a chat app as a sheet called "Pictures 37 to 37", at a third of its size.
- Some tests gave up after 5 seconds, and failed when the computer was busy with something else, such as a game.

## What was tested

### This version

| Where | What | Result |
|---|---|---|
| **PC** (Windows 11) | `scripts/check.sh` | All good. Of 212 tests, three need a Mac, and one a sound file |
| | `scripts/check-windows.py`: recording, a crash, opening twice, shutting down, pictures, what Chrome and Edge get, imports and saving | All good |
| | Recording in the tray, after the first minute | 0.8% of one processor core |
| **Mac** (M3, macOS 26.6.2) | `scripts/check.sh` and `scripts/check-mac.sh` | All good. The three tests that need a Mac ran |
| | Recording with the window closed, after the first minute, with the microphone | 3.5% of one processor core |
| | The text and the speakers of an hour, in the installed app | 3 minutes and 49 seconds with 2.0 cores. macOS never reported heat |
| | Words and speakers in made-up lectures and talks | At most 2.4% of the words wrong. Two of four voices, who sound alike, became one person |
| | Pictures dropped and pasted, also copied in Chrome and in Safari's engine | All in the right place |
| | A text of three hours and ten files at once, copied in Glaud and pasted into both of them | Complete every time |
| | Names and terms, with computer voices, also in the installed app | 26 of 35 are right instead of 14. Nothing was made up or lost |
| | The window closed and opened again during a recording | The time goes on, and the icon warns when no sound comes in. More in [MAC.md](MAC.md#this-version) |
| **Emulated phone** | `scripts/torture-recording.sh`: killed, crashed, microphone off, storage full, force-stopped, restarted | All good |
| | Five minutes of `scripts/stress-recording.sh` with calls, videos, flight mode and power saving, and one with the screen off | 365 seconds went by and 367 are saved. Never muted |
| | The text after a class, with the screen off. A new class that starts meanwhile. Android killing Glaud in the text, and in the speakers | The text comes by itself, waits for a recording, and goes on where it was. Afterwards nothing keeps running |
| | Glaud dying before anything of a recording is saved | Records again within 3 seconds, and notes what is missing |
| **Phone** (OnePlus 15) | Installed over the earlier version, and opened once | All recordings are still there, and nothing keeps running. **It has not recorded with this version yet** |

### Earlier versions

They used recordings of a made-up lecture, computer voices, noise or an empty room.

| Where | What | Result |
|---|---|---|
| **PC** | Ten minutes as a class and ten as a meeting, with a real microphone | 600.2 seconds went by and 600.2 are saved, in both. No gaps |
| | A minute of a meeting while the PC played a known noise | Everything of it that could be told apart from louder sound was in its place, nothing lost or twice |
| **Phone** | An hour in one go, for half of it with the screen off, while a second app transcribed | 3,644 seconds went by and 3,646 are saved. Never muted |
| | 25 minutes in use: 78 rounds of browsing, videos, maps, photos, rotating, power saving and flight mode | 1,528 seconds went by, 1,530 are saved. Android never muted the microphone |
| | Plugged in while it recorded behind another app, with work waiting | Keeps the microphone, and goes on with the work afterwards |
| | Pictures while recording: a photo, one from the gallery, a screenshot and one copied in Chrome | All where they belong. Only filming takes the microphone, and Glaud says so |
| | Text in the background, 20 minutes of a lecture | A minute and a half with 1.9 processor cores, at 36 °C |
| | The three chat apps, up to the Send button, also with 45 photos | Everything arrives, see the [table](PICTURES.md#what-each-chat-app-gets) |
| | To the Mac and back, over a cable, also cut off in the middle | Complete to the last byte, with pictures and names |
| **Mac** | Nearly three hours of recording, and an hour of a pretend call | See [MAC.md](MAC.md#earlier-versions) |
| **Relay** | Automatic tests, with a stand-in for Google | Pictures and names arrive, and a picture that fails holds up nothing |

## What was not tested

- **Recording with this version on a real phone**, and a whole class with the screen off with any version. The longest stretch was half an hour.
- **Telling speakers apart on a real phone** in the new way.
- **Names and terms** on Windows, on a phone, and with a real class.
- **How long the battery of a phone lasts.**
- **Sending** in a chat app, and what the answer looks like.
- **Real voices, a real class and a real call**, on any device.
- **Real Wi-Fi, Tailscale and the relay with Google** itself.
- **An incoming phone call** during a recording on a real phone.
- **The Mac with a person at it.**
- **Phones other than the OnePlus**, and other camera apps than its own.
