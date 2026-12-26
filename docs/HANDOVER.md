# Where to pick up

State on 27 December 2026, after folders, notes, voices and meetings were built and tried on the Mac. For whoever goes on, a person or an AI assistant. Read [AGENTS.md](../AGENTS.md) first for the rules, and use [MAP.md](MAP.md) to find things. Change this page as you go, and delete it when nothing is left.

## In short

- **Glaud works on the phone, on Windows and on a Mac.** It records, transcribes, takes pictures, and hands everything to Gemini, ChatGPT or Claude.
- **New, and only tried on a Mac:** a folder for each class, notes while it records, who is speaking, group discussions, and meetings for the calendar. [FOLDERS.md](FOLDERS.md) explains how it works and what does not.
- **No real class, no real call and no real voice** has been recorded yet, on any device. That is the most important thing to do next, and it takes a person.
- **Nothing has been sent to a chat app** so far, only filled in up to the Send button. **Nothing has been saved in a calendar** either.

## Where things are

**1 to 4 are in `pre-release`. 5 and 6 are open.** 6 has everything of 5 in it, so it is enough to test and merge 6. Start a branch from `pre-release` for whatever comes after that, see [CONTRIBUTING.md](../CONTRIBUTING.md#how-we-work).

| Pull request | What |
|---|---|
| [1](https://github.com/Hebleh/Glaud/pull/1) | Everything for the Mac |
| [2](https://github.com/Hebleh/Glaud/pull/2) | Pictures, names, what the chat apps get, light work in the background, and what turned up on Windows and on the phone |
| [3](https://github.com/Hebleh/Glaud/pull/3) | That version tested and measured on a Mac. The app itself is unchanged |
| [4](https://github.com/Hebleh/Glaud/pull/4) | New models for summaries on the device, and a newer engine for them, see [localModels](../localModels/README.md) |
| [5](https://github.com/Hebleh/Glaud/pull/5) | [Names and terms](PLAN.md#names-and-terms) that Glaud listens for, and small fixes for pictures. **Open, on the branch `word-lists`** |
| [6](https://github.com/Hebleh/Glaud/pull/6) | [Folders, notes, voices, group discussions and meetings](FOLDERS.md), the same on paired devices. Summaries only start by themselves if somebody turns that on. [A map of everything](MAP.md). **Open, on the branch `new-features`** |

| Device | What is on it |
|---|---|
| Phone | The version of pull request 2. No speech model yet. Only test recordings, which can go |
| Mac | The branch `new-features`, with the speech model and the larger summary model. No recordings |
| PC | Nothing installed. `.\gradlew.bat :desktopApp:packageMsi` makes the installer |

The Mac and the PC both have [the phone's key](DEVELOPING.md#the-phones-key), so both can update the app on it. **Never remove Glaud from the phone and never install while it records.** How to do it safely is in [DEVELOPING.md](DEVELOPING.md#on-a-phone-with-real-recordings).

## Do this next

### Without anybody, on the PC

The branch `new-features` changes `shared/src/commonMain`, so all of it is in the phone's app too. There it has only been compiled.

- [ ] **First, measure the speakers of the three real meetings again**, the same way as for [the 76% in PLAN.md](PLAN.md#measurements). Speech is now also cut at the end of a sentence, and only computer voices have been tried with that. `:shared:evaluate` into the folders from last time uses the words that are there already, so only the speakers are worked out again. Look at the lecture as well: the professor has to stay one person. If it is worse than before, `cutSpeech` in `Transcriber.kt` is the place, and its line with `endsSentence` is what is new.
- [ ] **This version on Windows:** `scripts/check.sh`, then `python scripts/check-windows.py`. A line in it was changed on the Mac, because the pencil next to a name has no description of its own any more, and that has not run. Then go through [FOLDERS.md](FOLDERS.md) once with the helper: make a folder with a professor and two people, record in it, write a note, tap a name, rename the folder.
- [ ] **This version on the phone.** Update it, then:
  - Open a folder, record there with the screen off, write a note and tap a name. Start another recording with the tile, and move it into a folder while it runs.
  - Play a talk between two computer voices, in which they agree to meet. Does the notification mention the meeting? Does **Add to calendar** open Google Calendar with the title, the time and the notes? **Do not save it there**, because it is the owner's real calendar.
  - Give the folder a few names and terms, and tap **Transcribe again**. How much longer does it take than without, does the phone stay cool, and are the terms right? Do it with a class of an hour as well, because the second look takes longer than the first.
- [ ] **Two real devices.** Put the new version on both, and pair them. Folders, people, voices and notes have to arrive, a folder that was renamed or deleted must not come back, and what is under [What does not work](FOLDERS.md#on-two-devices) should be all that does not.
- [ ] **Score the summaries of the three public recordings again**, because the instructions have changed, see [localModels](../localModels/README.md#what-to-try-next).
- [ ] **Does all of the heavy work have a low priority on Windows?** On a Mac, only one of its two threads can get one, because the speech model starts the other by itself, see [PLAN.md](PLAN.md#light-in-the-background). Windows gives new threads the usual priority too, so it is probably the same there. Process Explorer shows the priority of each thread. If the PC stays fine meanwhile, only correct the documents.
- [ ] **A whole class summarized on the phone.** So far, the engine has only answered one short question there. `:localModels:modelTest` and [the test app](../localModels/README.md#measuring-on-a-phone) leave the real Glaud alone. How long does it take, how warm does the phone get, and does it stop at once when a recording starts?
- [ ] **Which model does a computer without its own graphics card get?** The settings show it. The small one is right there, see [the known limits](PLAN.md#known-limits).

### With the owner

- [ ] **A minute on the phone first**, with the screen off, because this version has only recorded on emulators. Then **a long one without the cable**, for the battery. Tell the owner before anything that warms it up. OxygenOS warns about every app that works hard, also about a test.
- [ ] **A real class**, in its folder, on the phone and a computer at the same time. With a few photos of the board, a few notes, and a tap on the name of the professor and of each person in the group, once, while they talk. Afterwards: is every sentence with the right person, and does the next class know them by itself?
- [ ] **A real meeting for the calendar.** When the group agrees on one, does Glaud ask, and are the day and the time right? When they do not, does it stay quiet? If a sentence goes wrong, add one like it to `talks.txt`, made up and not word for word.
- [ ] **A real call** in Zoom or Google Meet, on the PC and on the Mac. [A pretend one](DEVELOPING.md#a-call-without-a-second-person) works on the Mac.
- [ ] **Press Send once in each chat app**, with a recording that has pictures and notes. Does the answer mention each picture at the right place, and use every note? Does Gemini follow the instructions inside the PDF? If not, `shareForChat` in `Phone.kt` is the place to change.
- [ ] **Paste several files into the chat websites**, in the browser that is used every day.
- [ ] **A phone call that comes in** while the phone records, answered and not answered. `scripts/stress-recording.sh` can only do that on an emulator.
- [ ] **Pair the phone with a computer over Wi-Fi**, then record with pictures. Windows asks whether Glaud may receive connections, and has to be allowed to on public networks too. Over a cable it works.
- [ ] **Speak, listen, and try to lose a recording on the Mac**: earbuds, lid and restart. The steps are in [MAC.md](MAC.md#2-record-with-the-microphone).

### For the owner to decide

- **Tests on GitHub:** the workflow is ready on the PC, on the branch `github-checks`. Only the owner's own login may push it: `git push origin github-checks:pre-release`.
- **A license.** Without one, nobody else may use the code.

### Ideas for later

- Names, notes and pictures that are added on the computer could go back to the phone. Now they only travel from the phone to the computer.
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

These before pull request 5:

- A photo from a pause went into the paused recording, even if another one was running at that time.
- A picture that was removed on the phone stayed on the paired computer. One that was removed on the computer came back with the next change on the phone.
- A picture that got lost in the relay was never sent again.
- One left-over picture was sent to a chat app as a sheet called "Pictures 37 to 37", at a third of its size.
- Some tests gave up after 5 seconds, and failed when the computer was busy with something else, such as a game.

And these with pull request 6:

- Two people who answered each other without a pause were taken for one. In made-up talks, 82% of the words went to the right person up close, and now it is 99%.
- On computers, screen readers did not read the name of a recording, but only the description of the pencil next to it. The same went for lines with a star.
- A computer that sends its recordings to another one asked it every 15 minutes, also when nothing was waiting.

## What was tested

### This version, on 27 December

**Only on the Mac** (M3, macOS 26.6.2), with made-up content, computer voices and silence as the microphone. All results are in [MAC.md](MAC.md#this-version).

| What | Result |
|---|---|
| `scripts/check.sh` and `scripts/check-mac.sh` | All good |
| The installed app, with a program that presses its buttons: a folder with a professor and a group, a recording in it, a note, taps on names, a new name for the folder | Everything ends up where it belongs. The transcript comes by itself, and a summary does not |
| Two made-up classes between four voices, imported into the folder | At most 1.7% of the words wrong, and every sentence with the right person. After one tap for each name in the first class, Glaud knew all four in the second |
| Meetings in them | The one that was agreed is offered for the right day and time. The one that was left open is not called agreed. Google Calendar opens in Chrome with everything filled in, also for a whole day and without a day. Nothing was saved there |
| Summaries of both with the larger local model | Who suggested what, what was agreed and the note are right, and the open meeting stays open |
| This version together with older ones, as two programs on one computer | Every recording, picture and transcript arrives in every combination, and nothing is left waiting |
| Every new screen, drawn as on a phone and as on a computer | Looked at one by one |

### The version before, on 26 December

| Where | What | Result |
|---|---|---|
| **PC** (Windows 11) | `scripts/check.sh` | All good. Of 212 tests, three need a Mac, and one a sound file |
| | `scripts/check-windows.py`: recording, a crash, opening twice, shutting down, pictures, what Chrome and Edge get, imports and saving | All good |
| | Recording in the tray, after the first minute | 0.8% of one processor core |
| **Mac** | Recording with the window closed, after the first minute, with the microphone | 3.5% of one processor core |
| | The text and the speakers of an hour, in the installed app | 3 minutes and 49 seconds with 2.0 cores. macOS never reported heat |
| | Pictures dropped and pasted, also copied in Chrome and in Safari's engine | All in the right place |
| | A text of three hours and ten files at once, copied in Glaud and pasted into both of them | Complete every time |
| | Names and terms, with computer voices, also in the installed app | 26 of 35 are right instead of 14. Nothing was made up or lost |
| | The window closed and opened again during a recording | The time goes on, and the icon warns when no sound comes in |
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

- **Anything of pull request 5 or 6 on Windows or on a phone.** For the phone, it has only been compiled.
- **Real voices, a real class and a real call**, on any device. So nobody knows how well Glaud tells the owner, the professor and the group apart.
- **The calendar on a phone**, and saving a meeting anywhere.
- **Folders and voices between two real devices.**
- **The new instructions for summaries** with a real class, with the smaller local model, and in a chat app.
- **Recording with this version on a real phone**, and a whole class with the screen off with any version. The longest stretch was half an hour.
- **Telling speakers apart on a real phone** in the new way.
- **How long the battery of a phone lasts.**
- **Sending** in a chat app, and what the answer looks like.
- **Real Wi-Fi, Tailscale and the relay with Google** itself.
- **An incoming phone call** during a recording on a real phone.
- **The Mac with a person at it.**
- **Phones other than the OnePlus**, and other camera apps than its own.
