# Where to pick up

State on 25 December 2026, after a night on the Mac and a day on the PC and the phone. For whoever goes on, a person or an AI assistant. Read [AGENTS.md](../AGENTS.md) first for the rules. Change this page as you go, and delete it when nothing is left.

## In short

- **Glaud works on the phone, on Windows and on a Mac.** It records, transcribes, takes pictures and names, and hands everything to Gemini, ChatGPT or Claude.
- **No real class, no real call and no real voice** has been recorded yet, on any device. That is the most important thing to do next, and it takes a person.
- **Nothing has been sent to a chat app** so far, only filled in up to the Send button.

## Where things are

| Branch | Pull request | What |
|---|---|---|
| `mac-testing` | [1](https://github.com/Hebleh/Glaud/pull/1), into `pre-release` | Everything for the Mac. Merge this first |
| `pictures` | [2](https://github.com/Hebleh/Glaud/pull/2), into `mac-testing` | Pictures, names, what the chat apps get, and what turned up on Windows and on the phone. Merge this second, after GitHub has pointed it at `pre-release` |

Neither is merged, because the owner wants to decide that. Both change `shared/src/commonMain`, which all three apps use.

| Device | What is on it |
|---|---|
| Phone | The light version, from the evening of 25 December. No speech model yet. Only test recordings, which can go |
| Mac | The version from before the fixes below. `scripts/install-mac.sh` updates it. No recordings |
| PC | Nothing installed. `.\gradlew.bat :desktopApp:packageMsi` makes the installer |

The Mac and the PC both have [the phone's key](DEVELOPING.md#the-phones-key), so both can update the app on it. **Never remove Glaud from the phone and never install while it records.** How to do it safely is in [DEVELOPING.md](DEVELOPING.md#on-a-phone-with-real-recordings).

## Do this next

### Without anybody

- [ ] **Update the Mac:** `scripts/install-mac.sh`, then `scripts/check-mac.sh`. The fixes below touch what all three apps share, and have not run there. Then see whether it is light: macOS ignores Java's thread priorities, and whether Glaud notices that a MacBook is not plugged in was never tried (`Power.kt`).

### With the owner

- [ ] **Take out what makes the light background work complicated.** The owner wants Glaud to be robust because it is simple. A phone shall only record and write the text by itself, and add speakers or a summary on a tap. Then nothing has to wait for a charger, and nothing has to be remembered.
- [ ] **One long recording on the phone without the cable**, for the battery. Tell the owner before anything that warms it up. OxygenOS warns about every app that works hard, also about a test.
- [ ] **A real class**, with a few photos of the board, on the phone and a computer at the same time.
- [ ] **A real call** in Zoom or Google Meet, on the PC and on the Mac. [A pretend one](DEVELOPING.md#a-call-without-a-second-person) works on the Mac.
- [ ] **Press Send once in each chat app**, with a recording that has pictures. Does the answer mention each picture at the right place? Does Gemini follow the instructions inside the PDF? If not, `shareForChat` in `MainActivity.kt` is the place to change.
- [ ] **Paste several files into the chat websites**, in the browser that is used every day.
- [ ] **A phone call that comes in** while the phone records, answered and not answered. `scripts/stress-recording.sh` can only do that on an emulator.
- [ ] **Pair the phone with a computer over Wi-Fi**, then record with pictures. Windows asks whether Glaud may receive connections, and has to be allowed to on public networks too. Over a cable it works.
- [ ] **Speak, listen, and try to lose a recording on the Mac**: earbuds, lid and restart. The steps are in [MAC.md](MAC.md#2-record-with-the-microphone).

### For the owner to decide

- **Tests on GitHub:** the workflow is ready on the PC, on the branch `github-checks`. Only the owner's own login may push it: `git push origin github-checks:pre-release`.
- **A license.** Without one, nobody else may use the code.
- **Summaries on a Mac with 16 GB:** they work, but memory gets tight. A chat app or the PC does it better.

### Ideas for later

- Tell the paired computer when a picture was removed.
- Send a picture again that did not get through the relay.
- A PDF with the pictures on computers too. The library that draws the app cannot make one, so this takes another library.
- Read HEIC on Windows.
- Fewer pictures on a sheet. Chat apps make large pictures smaller, so nine photos of a board on one may be hard to read.

## Fixed since the Mac

These turned up on the PC and the phone, and are only on `pictures`:

- When a second recording was handed to a chat app, the files of the first one were deleted, also while a browser was still uploading them. Now they stay for an hour.
- A transparent picture, such as a copied formula, was unreadable in a chat app with a dark background. Now it is on white.
- A picture copied in Firefox was taken for text.
- A long name made paths that Windows refuses. Names of files now end after 60 characters.
- A picture that the paired computer could not take at first was never sent again.
- If a virus scanner had a file open at the wrong moment, Glaud could have gone on recording by itself at the next start.

- Transcribing warmed up the phone and drained it. What runs when is now in [PLAN.md](PLAN.md#decisions), under "In the background".
- Work that became possible during a recording switched the phone's service away from the microphone, and Android may not allow the way back while another app is in front. **`pre-release` still does that.**

## What was tested

Earlier recording tests used recordings of a made-up lecture, computer voices, noise or an empty room.

| Where | What | Result |
|---|---|---|
| **PC** (Windows 11) | `jvmTest` and `:desktopApp:test`, and the base app alone | All pass. 3 of 218 tests need a Mac |
| | How much it uses in the background | See [PLAN.md](PLAN.md#light-in-the-background) |
| | `scripts/check-windows.py`: recording, a crash, opening twice, shutting down, pictures, chat files, imports and saving | All passed. Since the light background work only the recording part has run |
| | Ten minutes as a class and ten as a meeting, with a real microphone | 600.2 seconds went by and 600.2 are saved, in both. No gaps |
| | A minute of a meeting while the PC played a known noise | Everything of it that could be told apart from louder sound was in its place, nothing lost or twice |
| **Phone** (OnePlus 15), before the light background work | An hour in one go, for half of it with the screen off, while a second app transcribed | 3,644 seconds went by and 3,646 are saved. Never muted |
| | 25 minutes in use: 78 rounds of browsing, videos, maps, photos, rotating, power saving and flight mode | 1,528 seconds went by, 1,530 are saved. Android never muted the microphone |
| | Pictures while recording: a photo, one from the gallery, a screenshot and one copied in Chrome | All where they belong. Only filming takes the microphone, and Glaud says so |
| | Transcribing by itself, 29 minutes | Text after 2 minutes, speakers after 11. 99.7% of the words are the same as from the Mac. Up to 2 GB of memory and 43 °C |
| | The three chat apps, up to the Send button, also with 45 photos | Everything arrives, see the [table](PICTURES.md#what-each-chat-app-gets) |
| | To the Mac and back, over a cable, also cut off in the middle | Complete to the last byte, with pictures and names |
| **Emulated phone**, with the light background work | Text on battery with the screen off, then speakers on the charger, unplugged halfway and plugged in again | Goes on where it was, and uses nothing in between. Android woke it only because the test told it to |
| | Plugged in while it recorded behind another app, with work waiting. Also on the real phone | Keeps the microphone, and goes on with the work afterwards |
| | `scripts/torture-recording.sh`, and five minutes of `scripts/stress-recording.sh` with calls, videos, flight mode and power saving | All good. 304 seconds went by and 307 are saved. Never muted |
| **Mac** (M3, macOS 26.6.2) | `scripts/check-mac.sh`, adding pictures and handing over in the installed app, and nearly three hours of recording | See [MAC.md](MAC.md#results) |
| **Relay** | Automatic tests, with a stand-in for Google | Pictures and names arrive, and a picture that fails holds up nothing |

## What was not tested

- **A whole class with the screen off on a real phone.** The longest stretch was half an hour.
- **The light background work on a Mac**, and how long the battery of a phone lasts.
- **Sending** in a chat app, and what the answer looks like.
- **Real voices, a real class and a real call**, on any device.
- **Real Wi-Fi, Tailscale and the relay with Google** itself.
- **An incoming phone call** during a recording on a real phone.
- **The Mac with a person at it**, and with the fixes above.
- **Phones other than the OnePlus**, and other camera apps than its own.
