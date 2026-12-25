# Plan

## How it works

Record → transcribe on the device → label speakers → summarize, in one of these ways:

- **By export:** hand the instructions and the transcript, or the recording itself, to Gemini, ChatGPT or Claude. This is expected to be the usual way.
- **Locally**, with one model chosen for each kind of device.
- **With your own bigger model**, on a server such as LM Studio.
- **On another computer**, which gets the recording directly or through a relay.

Photos and screenshots taken meanwhile go to the moment where they belong, and along to wherever the summary is made.

Classes come first and meetings second. That means quiet, distant voices, long recordings, and devices that are busy with other things.

**The baseline is the recording and its transcript.** Losing a recording is not acceptable, neither during a class nor afterwards. Everything else may fail without touching them.

## Decisions

| Area | Choice | Why |
|---|---|---|
| App | Kotlin + Compose Multiplatform | One codebase for phone, Mac and Windows. |
| Recording format | 16 kHz mono Ogg Opus, written one page per second and forced to the disk every 5 seconds | About 14 MB an hour. If the app dies, only the last second is lost, and a damaged file still plays. |
| Recording and writing | Two threads with room for 10 minutes of sound between them. The microphone is opened again if it fails | A slow or stuck disk cannot cost any sound. |
| A full disk | A reserve file is given up, so the recording can continue and close properly | Phones fill up during a class without anyone noticing. |
| When the app dies | It starts again and continues the same recording. On computers a small helper watches over it | A crash costs about 2 seconds instead of the rest of the class. |
| Quitting | Refused while recording. Stopping comes first. Force Quit on a Mac ends the recording properly | Cmd+Q, the Dock and logging out of a Mac would end a class by accident. |
| Updates on a Mac | `scripts/install-mac.sh` signs every build with the same certificate, which each Mac makes for itself | macOS ties the permission for the microphone to the signature. An update without it can leave Glaud with nothing but silence. |
| Updates on the phone | The computers of the same owner share one key, in a file outside the repository, see [DEVELOPING.md](DEVELOPING.md#the-phones-key) | Android only accepts updates with the key of the first installation, and removing the app would delete its recordings. |
| A hidden window on a Mac | Glaud asks macOS not to slow it down, and keeps 20 seconds of sound in reserve | App Nap can delay a hidden app by seconds. |
| When no sound comes in | The phone says so within 10 seconds and computers within 25, and again every 3 minutes. The phone vibrates like an alarm, computers show it in the tray, on a Mac the icon in the Dock also jumps, and the transcript notes what is missing | In class the phone is on silent and nobody looks at it. Notifications can be switched off, and macOS hides them while the screen is shared. |
| Phone settings that could stop a recording | A red card on the first screen, and a warning within a second if it happens while recording | Android does not tell the app that it has been restricted. |
| Which microphone | The phone's own, unless another one is plugged in before starting. On a Mac, classes use its own instead of AirPods, and the card shows the name | Earphones would record a pocket, or whoever wears them, instead of the professor. |
| Continuing a recording | Whatever goes wrong with the new part, everything saved before stays | It must never be a risk to press Continue. |
| Second copy | The phone also keeps every recording in `Recordings/Glaud`, on by default. Only a longer version replaces it | Survives uninstalling the app and damage to the original. |
| Deleting | Goes to a bin for 30 days. Emptying it sooner asks first, and a running recording cannot be deleted | Mistakes happen in a hurry. |
| A recording on two devices | The one that made it can continue it. The other never replaces a longer version with a shorter one | Otherwise both could go on separately, and one would overwrite the other. |
| Quiet voices | Up to 36 dB of boost before transcription. The saved audio is left as recorded | The original can always be processed again. |
| Speech to text | Parakeet TDT 0.6B v3 int8 through sherpa-onnx, in chunks of 24 s at most, saved as it goes | On longer chunks the model dropped the opening words. After an interruption it carries on where it was. |
| Speakers | pyannote segmentation and WeSpeaker voiceprints. Voices heard for under 20 s join the closest main speaker unless clearly different | Runs in the same library, and voiceprints let Glaud recognize people later. Without the 20 s rule, one real meeting came out with 16 speakers instead of 4. |
| Export | Phones hand the text, files or the sound straight to the chat app. Computers copy them and open its website | On a phone, the keyboard's paste button cut off long texts, and with them the instructions. The sound still works when transcription does not. Needs no API keys. |
| What each chat app gets | A text file with the pictures next to it. The Gemini app gets one PDF with everything in place | Gemini drops every file but the pictures, without a word. What each app really does is in [PICTURES.md](PICTURES.md#what-each-chat-app-gets). |
| Pictures | They go to the moment when they were taken, in whichever recording was running then. Glaud says so when it has to guess, and they can be moved | Nobody has time to sort pictures during a class. |
| Clock times | A recording notes what the clock said at the start, and after each pause and gap | Otherwise every picture after a pause would be in the wrong place. |
| Taking photos | The phone's own camera app | The best pictures of a distant board, and a crash in it cannot reach the recording. |
| What is kept of a picture | At most 2,560 points wide or high, without anything hidden in it, such as the place | Small enough to send anywhere, and still readable. |
| Names | Asked for when something is shared without one. Earlier names are offered, those from the same time of the week first | Files are called after the recording, and the same class comes back every week. |
| Local summaries | One model per device: Gemma 4 E4B on the phone, Ternary Bonsai 27B on computers | Tested against ten others, see [localModels](../localModels/README.md). |
| Local models are optional | A module of their own, which the app finds when it is first needed. The app also builds and works without it | Whatever goes wrong there cannot reach a recording or a transcript, and someone else can work on it separately. |
| Order of work | Recordings, then the text, then speakers, then summaries. A phone gets its text back before the computer goes on with the rest | Telling speakers apart takes three to four times as long as the text, and a slow or stuck summary must never hold it up. |
| Engine | The official llama.cpp server, packaged and pinned, run as a separate program | Works out of the box on all three, and a crash cannot reach the recording. |
| Tasks and deadlines | Asked for separately from the summary | Models overlooked a deadline that was mentioned in passing. |
| Pictures in a local summary | Glaud adds those that the model did not mention, with what was being said | The model is asked to mention them, and left out all three in the first try. |
| Own models | Any server with an OpenAI-compatible API. With LM Studio, Glaud also loads the model with enough context and unloads it afterwards | A PC with a big graphics card gives far better summaries. |
| Model delivery | Download on first use, checked against a pinned hash | Too large to ship inside the app. |
| Computer sound | Small Rust helper using cpal: WASAPI loopback on Windows, Core Audio tap on macOS 14.6+ | Java cannot reach either API. One program covers both. The Mac uses a newer version of cpal, because the released one records a USB headset's microphone instead of the call. |
| Nothing heard from the computer | Shown while recording, and one notification after a minute | A Mac that was refused the permission sends silence instead of an error, so half a call could be missing without anyone noticing. |
| When to record it | On for meetings, off for classes, switchable per recording type | Otherwise a video or game running during a lecture would end up in it. |
| Between devices | HTTPS with a pinned certificate and a token, both carried by the pairing code | Safe on networks nobody controls, such as school Wi-Fi. No account or server. |
| Finding the computer | Every address known at pairing, then local discovery, then the relay | Works on any network. |
| Relay | A script in the user's own Google account, with files encrypted on the device | Free, no server to run, and school Wi-Fi does not block Google. See [RELAY.md](RELAY.md). |
| If the computer stays away | The phone makes its own transcript after a while. The computer still gets its turn | There is always a transcript to work with. |
| Processing | Pauses while recording | Recording always gets the device's full attention. |
| In the background | Two threads at a low priority, unless someone has Glaud in front of them. A phone on battery only writes the text, and a laptop keeps speakers and summaries for the charger too. They also wait while the phone's battery has 38 °C, and everything waits at 42 °C, with a low battery or with power saving. A tap on "Do it now" does not wait | It has to be light, or the phone gets warm, the battery does not last the day, and OxygenOS suggests to restrict Glaud. |
| Work that has to wait | Android wakes Glaud up on the charger, 15 minutes later at the earliest, and it goes on where it was | By then Android has put the app to sleep or closed it. |

## Status

| Part | State |
|---|---|
| Phone recorder | On emulators, with nothing missing: 65 minutes with the screen off, and 27 minutes of browsing, videos, maps, photos, split screen, rotating, power saving, flight mode, ringing and swiping Glaud away. Also survives being killed, crashing, a full memory, a full storage and uninstalling. On a real phone nearly two hours in seven recordings, an hour of them in one go. Nothing is missing, not even after a force stop, except 6 seconds in which the phone filmed. **Never more than half an hour with the screen off yet, and the lighter version has only recorded for a minute at a time on it** |
| Windows app | Recorded ten minutes as a class and ten as a meeting with a real microphone, to the second. In a minute of a meeting, every sample of the computer's own sound that could be traced was in place. Continues within 2 seconds when killed, and finishes the recording when Windows shuts down. `scripts/check-windows.py` checks most of it without a person. Recording in the tray takes about 1% of one processor core. **No real class or call yet** |
| Mac app | Earlier version: recorded nearly three hours with nothing missing, and an hour of a pretend call. Continues within 2 seconds when killed. **No real class or call yet**, and nobody has listened to a recording. The new background rules have not been measured on a Mac. What is left is in [MAC.md](MAC.md) |
| Transcripts and speakers | Work on Windows, on a Mac and on a real phone. Old version on a real phone: 29 minutes became text in 2 minutes, and had speaker labels after 11 |
| Pictures and names | Work on a real phone, on a Mac and on Windows, during a recording and afterwards |
| Export to chat apps | On a real phone, the apps of Gemini, ChatGPT and Claude get everything, up to the Send button. On Windows, Chrome and Edge get every file byte for byte, on a page made for that. **Nothing has been sent yet**, and nobody has pasted several files into the real websites |
| Local summaries | Work on Windows. On the emulator the engine ran with a tiny model. On a Mac with 16 GB, a 29-minute lecture takes 6 minutes, but the memory gets tight. **Not tried on a phone** |
| Own models | Works with LM Studio on the PC, including loading and unloading |
| Phone to computer | Works between a real phone and a Mac over a cable, also when the connection breaks in the middle, and between the emulator and the PC. **Not tried on real Wi-Fi or Tailscale** |
| Relay | Works against a stand-in for Google, from the PC and the emulator, also when the connection keeps failing. **Not tried on Google itself** |

### Measurements

Taken on the Windows PC at the lowest priority, with other work running, so an idle PC should be faster. Recordings and references are public: MIT OpenCourseWare 7.016 lecture 5 and the AMI Meeting Corpus.

| Recording | Words wrong | Speakers |
|---|---|---|
| Real 49-minute biology lecture, professor's own microphone | 5.8% | Professor, a video played in class and one student |
| 8 minutes of it | 6.0% | 1, correct |
| The same 8 minutes as if from the back of the room: 34 dB quieter, with echo and noise | 8.0% | 1, correct |
| Three real meetings of 14 to 25 minutes, one microphone on the table | 23 to 27% | 5 found each time, 4 present. 81 to 88% of words credited correctly |

About half of the lecture "errors" are repeats and false starts that the captions leave out. The rest are mostly rare technical words, such as "exergonic" heard as "hexagonic". Summaries often correct these, and search looks for similar spellings. Misheard names are not corrected: "Cima" became "SEMA" in a summary. In meetings, most errors are words lost when people talk over each other.

Transcribing the lecture with speaker labels took 16 minutes on the processor. Summaries are covered in [localModels](../localModels/README.md).

On a MacBook Air with an M3, only computer voices have been measured, which are easier than real ones: at most 2.9% of the words wrong. An hour of speech became text in 3 minutes, and had speaker labels after 12. Recording a call takes about 3% of one processor core. The other results from that Mac are in [MAC.md](MAC.md#results).

An earlier version of this page said that the first summaries covered the lecture's main points. They had missed the homework: both said that no assignments were mentioned, although the professor had set two. That is why tasks are now asked for separately.

### Light in the background

| | Before | Now |
|---|---|---|
| Real phone, writing the text | 3.7 of 8 cores, together with speakers for 27 minutes. 38 °C, and a warning from OxygenOS | 1.9 cores at a low priority. 20 minutes of a lecture take a minute and a half, and the phone stays at 36 °C |
| Emulated phone, writing the text | Not measured | 1 core, and nothing at all once it is done |
| Real phone on the charger, adding speakers | See above | 2 cores, 40 seconds for two and a half minutes |
| Windows PC, transcribing | 6 cores | 6 while the window is in use, and 2 after closing it |
| Windows PC, recording | Not measured | 1% of one core |

Recording alone took 2.5% of one core on the real phone. By Android's own estimate an hour of it needs 53 mAh, or 0.7% of the battery. 75 to 80% of the rest was telling speakers apart, because the model looks at every moment ten times. How long the battery really lasts can only be measured on a phone that is not plugged in, and nobody has done that yet.

## Next

The exact state and all open steps are in [HANDOVER.md](HANDOVER.md). The big ones:

1. Record a whole class on the OnePlus 15 while using other apps, with a few photos of the board. Done when it has no gaps, and a chat app has put every picture in the right place.
2. Do what is left in [MAC.md](MAC.md), including a call.
3. Pair the phone with a computer over real Wi-Fi, and over Tailscale.
4. Set up the relay with a real Google account, and send a recording from school Wi-Fi.
5. Measure the summary models on the phone, then follow the list in [localModels](../localModels/README.md#what-to-try-next).
6. Per-course word lists, so technical terms are recognized as they are spoken.

## Known limits

- **Background recording.** OxygenOS may stop apps even when they follow Android's rules. An hour went well. If it suggests to restrict Glaud, say no, or nothing is recorded once another app is in front.
- **Restarts.** After a phone restarts, Android requires a tap before the microphone can be used. After a force stop, the app has to be opened.
- **Updates.** Installing a new version ends a running recording, and continuing it takes a tap.
- **One microphone.** Android gives it to an answered call, a video being filmed or a voice assistant, and Glaud gets silence until they are done. The other way round, other apps get silence while Glaud records.
- **Phone calls.** Android does not let apps record call audio. Import files from the phone's own call recorder instead.
- **Laptop lid.** Closing it stops the sound. The gap is noted in the transcript. A MacBook turns its own microphone off even when an external screen keeps it awake.
- **Calls through loudspeakers.** The microphone hears the other side as well, slightly late. Headphones avoid this.
- **Six-hour limit.** Android allows background processing for six hours a day. Unfinished work continues when the app is opened.
- **A PC without a graphics card** gets the same 27B model as other computers, which is slow there.
- **Pictures** that were removed stay on a paired computer. The rest is in [PICTURES.md](PICTURES.md#known-limits).
- **Consent.** Recording laws and school rules vary, and some places need everyone's agreement.
