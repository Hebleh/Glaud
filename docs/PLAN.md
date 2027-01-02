# Plan

## How it works

Record → transcribe on the device → label speakers → summarize, in one of these ways:

- **By export:** hand the instructions and the transcript, or the recording itself, to Gemini, ChatGPT or Claude. This is expected to be the usual way.
- **Locally**, with one model chosen for each kind of device.
- **With your own bigger model**, on a server such as LM Studio.
- **On another computer**, which gets the recording directly or through a relay.

Photos, screenshots and notes from meanwhile go to the moment where they belong, and along to wherever the summary is made.

Classes come first and meetings second. That means quiet, distant voices, long recordings, and devices that are busy with other things.

**The baseline is the recording and its transcript.** Losing a recording is not acceptable, neither during a class nor afterwards. Everything else may fail without touching them.

## Decisions

| Area | Choice | Why |
|---|---|---|
| App | Kotlin + Compose Multiplatform | One codebase for phone, Mac and Windows. |
| Recording format | 16 kHz mono Ogg Opus, written one page per second and forced to the disk every 5 seconds | About 14 MB an hour. If the app dies, only the last second is lost, and a damaged file still plays. |
| Recording and writing | Two threads with room for 10 minutes of sound between them. The microphone is opened again if it fails | A slow or stuck disk cannot cost any sound. |
| A full disk | A reserve file is given up, so the recording can continue and close properly | Phones fill up during a class without anyone noticing. |
| When the app dies | It starts again and continues the same recording. On computers a small helper watches over it. If Android does not allow it, Glaud asks for a tap, and again every few minutes | A crash costs about 2 seconds instead of the rest of the class. |
| Quitting | Refused while recording. Stopping comes first. Force Quit on a Mac ends the recording properly | Cmd+Q, the Dock and logging out of a Mac would end a class by accident. |
| Updates on a Mac | `scripts/install-mac.sh` signs every build with the same certificate, which each Mac makes for itself | macOS ties the permission for the microphone to the signature. An update without it can leave Glaud with nothing but silence. |
| Updates on the phone | The computers of the same owner share one key, in a file outside the repository, see [DEVELOPING.md](DEVELOPING.md#the-phones-key) | Android only accepts updates with the key of the first installation, and removing the app would delete its recordings. |
| A hidden window on a Mac | Glaud asks macOS not to slow it down, and keeps 20 seconds of sound in reserve | App Nap can delay a hidden app by seconds. |
| When no sound comes in | The phone says so within 10 seconds and computers within 25, and again every 3 minutes. The phone vibrates like an alarm, computers show it in the tray, on a Mac the icon in the Dock also jumps, and the transcript notes what is missing | In class the phone is on silent and nobody looks at it. Notifications can be switched off, and macOS hides them while the screen is shared. |
| Phone settings that could stop a recording | A red card on the first screen, and a warning within a second if it happens while recording | Android does not tell the app that it has been restricted. |
| Starting on the phone | In the app. There is no tile in Quick Settings, on purpose | A new tile moves all the others, and people press those by habit. The owner does not want one. |
| Which microphone | The phone's own, unless another one is plugged in before starting. On a Mac, classes use its own instead of AirPods, and the card shows the name | Earphones would record a pocket, or whoever wears them, instead of the professor. |
| Continuing a recording | Whatever goes wrong with the new part, everything saved before stays | It must never be a risk to press Continue. |
| Second copy | The phone also keeps every recording in `Recordings/Glaud`, on by default. Only a longer version replaces it | Survives uninstalling the app and damage to the original. |
| Deleting | Goes to a bin for 30 days. Emptying it sooner asks first, and a running recording cannot be deleted | Mistakes happen in a hurry. |
| A recording on two devices | The one that made it can continue it. The other never replaces a longer version with a shorter one | Otherwise both could go on separately, and one would overwrite the other. |
| Quiet voices | Up to 36 dB of boost before transcription. It follows the voice within a few seconds, counted in decibels, and begins anew after every gap. Until somebody has spoken, it listens a second ahead, and does not take the tap on **Record** for the voice. The saved audio is left as recorded | The original can always be processed again. Something loud, such as a bump against the table or a device that was nearer, must not hide a quiet professor. And if the first words stay quiet, the recognizer misses the first sentence. |
| Speech to text | Parakeet TDT 0.6B v3 int8 through sherpa-onnx, in chunks of 24 s at most, saved as it goes | On longer chunks the model dropped the opening words. After an interruption it carries on where it was. |
| Speakers | Speech is cut at pauses, at the end of a sentence, and after 4 seconds at the latest, and each piece gets a voiceprint from WeSpeaker. Alike ones belong to the same person. Voices heard for under 20 s join the closest main speaker unless clearly different | That takes a tenth of the time of the usual way, which looks at every moment ten times with a second model, and it is as good. Voiceprints let Glaud recognize people later. |
| Who is who | A name that was found by voice is looked up when a transcript is read. Only what the user said about a recording is saved in it. A tap on a name while that person talks is enough to learn a voice | A new or corrected name counts at once, also for older recordings, and nobody has to record a sample. [More](FOLDERS.md#who-is-speaking) |
| Export | Phones hand the text, files or the sound straight to the chat app. Computers copy them and open its website | On a phone, the keyboard's paste button cut off long texts, and with them the instructions. The sound still works when transcription does not. Needs no API keys. |
| What each chat app gets | A text file with the pictures next to it. The Gemini app gets one PDF with everything in place | Gemini drops every file but the pictures, without a word. What each app really does is in [PICTURES.md](PICTURES.md#what-each-chat-app-gets). |
| Folders | One for each class. It has the number of the user's group, the people, and the names and terms. Every recording in it keeps a copy of all that | Whoever opens a class and presses Record has named and sorted the recording already. With the copy, whatever works on a recording needs nothing else, also on another device, and the folders can be put together again if their file is damaged. |
| Notes | A note belongs to the moment when the user begins to type, and stands there in the text that a model gets | That moment is what it is about. In a list at the end, "ask about this" would mean nothing. |
| Pictures | They go to the moment when they were taken, in whichever recording was running then. Glaud says so when it has to guess, and they can be moved | Nobody has time to sort pictures during a class. |
| Two recordings of one class | A new recording is made out of both, and then one transcript. The one that was opened counts where both have sound. The two go to the bin. [More](DROPS.md) | If the phone drops out, people go on with whatever is at hand. With one transcript, the speakers and the summary fit across the gap, and nothing can happen to the two originals. |
| Clock times | A recording notes what the clock said at the start, and after each pause and gap | Otherwise every picture after a pause would be in the wrong place. |
| Taking photos | The phone's own camera app | The best pictures of a distant board, and a crash in it cannot reach the recording. |
| What is kept of a picture | At most 2,560 points wide or high, without anything hidden in it, such as the place | Small enough to send anywhere, and still readable. |
| Names | A recording is called like its folder. One without a folder needs a name as soon as something is shared, and the folders from the same time of the week are offered first | Files are called after the recording, and the same class comes back every week. |
| Names and terms | They belong to a folder, so every recording in it has them. When the transcript is there, Glaud listens a second time, now for these words, and takes over nothing else. Chat apps get the list, too, and a model on the device only the words of it that came up | The speech model can listen for words from the start, but then it leaves out others, up to a fifth of the text. This way, a list can only make a transcript better, and one without a list is written exactly as before. [What it brings](#names-and-terms) |
| Local summaries | Two models, and Glaud picks one: Qwen3.5 9B where there is enough memory and a chip that is fast enough, otherwise Qwen3.5 4B. Whichever is on the device is kept and used | Tested against ten others, see [localModels](../localModels/README.md). What a graphics driver reports can change from one start to the next, and must not cost a download of 5 GB. |
| Local models are optional | A module of their own, which the app finds when it is first needed. The app also builds and works without it | Whatever goes wrong there cannot reach a recording or a transcript, and someone else can work on it separately. |
| Structure | The base app is sorted into parts with a fixed order, and a part only uses the ones above it. `StructureTest` reads that order from [MAP.md](MAP.md) | Something new, or a fix, must not break anything else, and recording least of all. |
| Order of work | Recordings, then the text, then speakers, then summaries. The text is saved before the speakers are added, and a phone gets it back from the computer right then | Whatever comes later may fail, get stuck or take long without holding up the text. |
| Engine | The official llama.cpp server, packaged and pinned, run as a separate program | Works out of the box on all three, and a crash cannot reach the recording. |
| Tasks and deadlines | Asked for separately from the summary | Models overlooked a deadline that was mentioned in passing. |
| Pictures in a local summary | Glaud adds those that the model did not mention, with what was being said | The model is asked to mention them, and left out all three in the first try. |
| Dates for the calendar | The chat app lists what was confirmed, and asks before it adds anything. Glaud only gives it the instructions and the dates of the next seven days | The chat app can already use the owner's calendar, and understands what people mean in every language. Until 30 December 2026, Glaud looked for meetings itself, with 570 lines of rules that only knew English and missed one in ten. [More](FOLDERS.md#dates-for-your-calendar) |
| Own models | Any server with an OpenAI-compatible API. With LM Studio, Glaud also loads the model with enough context and unloads it afterwards | A PC with a big graphics card gives far better summaries. |
| Model delivery | Download on first use, checked against a pinned hash | Too large to ship inside the app. |
| Computer sound | Small Rust helper using cpal: WASAPI loopback on Windows, Core Audio tap on macOS 14.6+ | Java cannot reach either API. One program covers both. The Mac uses a newer version of cpal, because the released one records a USB headset's microphone instead of the call. |
| Nothing heard from the computer | Shown while recording, and one notification after a minute. On a Mac, Glaud starts to listen again after half a minute of nothing but silence | A Mac that was refused the permission sends silence instead of an error, so half a call could be missing without anyone noticing. Once in 51 tries, it also did that with the permission. |
| Notifications on Windows | Straight to Java's icon in the tray | Compose has a way of its own, but that drops whatever comes before its icon is ready, such as the message after a crash. |
| Notifications on a Mac | Through the newer interface of macOS, with a few lines of Objective-C in `native/notify`. Only when Glaud runs without being packaged, Java shows them in its own way | Java only knows the interface from before 2018. Once an app has used the newer one, macOS refuses the old one for good, without an error. That happened on the first Mac. This runs inside Glaud, so it first makes sure that macOS will not end Glaud for asking. |
| When to record it | On for meetings, off for classes, switchable per recording type | Otherwise a video or game running during a lecture would end up in it. |
| Between devices | HTTPS with a pinned certificate and a token, both carried by the pairing code | Safe on networks nobody controls, such as school Wi-Fi. No account or server. |
| Folders and voices on two devices | A device that sends its recordings also sends all folders and voices that it knows, and gets back what the computer knows. The later version of a folder counts, people come together from both, and whatever is deleted or renamed leaves a trace | No server decides who is right. Without the trace, everything deleted would come back from the other device. [What does not work](FOLDERS.md#on-two-devices) |
| Finding the computer | Every address known at pairing, then local discovery, then the relay | Works on any network. |
| Relay | A script in the user's own Google account, with files encrypted on the device | Free, no server to run, and school Wi-Fi does not block Google. See [RELAY.md](RELAY.md). |
| If the computer stays away | The phone makes its own transcript after a while. The computer still gets its turn | There is always a transcript to work with. |
| Processing | Pauses while recording | Recording always gets the device's full attention. |
| In the background | Text and speakers take two threads, on every device, whether Glaud is open or not. Their priority is low on a phone, for one of the two on Windows, and [cannot be set on a Mac](#light-in-the-background). Summaries are written after a tap. A computer can also start them by itself, but that is off until somebody turns it on | It has to be light, or the phone gets warm, the battery does not last the day, and OxygenOS suggests to restrict Glaud. Rules for the charger, the battery and the temperature were tried and taken out again, because each one needed the next. |
| Unfinished work | `transcript.partial` has the words so far. After a crash or a recording in between, it goes on from there. Speakers start over, because they take a minute or two | One file says what is unfinished. |

## Status

| Part | State |
|---|---|
| Phone recorder | On emulators, with nothing missing: 65 minutes with the screen off, and 27 minutes of browsing, videos, maps, photos, split screen, rotating, power saving, flight mode, ringing and swiping Glaud away. Also survives being killed, crashing, a full memory, a full storage and uninstalling. On a real phone about three hours in nine recordings. 75 minutes of them were in one go, with the screen off for most of the time. Nothing is missing, not even after a force stop, except 6 seconds in which the phone filmed. The version of 1 January went on by itself after a crash, with a second missing, and **Continue recording** works on the lock screen. **No real class yet, no whole one with the screen off all the time, and nobody knows how long the battery lasts** |
| Windows app | Recorded ten minutes as a class and ten as a meeting with a real microphone, to the second. In a minute of a meeting, every sample of the computer's own sound that could be traced was in place. Continues within 2 seconds when killed, and finishes the recording when Windows shuts down. `scripts/check-windows.py` checks most of it without a person. Recording in the tray takes about 1% of one processor core. **No real class or call yet** |
| Mac app | An earlier version recorded nearly three hours with nothing missing, and an hour of a pretend call. This one went through a simulated class of 51 minutes with a crash, a closed lid and a sudden end, and a pretend call of half an hour. It lost what its gaps say and nothing else. It passes all automatic checks, continues within 2 seconds when killed, and takes about 4% of one processor core while it records. Its own microphone was only tried for a minute, with a computer voice from its speakers. **No real class or call yet**, and nobody has listened to a recording. What is left is in [MAC.md](MAC.md) |
| Transcripts and speakers | Work on Windows, on a Mac and on a real phone, where 49 minutes became text in four and a half. The new way to tell speakers apart works on all three, on the phone also with a whole lecture |
| Folders, notes, who is who | Work on a Mac, on Windows and on a real phone, with made-up classes and computer voices. **Not tried with real voices** |
| Dates for the calendar | Only tried on the PC, with a small model (Gemma 4 12B) in place of a chat app and 69 made-up conversations. Of 43 agreed meetings, 29 were listed with the right day and time, 2 with a wrong one, and 12 not at all, because a model of that size often leaves out the end of a summary. None of the 16 that stayed open was listed. **Not tried in a real chat app** |
| Names and terms from a list | Work on a Mac, on Windows and on a real phone. With real voices they help less than with computer voices, see [below](#names-and-terms) |
| Pictures and names | Work on a real phone, on a Mac and on Windows, during a recording and afterwards |
| Export to chat apps | On a real phone, the apps of Gemini, ChatGPT and Claude get everything, up to the Send button. On a page made for that, Chrome and Edge on Windows get every file byte for byte, and so do Chrome and the engine of Safari on a Mac. **Nothing has been sent yet**, and nobody has pasted several files into the real websites |
| Local summaries | Work on Windows and on a Mac with 16 GB, where a 49-minute lecture takes about 3 minutes and the memory stays free. The OnePlus 15 does the same lecture in under four, on the part of its chip made for such models, and gets 5 °C warmer. **Not tried on any other phone** |
| Own models | Works with LM Studio on the PC, including loading and unloading |
| Phone to computer | Works between a real phone and a Mac over a cable, also when the connection breaks in the middle, and between the emulator and the PC. On a Mac, a second copy of the app handed over a class of 51 minutes through the address of its Wi-Fi, also when the Mac was away at first. This version and older ones understand each other, which was tried with two programs on one Mac. A real phone and the PC have shared folders, people, voices and notes over a cable, both ways. **Not tried on real Wi-Fi or Tailscale** |
| Relay | Works against a stand-in for Google, from the PC and the emulator, also when the connection keeps failing. **Not tried on Google itself** |

### Measurements

Taken on the Windows PC at the lowest priority, with other work running, so an idle PC should be faster. Recordings and references are public: MIT OpenCourseWare 7.016 lecture 5 and the AMI Meeting Corpus.

| Recording | Words wrong | Speakers |
|---|---|---|
| Real 49-minute biology lecture, professor's own microphone | 5.9% | Professor, a video played in class and one student |
| 8 minutes of it | 6.5% | 1, correct |
| The same 8 minutes as if from the back of the room: 34 dB quieter, with echo and noise | 7.5% | 1, correct |
| Three real meetings of 14 to 25 minutes, one microphone on the table | 23 to 26% | See below |

**The first words of a quiet voice** were often lost until 1 January 2027, because Glaud only raised the voice once it had heard some of it. This is from 35 pieces of that lecture, each 8 seconds long, cut in the middle of a sentence and made 41 dB quieter:

| What a piece begins with | First words that are missing, before → now | All words that are wrong, before → now |
|---|---|---|
| The voice | 51 → **14** | 10.7 → **6.8%** |
| A tap, such as the one on **Record** | 50 → **17** | 11.6 → **4.0%** |
| A tap after a third of a second | 91 → **15** | 17.5 → **6.9%** |

**Up to half a percentage point is chance.** The versions from before and after that change raise the whole lecture alike after its first half minute, to within 0.003 dB, and still 5.5% and 5.9% of the words came out wrong. So only compare versions with several recordings.

About half of the lecture "errors" are repeats and false starts that the captions leave out. The rest are mostly rare technical words, such as "exergonic" heard as "hexagonic". Summaries often correct these, and search looks for similar spellings. Misheard names stay wrong without [a list](#names-and-terms): "Cima" became "SEMA" in a summary. In meetings, most errors are words lost when people talk over each other.

**Speakers:** in four real meetings with four people each, about 80% of the words are credited to the right person:

| | Until 25 December, the usual way | 25 December, a tenth of the time | Now, also cut at the end of a sentence |
|---|---|---|---|
| ES2004a, 17 minutes | 79.5% | 76.6% | 78.5% |
| TS3003a, 25 minutes | 85.5% | 84.9% | 86.0% |
| EN2002a, 36 minutes | 72.1% | 67.5% | 73.7% |
| **Average** | **79.0%** | **76.3%** | **79.4%** |
| IS1009a, 14 minutes, never used to tune anything | | 77.8% | 82.5% |

- Glaud finds five or six people in these meetings, but the extra ones say little. In the lecture it finds the professor and one more voice.
- An hour of a recording takes about a minute on this PC.
- **People often answer without a pause**, so speech is also cut at the end of a sentence. In made-up talks between four computer voices, that raised the words with the right person from about 82% to 99% and more, see [FOLDERS.md](FOLDERS.md#who-is-speaking).
- **One person can start out as two voices**, which only turn out to be alike once there is more of both. So Glaud compares the voices with each other once more at the end. Without that, the person who did most of the talking in TS3003a became two, and the result fell to 72.5%.

Summaries are covered in [localModels](../localModels/README.md).

On a MacBook Air with an M3, only computer voices have been measured, which are easier than real ones: at most 2.4% of the words wrong. An hour of speech became text in 2 to 3 minutes, and its speakers took a little over 2 minutes more. The other results from that Mac are in [MAC.md](MAC.md#results).

### Names and terms

Sixteen sentences full of names and technical terms, spoken by computer voices on a Mac. Between them were ordinary ones with words that sound alike, such as "see more" for "Cima":

| | Listed words that are right | All words that are wrong |
|---|---|---|
| Without a list | 14 of 35 | 5.8% |
| With a list of 29 | 26 of 35 | 3.1% |

- **Long technical terms often stay wrong**, such as "zwitterion" or "Michaelis Menten". The chat app still learns how to spell them.
- **A model on the device only gets the terms that came up.** With the whole list of 81, the summary of a real lecture explained all 63 that nobody had said, such as "Heisenberg: Physicist mentioned in passing". It was so long that the rest was cut off. A larger model in place of a chat app, Gemma 4 12B, mentioned none of those 63, so chat apps keep the whole list.
- **It takes time:** the second look at the sound takes about as long as the first. The usual transcript is there before it starts. On a real phone, **Transcribe again** took 35 seconds for a class of two minutes, and the phone did not get warmer.

With real voices the list helps less. On the PC, with 81 terms:

| | Listed words that were said | Right without a list | Right with it |
|---|---|---|---|
| Four computer voices of Windows | 116 | 65 | 83 |
| 25 minutes of a real professor | 67 | 52 | 56 |
| The same from far away, a part of it | 12 | 5 | 5 |

**A wrong word can turn into a term, but rarely.** In 81 minutes of real recordings in which hardly any of these terms come up, that happened twice. With more weight on the list it was nine times, and with even more, a whole sentence turned into nothing but terms. So Glaud keeps the weight low, and only takes over a word that is exactly one of the terms.

Listening for the words right from the start would be quicker. But the more weight the list gets, the more the model leaves out. In the difficult sentences, 12% of the words were wrong without a list, 8% with the lowest weight, and 21% with the highest. By only taking over words from the list, it is 8% with any weight. The model follows four possible texts at a time. With eight, two or three more of the 35 were right, but it took longer, and with a higher weight the first wrong words turned up.

On the OnePlus 15, the 81 terms and the speakers of the 49-minute lecture took seven minutes together. It found the same two people as the PC.

### Tasks that went missing

An earlier version of this page said that the first summaries covered the lecture's main points. They had missed the homework: both said that no assignments were mentioned, although the professor had set two. That is why tasks are now asked for separately.

### Light in the background

| | Before 25 December | Now |
|---|---|---|
| Phone, writing the text | 3.7 of its 8 cores, together with the speakers for 27 minutes. 38 °C and a warning from OxygenOS | 1.8 cores at a low priority. 49 minutes of a lecture take four and a half, at 33 °C with the screen off |
| Phone, the terms and speakers of that lecture | | 1.8 to 2.1 cores for 7 minutes, in the background. It went from 33 to 36 °C, on the charger |
| Phone, a summary of that lecture, which only starts with a tap | | 0.6 of one core and the chip for such models, for 3 minutes and 47 seconds. From 34 to 39 °C |
| Phone, recording with the screen off | | 6% of one core, which runs at about a fifth of its speed meanwhile. In 75 minutes, most of them with the screen off, the phone cooled down from 37 to 32 °C. By Android's estimate for the version of 25 December, it takes 0.7% of the battery an hour |
| Phone, recording with Glaud open | | 11% of one core |
| Phone, nothing to do | | Nothing |
| Windows, recording with the window closed | | 0.6% of one core, and 1.5 to 3% next to a game that keeps the whole processor busy |
| Windows, recording a voice with the window open, next to that game | 41% of one core, until 1 January | 7 to 9%, with a window that the processor draws and not the graphics card |
| Mac, recording with the window closed | | About 4% of one core, nearly always one of the slow, efficient ones. 4 milliwatts |
| Mac, recording with the window open | 32% of one core, until 1 January | 13% |
| Mac, writing the text of an hour | 4 threads for 3 minutes | 2.0 cores for 2 to 3 minutes |
| Mac, finding its speakers | 9 minutes | 2.0 cores for a little over 2 minutes |
| Mac, nothing to do | | 0.5% of one core |

Not measured yet: how long the battery of a phone really lasts.

**On a Mac, this work has the usual priority.** Java ignores the priority of a thread there. Two threads turned out to be light enough without it, so nothing was added. On a MacBook Air with an M3, while it wrote the text and found the speakers of an hour:

- It took 9.6 watts for less than 4 minutes, which is about 1% of the battery. The processor went from 45 to 66 °C, and macOS never reported heat.
- Whatever draws the screen woke up as punctually as before. Only heavy calculations in other programs got slower: by 11% on one core, and by 21 to 34% on all eight.

**Only the level meter moves while it records.** An animation in it once had the whole window drawn sixty times a second, for as long as the class took. Now the loudness is apart from everything else, and the meter draws itself ten times a second. The rest of the window changes once a second.

**A window that nobody sees costs nothing.** Compose, which draws the screens, goes on with that behind another app, a locked screen, and even in a window that was closed, whenever something on them changes. During a recording, that is every second. If the phone also has an accessibility service, such as Link to Windows, the main thread of Glaud worked nine times as much as without a window. Since 27 December, the screens only follow a value while someone can see them, and `StructureTest` makes sure of that.

If it ever has to be lighter on a Mac, this was tried. Asking macOS for a lower quality of service, with `pthread_set_qos_class_self_np`, works for the thread that calls the speech model, but the model starts a second one that keeps the usual priority. So it takes a single thread to be gentle: 4 watts, 8% slower for others at most, and nearly twice the time. On Windows it is the same: one of the two threads has the lowest priority, and the one that the model starts has the usual one. That is one processor core at most, so nothing was added there either.

## Next

The exact state and all open steps are in [HANDOVER.md](HANDOVER.md). The big ones:

1. Record a whole class on the OnePlus 15 while using other apps, in the folder of that class, with a few photos of the board, a few notes, and a tap on each name. Done when it has no gaps, every sentence has the right name, and a chat app has put every picture and note in the right place.
2. Do what is left in [MAC.md](MAC.md), including a call.
3. Pair the phone with a computer over real Wi-Fi, and over Tailscale.
4. Set up the relay with a real Google account, and send a recording from school Wi-Fi.
5. Record one class on two devices, and [combine them](DROPS.md#going-on-with-another-device).
6. Follow the list for the summary models in [localModels](../localModels/README.md#what-to-try-next).

## Known limits

- **Background recording.** OxygenOS may stop apps even when they follow Android's rules. An hour went well. If it suggests to restrict Glaud, say no, or nothing is recorded once another app is in front.
- **Restarts.** After a phone restarts, Android requires a tap before the microphone can be used. After a force stop, the app has to be opened.
- **Updates.** Installing a new version ends a running recording, and continuing it takes a tap.
- **One microphone.** Android gives it to an answered call, a video being filmed or a voice assistant, and Glaud gets silence until they are done. The other way round, other apps get silence while Glaud records.
- **Phone calls.** Android does not let apps record call audio. Import files from the phone's own call recorder instead.
- **Laptop lid.** Closing it stops the sound. The gap is noted in the transcript. A MacBook turns its own microphone off even when an external screen keeps it awake.
- **Calls through loudspeakers.** The microphone hears the other side as well, slightly late. Headphones avoid this.
- **Six-hour limit.** Android allows background processing for six hours a day. Unfinished work continues when the app is opened.
- **A PC without a graphics card of its own**, or with one that has less than 6 GB, gets the smaller summary model. Nobody has tried it on such a computer yet.
- **Speakers can be mixed up**, above all people who sound alike, sit far away or talk at the same time. Names from voices are a guess, and one tap corrects them.
- **Dates for the calendar** come from a machine that wrote down what it heard, and from the chat app that read it. Look at them before you say yes.
- **Folders, voices and notes on two devices** have a few limits, see [FOLDERS.md](FOLDERS.md#on-two-devices).
- **Pictures** do, too, see [PICTURES.md](PICTURES.md#known-limits).
- **Consent.** Recording laws and school rules vary, and some places need everyone's agreement.
