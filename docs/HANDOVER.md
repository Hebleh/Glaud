# Where to pick up

State on the evening of 2 January 2027, after the phone got this version, and the PC and the Mac tried each other's last changes. For whoever goes on, a person or an AI assistant. Read [AGENTS.md](../AGENTS.md) first for the rules, and use [MAP.md](MAP.md) to find things. Change this page as you go, and delete it when nothing is left.

## In short

- **Glaud works on the phone, on Windows and on a Mac.** It records, transcribes, takes pictures, and hands everything to Gemini, ChatGPT or Claude.
- **New, and tried on all three with made-up classes:** a folder for each class, notes while it records, who is speaking, group discussions, and names and terms to listen for. [FOLDERS.md](FOLDERS.md) explains how it works and what does not.
- **If a recording drops, another device can go on**, and **Combine with another one** makes one recording and one transcript out of both. Glaud notes what is missing in between, and asks what was missed there. [DROPS.md](DROPS.md) also says what happens after every kind of drop.
- **Dates for a calendar come from the chat app.** Glaud looked for meetings itself until 30 December. Now it only asks the chat app to list what was confirmed. [More](FOLDERS.md#dates-for-your-calendar)
- **No real class, no real call and no real voice** has been recorded yet, on any device. That is the most important thing to do next, and it takes a person. On the Mac, all three were simulated with computer voices.
- **Nothing has been sent to a chat app** so far, only filled in up to the Send button. So nobody knows yet how good its list of dates is.

## Where things are

**1 to 4 are in `pre-release`. 5 and 6 are open.** 6 has everything of 5 in it, so it is enough to test and merge 6. Start a branch from `pre-release` for whatever comes after that, see [CONTRIBUTING.md](../CONTRIBUTING.md#how-we-work).

| Pull request | What |
|---|---|
| [1](https://github.com/Hebleh/Glaud/pull/1) | Everything for the Mac |
| [2](https://github.com/Hebleh/Glaud/pull/2) | Pictures, names, what the chat apps get, light work in the background, and what turned up on Windows and on the phone |
| [3](https://github.com/Hebleh/Glaud/pull/3) | That version tested and measured on a Mac. The app itself is unchanged |
| [4](https://github.com/Hebleh/Glaud/pull/4) | New models for summaries on the device, and a newer engine for them, see [localModels](../localModels/README.md) |
| [5](https://github.com/Hebleh/Glaud/pull/5) | [Names and terms](PLAN.md#names-and-terms) that Glaud listens for, and small fixes for pictures. **Open, on the branch `word-lists`** |
| [6](https://github.com/Hebleh/Glaud/pull/6) | [Folders, notes, voices, group discussions and dates](FOLDERS.md), the same on paired devices. Summaries only start by themselves if somebody turns that on. [A map of everything](MAP.md). **Open, on the branch `new-features`** |

| Device | What is on it |
|---|---|
| Phone | The branch `new-features` as of the evening of 2 January. No speech model. Only test recordings, which can go. **Glaud Trial** is a second app for tests, with made-up classes only |
| Mac | The branch `new-features` as of the evening of 2 January, with the speech model and the larger summary model. No recordings. The owner has allowed notifications, also while Do Not Disturb is on |
| PC | Nothing installed. The installer of the evening of 2 January is ready in `desktopApp/build/compose/binaries/main/msi`, and `.\gradlew.bat :desktopApp:packageMsi` makes a new one |

The Mac and the PC both have [the phone's key](DEVELOPING.md#the-phones-key), so both can update the app on it. **Never remove Glaud from the phone and never install while it records.** How to do it safely is in [DEVELOPING.md](DEVELOPING.md#on-a-phone-with-real-recordings).

## Do this next

### Without anybody, on the PC

- [ ] **Build for Windows once**, with `python scripts/check-windows.py`. `desktopApp/build.gradle.kts` now says itself where the finished app goes, because a Mac needs another folder. On Windows it is the same one as before, but only a Mac has tried it.

On the Mac and the phone, everything that needs no person is done, see [what was tested](#this-version).

### With the owner

- [ ] **Two devices in one room.** Record with the phone, stop it as if it had died, and go on with the tablet or a computer. Then [combine the two](DROPS.md#going-on-with-another-device). Is the gap right, and is every sentence there where one takes over from the other?
- [ ] **A Samsung Galaxy Tab S9.** It has to run Android 14 or newer. Turn on USB debugging, and turn **Auto Blocker** off for that if it is in the way (**Settings → Security and privacy**). Glaud should get the smaller summary model there. Does everything fit on the screen, does a recording go on with the screen off for half an hour, and do the pen and the split screen leave it alone? Samsung closes apps in the background more often than others, so set the battery to **Unrestricted** for Glaud.
- [ ] **A long recording on the phone without the cable**, for the battery. On the cable, 75 minutes were complete. Tell the owner before anything that warms it up. OxygenOS warns about every app that works hard, also about a test.
- [ ] **A real class**, in its folder, on the phone and a computer at the same time. With a few photos of the board, a few notes, and a tap on the name of the professor and of each person in the group, once, while they talk. Afterwards: is every sentence with the right person, and does the next class know them by itself?
- [ ] **Dates for the calendar.** Connect the calendar once, [in the chat app](FOLDERS.md#dates-for-your-calendar). Then send it a class in which a group agrees on a meeting, and one in which it does not. Is everything there with the right date, is nothing there that was left open, and does it ask before it adds anything? If not, `outlineWithCalendar` in `SummaryPrompt.kt` is the place to change.
- [ ] **A real call** in Zoom or Google Meet, on the PC and on the Mac. [A pretend one](DEVELOPING.md#a-call-without-a-second-person) works on the Mac.
- [ ] **Press Send once in each chat app**, with a recording that has pictures and notes. Does the answer mention each picture at the right place, and use every note? Does Gemini follow the instructions inside the PDF? If not, `shareForChat` in `Phone.kt` is the place to change.
- [ ] **Paste several files into the chat websites**, in the browser that is used every day.
- [ ] **A phone call that comes in** while the phone records, answered and not answered. `scripts/stress-recording.sh` can only do that on an emulator.
- [ ] **Pair the phone with a computer over Wi-Fi**, then record with pictures. Windows asks whether Glaud may receive connections, and has to be allowed to on public networks too. Over a cable it works.
- [ ] **Speak, listen, and try to lose a recording on the Mac**: earbuds, lid and restart. All of it works as a simulation. The steps are in [MAC.md](MAC.md#2-record-with-the-microphone).

### For the owner to decide

- **Tests on GitHub:** the workflow is ready on the PC, on the branch `github-checks`. Only the owner's own login may push it: `git push origin github-checks:pre-release`.
- **A license.** Without one, nobody else may use the code.

### Ideas for later

- Names, notes and pictures that are added on the computer could go back to the phone. Now they only travel from the phone to the computer.
- A PDF with the pictures on computers too. The library that draws the app cannot make one, so this takes another library.
- Read HEIC on Windows.
- Fewer pictures on a sheet. Chat apps make large pictures smaller, so nine photos of a board on one may be hard to read.
- Names and terms in the search. It looks for similar spellings already, but does not know the list.
- Say in the app when macOS has the notifications of Glaud switched off. That went unnoticed for a week. `native/notify` could ask macOS.
- One gentle thread instead of two on a Mac. It would use less than half the power and hardly slow anything down, but take twice as long. The numbers are in [PLAN.md](PLAN.md#light-in-the-background).

## Fixed on the Mac

On 1 January, when everything in [MAC.md](MAC.md) was simulated:

- **When a Mac lost its power, more than 20 seconds could be gone**, and a recording that had just begun was lost. Now it is 5 seconds at most, as on the other devices. The change is in `data/Storage.kt`, which all of them use, but it only does something new on a Mac.
- When Glaud and the program that starts it again were both gone, and somebody opened Glaud, it went on recording, but its window stayed hidden.
- **Once in 51 tries, the other side of a call was missing from the start.** macOS had sent nothing but silence, without an error. Glaud now starts to listen again when half a minute of that has passed. It does the same with the microphone already, after ten seconds.
- **The first sentence of a quiet voice was often missing**: when a recording began, after a drop, and where another device went on. Glaud only raised the voice once it had heard some of it, and the recognizer misses what begins too quietly. Now it listens a second ahead until somebody has spoken. In 35 pieces of a lecture that began in the middle of a sentence and were 41 dB quieter, 18 of the first words were missing, and now 2. Of all their words, 2.4% were wrong, and now 0.9%. This is in `audio/SpeechLeveler.kt`, which all devices use.
- **With the window open, recording took 32% of a processor core** instead of 3%, because an animation of the level meter drew everything again and again. Now it takes 13%. Whoever writes notes leaves the window open for the whole class. The phone uses the same screen.
- **A closed window went on following the recording.** Compose, which draws it, only asks whether a window is minimized. That was cheap until the level meter was changed. Then recording in the background took a quarter more. Now a closed window rests, on Windows too, see `RestsWhenClosed` in `Main.kt`.
- **Exam hints were missing in every summary on the device**, such as "I always ask about that". Glaud asks the model for the tasks alone, because small ones overlook them, and puts the answer in place of that part. It never asked for the hints.
- A term on the list of a folder counted as said when it was only a part of another word, such as "ion" in "reaction". The summary could then explain it although nobody had mentioned it.

In the night to 2 January, after the owner had allowed notifications:

- **macOS refused every notification of Glaud**, without an error. Java still sends them in the way that macOS had before 2018, and macOS refuses that for good once an app has used the newer way. A tool that only listed the old notifications of the tests had done that by mistake. Glaud now uses the newer way itself, see [the decision](PLAN.md#decisions), and the permission is still there. This is only for the Mac.
- Tests left about a hundred notifications of their own in the Notification Center. Now they only note what they would have shown.

On the evening of 2 January:

- **There were two Glauds on the Mac, and the owner had the wrong one open.** A search also found the one in the build folder. It worked the same, but the next build would have replaced it while it was in use, perhaps during a recording. Builds on a Mac now go into `desktopApp/build/compose/binaries.noindex`, because searches leave out folders with that ending, and the scripts for a Mac leave no second app behind.
- **Whoever opened Glaud while `scripts/check-mac.sh` was running got its settings for tests.** That Glaud would have recorded silence into a folder that is deleted afterwards. Now only the copy that is tested gets them.
- A message that Glaud sent before macOS had said whether it may send any would have been lost, such as the one after a crash. That never happened in ten tries, but now nothing waits for that answer.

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

And these when pull request 6 was tried on the PC and the phone:

- Somebody who did most of the talking in a real meeting became two people. Now Glaud compares the voices with each other once more at the end.
- Listening for terms sometimes wrote the same one again and again. Now only a word that is exactly one of them is taken over.
- A computer with its graphics chip inside the processor would have got the large summary model, which is far too slow there.
- A window behind another app or a locked screen was drawn again with every second of a recording.
- **Continue recording** in the notification first wanted the phone unlocked.
- The button in the phone's Quick Settings is gone. That place belongs to the owner.
- The second copies on a phone could fill its storage. When Android no longer knew that the earlier ones were Glaud's, as after a move to another phone, every start added two more of each recording.

And these when the PC tried what the Mac had changed:

- **When a recording went on after a crash, the notification of the phone counted from 0:00 again**, as if everything before was lost. The recording itself was complete. Now it goes on with the time that is already saved.
- **The tap on Record could hide a quiet voice.** A bump in the first second was taken for the voice, so the real one stayed too quiet for its first words. In 35 pieces of a lecture that were made 41 dB quieter and begin with such a bump, 48 of the first words were missing, and now 15. Without a bump it is 14.
- An exam hint such as "No formula sheet will be given" was taken for "No homework was given", which models say when there is nothing to list. So the summary lost it.

And these on the evening of 2 January, when the PC tried the notifications and the phone wrote a summary:

- **After a crash, Windows never said "Glaud had to restart".** The recording went on by itself, but nobody heard that a few seconds of it are missing. The same went for "A recording was cut short". Glaud sends both right when it starts, and Compose, which draws the icon in the tray, drops what comes before that is ready. No test had looked at it. Now Java gets them directly, and `scripts/check-windows.py` reads what arrives at Windows.
- **Summaries called people "he" or "she" without knowing.** The phone did it to the made-up Dr. Stone. Now there is a rule against it, for chat apps and for local models. The local ones still do it, about half as often as before, see [what was measured](../localModels/README.md#with-the-instructions-of-today).

And these when every way was looked at in which a recording can drop:

- When Android did not let Glaud go on, it asked for a tap only once. If nobody saw that, the recording got no transcript and no second copy until somebody opened it. Now Glaud asks every few minutes, and finishes the recording after 15.
- If a recording had died and somebody pressed **Record** instead of **Continue**, the old one was never finished either.
- When the storage stayed full until the end, a recording said that it was longer than what had really been saved.
- A phone that is paired with a computer writes the text itself if the computer does not answer for half an hour. Without any network, it never did.
- A recording that was deleted on the computer came back if the phone was still waiting for its text.
- A computer without ffmpeg could not import a recording that Glaud itself had made on another device.
- A summary on the device explained every term on the list of a folder, also those that nobody had said. Now it only gets the ones that came up.
- After something loud, such as a bump against the table or a device that was nearer, a quiet voice was not heard for up to ten seconds. The warning that it is too quiet did not come either.
- When a class began while the phone wrote a summary, Glaud stopped the engine, but one time in ten a copy of it stayed behind and kept 3.3 GB of the memory. Android closes apps when its memory runs out. Now nothing stays behind, see [localModels](../localModels/README.md#speed--memory).

## What was tested

### This version

From 27 December to 2 January, with made-up content and computer voices, except where it says something else.

| Where | What | Result |
|---|---|---|
| **PC** | With what the Mac had changed: `scripts/check.sh` and all of `scripts/check-windows.py`, which now also closes the window during a recording and opens it again. On 2 January once more, and now it also checks what Windows gets to show | All good. The versions from before fail the new checks |
| | Three copies that recorded and were killed eight times each, on 2 January | They went on by themselves 21 times, and Windows was told every time. After the last one, which came too soon after the others, they gave up and said that too |
| | Recording a voice, this version and the one from before at the same time, next to a game | With the window open, 7 to 9% of one processor core instead of 41%. In the tray, 1.5 to 3% with both. The level meter rests while the window is closed, and follows the voice again half a second after it is opened |
| | Exam hints and tasks with both local models, in 13 recordings, 24 times each | With the new words, the larger model finds twice as many hints and the smaller one more than four times as many. The larger one finds as many tasks as before, and the smaller one more. Hints in the middle of a long lecture are still missed. See [localModels](../localModels/README.md#with-the-instructions-of-today) |
| | Quiet voices with real recordings, this version and the one from before | In 35 pieces of a public lecture that were made 41 dB quieter and begin in the middle of a sentence, 14 of the first words are missing instead of 51. With a tap on **Record** in the first second, it is 15 to 17 instead of 50 to 91. Whole recordings are as good as before, see [the measurements](PLAN.md#measurements) |
| | One transcript out of two devices, with a public lecture and two real meetings that were cut up for it | Every sentence is there where one takes over from the other. 7.8% of the words are wrong, and 6.9% with the better device alone. See [DROPS.md](DROPS.md#measured) |
| | Everything in [FOLDERS.md](FOLDERS.md) once in the app: a folder with a professor and a group, a recording in it, a note, names, a new name for the folder, and **Transcribe again** | Everything ends up where it belongs |
| | The speakers of three real meetings, and names and terms with real voices | 79% of the words with the right person, as good as ever. A list helps a little with real voices. See [the measurements](PLAN.md#measurements) |
| | The summaries of three public recordings, with both local models | Nothing wrong in any of them, see [localModels](../localModels/README.md#with-the-instructions-of-today) |
| | Dates for the calendar, with a small model in place of a chat app and 69 made-up conversations | 29 of 43 agreed meetings are listed with the right day and time, 2 with a wrong one, and 12 are missing. None of the 16 that stayed open is listed |
| **Phone** | The microphone in a folder, for 48 and 105 seconds, 75 of them with the screen off. The second one was moved into the folder while it ran | Nothing is missing, and Android never muted it |
| | Two classes of a minute or two, in the second app | The text comes by itself, with the voices apart. After a tap on three names in one class, Glaud knew the same three people in the other one |
| | The text of a lecture of 49 minutes, in the background with the screen off | Four and a half minutes with 1.8 processor cores, at 33 °C |
| | The speakers and 81 terms of that lecture, and then its summary, on 1 January | 7 minutes, and then just under 4, in which the phone went from 34 to 39 °C. The summary has 16 of the 20 points on a checklist, and nothing in it is wrong |
| | 75 minutes in one go, on 1 January, while Android believed that there was no charger. The screen was off for most of it, but came on at least twice, once for more than three minutes | 4,501 seconds went by and 4,501 are saved. Never muted, also in the deepest power saving. 6% of one processor core, and the phone cooled down from 37 to 32 °C |
| | A crash while it was locked with the screen off, on 1 January | It went on by itself, with a second missing. **Continue recording** works on the lock screen |
| | Folders, people, voices, terms and notes to the PC and back, over a cable. New names, and a deletion while the PC was off | All of it arrives, and nothing comes back. The text of a class of two minutes was there after 15 seconds |
| | This version over the one of the day before, on 2 January | Every recording, second copy and permission is the same, and so are the Quick Settings |
| | A computer voice from its own speaker while it recorded for two minutes, half of them with the screen off. The screen was filmed meanwhile | 133.9 seconds went by and 133.8 are saved. The time counts every second, and the level meter follows the voice without a delay. 11% of one processor core with Glaud open, and 6% with the screen off |
| | The summary of a made-up class of two minutes, in the second app, on 2 January | There after 87 seconds. Names, terms, the meeting of the group and both notes are right. Together with the recording, the phone went from 34 to 37 °C |
| **Emulated phone** | `scripts/torture-recording.sh`, which now also cuts the power, on 1 January and again with what the PC fixed. All tests of recording, on 1 January | All good |
| | Two recordings into one, with a file from another device, a note on what was missed, and a screen of the size of a Tab S9 | The gap and the note are in the text, both originals are under **Recently deleted**, and everything fits |
| | This version over the one of 28 December, with a class in it | The class is unchanged, and the question about its meeting is gone. The file for a chat app asks for the dates |
| | This version over the one that is on the phone, in the night to 2 January | Every recording, second copy and permission is the same. A new recording that was killed went on by itself, with 2.4 seconds missing |
| | Two minutes of recording, half of them locked with a PIN | 123 seconds went by and 123 are saved |
| **Mac** | Nearly every step of [MAC.md](MAC.md), on 1 January, with computer voices and a pretend microphone, and for a minute with the real one: speaking, all kinds of drops, warnings, a call of half an hour, recordings from another device, and summaries | Nothing was lost once the [fixes](#fixed-on-the-mac) were in. [The results](MAC.md#this-version) |
| | With what the PC had fixed, on 2 January: `scripts/check.sh`, all of `scripts/check-mac.sh`, a quiet voice that begins with a tap, and notifications | All good. Notifications come up, also with Do Not Disturb on, where the owner has allowed Glaud |
| | With what the PC changed after that, on the evening of 2 January: `scripts/check.sh`, all of `scripts/check-mac.sh`, and ten crashes during a recording, five of them with every processor core busy | All good. It recorded again within 1.7 seconds each time, and macOS got the message about it all ten times |
| | The same buttons, classes and summaries, on 27 December | All good, see [MAC.md](MAC.md#27-december-2026) |
| | This version together with older ones, as two programs on one computer | Every recording, picture and transcript arrives in every combination, and nothing is left waiting |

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

- **The dates for the calendar in a real chat app**, on any device.
- **Real voices, a real class and a real call**, on any device. So nobody knows how well Glaud tells the owner, the professor and the group apart.
- **A whole class on a real phone with the screen off all the time.** The longest stretch was probably about 40 minutes.
- **This version on a real phone that is in use** for longer than a few minutes while it records. An earlier one did that for 25.
- **Two real devices in one room** that become one recording.
- **How long the battery of a phone lasts.**
- **Sending** in a chat app, and what the answer looks like.
- **Real Wi-Fi, Tailscale and the relay with Google** itself.
- **An incoming phone call** during a recording on a real phone.
- **The Mac with a person at it.**
- **What a notification looks like on the real desktop of Windows.** The check takes the place of the taskbar and reads what Windows hands over.
- **Notifications on a Mac that has never had Glaud**, or that got it from the installer, which is not signed.
- **Phones other than the OnePlus**, any tablet, and other camera apps than its own.
