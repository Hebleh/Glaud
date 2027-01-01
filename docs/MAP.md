# Map

**Start here to find anything.** Every file of Glaud is on this page, in plain words. Search it for what you see in the app, such as "Recently deleted", and you get the code behind it. A test compares this page with what is really there, so it stays true.

| You want to | Go to |
|---|---|
| Know which page answers a question | [Pages](#pages) |
| See how the code is sorted, and what may use what | [The parts](#the-parts-of-shared) |
| Find the code for something | [Every file](#every-file) |
| Know what is tested, and where | [Tests](#tests) and [Scripts](#scripts) |
| Look at what Glaud has saved | [On the disk](#on-the-disk) |
| Know what is not in the repository | [Outside the repository](#outside-the-repository) |
| Add or change something | [Steps](#adding-or-changing-something) |

## Pages

| Question | Page |
|---|---|
| What is Glaud, and how do I install and use it? | [README.md](../README.md) |
| How do I start helping? | [CONTRIBUTING.md](../CONTRIBUTING.md) |
| Which rules are there? | [AGENTS.md](../AGENTS.md) |
| What was done and tested last, on which device, and what is next? | [HANDOVER.md](HANDOVER.md) |
| Why is it like this, what works, and what are the limits? | [PLAN.md](PLAN.md) |
| How do I build, test and try it? | [DEVELOPING.md](DEVELOPING.md) |
| How do folders, notes and voices work, also between two devices? How do dates get into my calendar? | [FOLDERS.md](FOLDERS.md) |
| How do pictures and chat apps work? | [PICTURES.md](PICTURES.md) |
| What happens when a recording drops, and how do two recordings become one? | [DROPS.md](DROPS.md) |
| What is different on a Mac, and what was measured there? | [MAC.md](MAC.md) |
| How do devices reach each other from anywhere? | [RELAY.md](RELAY.md) |
| Which local models were tried, and how did they do? | [localModels](../localModels/README.md) |

## The folders

```
Glaud/
├── shared/                  the base app, the same on every device
│   └── src/
│       ├── commonMain/      almost everything, sorted into the parts below
│       ├── androidMain/     what a phone does in its own way
│       ├── jvmMain/         what a computer does in its own way, and receiving recordings
│       ├── commonTest/      tests, in the same folders as what they test
│       └── jvmTest/         tests that need files, sound or a network
├── androidApp/              what makes it a phone app
├── desktopApp/              what makes it an app for Mac and Windows
├── localModels/             summaries written on the device, an extra that can be left out
├── native/capture/          records what a computer plays, and restarts Glaud after a crash. In Rust
├── native/notify/           shows notifications on a Mac. In Objective-C
├── relay/                   passes encrypted recordings on between networks. In Google Apps Script
├── scripts/                 checks, tests on real devices, and installing on a Mac
├── gradle/                  versions of everything Glaud is built with, in libs.versions.toml
└── docs/                    these pages
```

## The parts of `shared`

They are folders in `shared/src/commonMain/kotlin/app/glaud`, and some continue in `androidMain` or `jvmMain`. **A part may use the ones above it, never the ones below.** So a change can only break what is further down.

| Part | What goes in |
|---|---|
| `data/` | The plain things that all others share, such as a recording, a transcript or a picture. No files, no sound, no screens |
| `audio/` | Sound: microphones, what a computer plays, the Opus format, playing |
| `store/` | Files: recordings, the bin, folders, known voices, settings, downloading models |
| `recording/` | Recording, going on after trouble, and noticing when something is wrong |
| `speech/` | From sound to text, and who said what |
| `prompt/` | What chat apps and local models are asked, and finding passages for a question |
| `picture/` | When a picture was taken, where it belongs, making it smaller |
| `work/` | Everything heavy, one thing at a time and in the background. Also the door to the local models |
| `sync/` | Other devices: pairing, sending, receiving, the relay |
| `Glaud.kt` | Puts the parts together |
| `ui/` | The screens |

**The first four are the baseline.** With them alone, Glaud records and keeps what it recorded. The others can fail without harming a recording, and `GlaudTest` makes sure of that: it breaks everything else at once and records anyway.

## Every file

All of them are below `kotlin/app/glaud` in their module. Two that only differ in `android` and `jvm` do the same thing, one on phones and one on computers.

### The base app

| Plain things | |
|---|---|
| `data/Recording.kt` | A recording and all that is known about it: kind, folder, notes, marks, who was talking, gaps, pictures. What files made from it are called, and which changes other devices hear about (`details`) |
| `data/Combination.kt` | How two recordings of the same class become one: what comes from which, and what is missing in between |
| `data/Transcript.kt` | The text with its times and speakers, and how times are written |
| `data/Picture.kt` | A picture, and which moment of a recording belongs to a time on the clock |
| `data/Folder.kt` | A folder: what it is called, the people in it, its names and terms, and how two versions of it become one |
| `data/KnownVoice.kt` | A voice that has a name, and how the speakers of a transcript get theirs |
| `data/Pairing.kt` | What is in a pairing code |
| `data/Attempt.kt` | `attempt { }`, for what may fail without anyone needing to know |
| `data/Storage.kt` | Puts a file onto the storage itself, so that it survives a dead battery. Macs need more than `sync` for that |

| Sound | |
|---|---|
| `audio/PcmSource.kt` | What every microphone looks like to the rest: 16 kHz, one channel |
| `audio/OggOpusWriter.kt` | Writes a recording so that dying costs a second at most. Also takes over the sound of other recordings as it is |
| `audio/OggOpusReader.kt` | Reads one, also when it is cut off or damaged |
| `audio/OggPages.kt` | The pages that such a file is made of |
| `audio/Player.kt` | The Play button |
| `audio/Resampler.kt` | Turns any sound into 16 kHz and one channel |
| `audio/Signal.kt` | Good, quiet or silent |
| `audio/SignalMeter.kt` | The level on the screen, and when it counts as quiet or silent |
| `audio/SpeechLeveler.kt` | Makes distant voices louder for playing and transcribing. The recording stays as it is |
| `audio/Microphone.kt` | The microphone of a computer, opened again when it fails |
| `audio/MacMicrophone.kt` | Which microphones a Mac has, and why a class is not recorded with AirPods |
| `audio/ComputerAudio.kt` | What a computer plays, mixed with the microphone, for calls |
| `audio/CaptureHelper.kt` | Finds the helper from `native/capture` |
| `audio/DesktopAudio.kt` | Computers: staying awake, going on after a crash, playing, **Import audio** |

| Files | |
|---|---|
| `store/Library.kt` | Everything on the disk: recordings, transcripts, summaries, pictures, the bin, going on after a crash, and making one recording out of two |
| `store/Settings.kt` | Every setting with its default. One that nobody has touched follows the default |
| `store/StoredValue.kt` | Saves files so that they are never half written |
| `store/ModelDownload.kt` | Downloads models, goes on after an interruption, and checks them |
| `store/Voices.kt` | The voices that have a name |
| `store/Folders.kt` | The folders, which recordings are in them, and which folder a recording may belong to |

| Recording | |
|---|---|
| `recording/Recorder.kt` | Record, Stop, Pause, Mark and **Continue recording** |
| `recording/RecordingEngine.kt` | The two threads that get the sound onto the disk, whatever happens |
| `recording/RecordingWatch.kt` | When to warn someone: no sound, a forgotten pause, a full storage |
| `recording/Clock.android.kt` | A clock that goes on while the phone sleeps |
| `recording/Clock.jvm.kt` | The same for computers |

| Speech | |
|---|---|
| `speech/Transcriber.kt` | All steps from a recording to its transcript |
| `speech/SpeechChunker.kt` | Cuts the sound where people pause, and leaves out silence |
| `speech/SpeechModels.kt` | What Glaud needs from speech models, whoever made them |
| `speech/SherpaModels.android.kt` | The speech models on a phone, and their low priority |
| `speech/SherpaModels.jvm.kt` | The same on computers |
| `speech/SpeechModelFiles.kt` | Where the speech model comes from |
| `speech/SpeakerLinker.kt` | Which pieces were said by the same person |
| `speech/WordList.kt` | Listening for names and terms, and what is taken over |
| `speech/Checkpoint.kt` | `transcript.partial`, to go on after an interruption |

| Questions for a model | |
|---|---|
| `prompt/SummaryPrompt.kt` | What every summary has to contain, for chat apps and local models: headings, rules, notes, people, stars, pictures. What only chat apps are asked: dates for the calendar. Also the transcript as they get it |
| `prompt/Question.kt` | **Ask**: finds passages in all transcripts, and puts the question together |

| Pictures | |
|---|---|
| `picture/PictureTime.kt` | When a picture was taken |
| `picture/PicturePlacer.kt` | Which recording and moment it belongs to, and what Glaud says about that |
| `picture/Pictures.kt` | Makes pictures smaller, and several into one for a chat app |
| `picture/Pictures.android.kt` | Reading and drawing pictures on a phone |
| `picture/Pictures.jvm.kt` | The same on computers |
| `picture/Pdf.kt` | Smaller pictures in the PDF that a phone makes |

| Heavy work | |
|---|---|
| `work/Processor.kt` | The queue: what is transcribed or summarized next, and that a recording comes first |
| `work/LocalModels.kt` | The door to `localModels`, the only thing the base app knows about it |

| Other devices | |
|---|---|
| `sync/Messages.kt` | What devices send each other: recordings, text, folders and voices. Older versions have to understand it too |
| `sync/Sender.kt` | The device that recorded: what to send, when, and what comes back |
| `sync/SyncClient.kt` | Its side of the direct connection |
| `sync/Receiver.kt` | The computer that does the work: takes recordings and changes in, gives transcripts and summaries back |
| `sync/SyncServer.kt` | Its side of the direct connection, and its lasting identity |
| `sync/Mailbox.kt` | The relay and its encryption |

| All together | |
|---|---|
| `Glaud.kt` | What happens by itself after a recording, work that was cut short, importing, renaming and naming speakers |

| Screens | |
|---|---|
| `ui/App.kt` | The frame: tabs, one column or two, short messages at the bottom |
| `ui/AppModel.kt` | What is open, and what the buttons do |
| `ui/Platform.kt` | What the screens ask of the phone or the computer |
| `ui/RecordingsScreen.kt` | The first screen: folders, Record, the running recording, the list, **Recently deleted** |
| `ui/RecordingScreen.kt` | One recording: its buttons, summary and transcript |
| `ui/Folders.kt` | A folder in the list, its title, the chips to choose one, and the dialog to change it |
| `ui/People.kt` | Who speaks: in a folder, during a recording, and in a transcript |
| `ui/Naming.kt` | The pencil next to a name, and the question for a name before sharing |
| `ui/Pictures.kt` | The pictures of a recording, and moving one |
| `ui/Combine.kt` | **Combine with another one**: which one, and what was missed in between |
| `ui/Notes.kt` | The field **Write a note**, and notes in a transcript |
| `ui/Markdown.kt` | How a summary is drawn |
| `ui/AskScreen.kt` | The tab **Ask** |
| `ui/SettingsScreen.kt` | The tab **Settings**, with the known voices |
| `ui/ComputerSettings.kt` | Settings for pairing, sending and receiving, with the QR code |
| `ui/Parts.kt` | The pieces that settings and dialogs are made of |
| `ui/Theme.kt` | Colors and icons |

### The phone app

In `androidApp`. What the phone may do is in its `AndroidManifest.xml`.

| File | |
|---|---|
| `GlaudApp.kt` | Starts everything, and keeps recording if something else crashes |
| `GlaudService.kt` | Keeps recording and transcribing in the background, with the notification that has Mark, Pause and Stop |
| `Recovery.kt` | Goes on with a recording after Android has ended the app, or asks for a tap |
| `SecondCopy.kt` | The copies in the phone's own Recordings folder and gallery |
| `PhoneAudio.kt` | The microphone, playing, and other audio formats |
| `StartRecordingActivity.kt` | What a tap on a warning opens, to go on with a recording |
| `Alerts.kt` | Notifications and warnings |
| `SyncWorker.kt` | Sends to a computer when there is a connection. Sees to it that the phone writes the text itself if that takes too long |
| `MainActivity.kt` | The window, permissions, and what other apps share with Glaud |
| `Phone.kt` | What the screens can ask the phone to do, such as opening a chat app or the camera |
| `OneFile.kt` | The PDF with text and pictures |

### The computer app

In `desktopApp`. Its `build.gradle.kts` makes the installers.

| File | |
|---|---|
| `Main.kt` | The window, the icon in the tray or menu bar, and only one Glaud at a time |
| `DesktopApp.kt` | What the screens can ask a computer to do, and receiving from a phone |
| `DesktopChat.kt` | What chat apps get through the clipboard, and **Export notes** |
| `DesktopPictures.kt` | Pictures that are pasted, dropped or chosen |
| `MacNotifications.kt` | Notifications on a Mac, with `native/notify` |

### Local models

In `localModels`. Its [README](../localModels/README.md) has the results of every model that was tried.

| File | |
|---|---|
| `local/OnDeviceModels.kt` | Where the base app finds this module, and which model it uses |
| `local/LocalModel.kt` | The two models with their settings, and which one a device gets |
| `local/LocalModelSettings.kt` | **Summaries on this device** in the settings |
| `local/Summarizer.kt` | The steps to a summary, also for a text that is too long for the model |
| `local/Prompts.kt` | What only local models are asked |
| `local/LanguageModel.kt` | What a model has to be able to do |
| `local/LlamaServer.kt` | Runs the packaged llama.cpp as a program of its own |
| `local/ChatServer.kt` | Talks to it, and to LM Studio and the like |
| `local/OwnServers.kt` | Finds and remembers servers of the user's own |
| `local/Formulas.kt` | Turns LaTeX into plain symbols |

### The rest

| File | |
|---|---|
| `native/capture/src/main.rs` | The helper: records what the computer plays, and starts Glaud again after a crash |
| `native/notify/notify.m` | Hands notifications over to macOS, and opens the window when somebody clicks on one |
| `relay/Code.gs` | The relay that people put into their own Google account |

## Tests

They are in the same folders as what they test. `scripts/check.sh` runs all that need neither a phone nor large models.

| File | What it makes sure of |
|---|---|
| `GlaudTest.kt` | A recording is made and kept while everything else is broken. **Add whatever new can fail** |
| `StructureTest.kt` | The parts only use what is above them, and these pages only mention what exists |
| `data/PicturePositionTest.kt` | A time on the clock leads to the right moment, also around pauses. Names of files |
| `data/CombinationTest.kt` | Two recordings become one with nothing lost or made up, also with pauses, gaps and clocks that differ |
| `data/TranscriptTest.kt` | How times and speakers are written |
| `audio/AudioTest.kt` | Opus files keep every second, also when they are cut off or damaged. Level and loudness |
| `audio/DesktopAudioTest.kt` | Microphones that fail or change, calls, importing, going on after a crash |
| `store/LibraryTest.kt` | Nothing is lost by restarting, damage, a full storage or deleting |
| `store/CompatibilityTest.kt` | Files of older versions still open |
| `store/VoicesTest.kt` | Who a voice belongs to, taps during a recording, corrections, new names |
| `store/FoldersTest.kt` | What recordings get from their folder, which one is offered, new names, damaged files, two devices |
| `store/PictureTest.kt` | Pictures are kept with their recording, also when its details are damaged |
| `store/ModelDownloadTest.kt` | Downloads go on, and damaged ones are refused |
| `recording/RecordingEngineTest.kt` | Breaks the microphone, the disk and the memory on purpose, and the lecture is still there |
| `recording/RecorderTest.kt` | Start, mark, stop, and dying in the first second |
| `recording/RecordingWatchTest.kt` | Warnings come when they should, and not more often |
| `speech/TranscriberTest.kt` | Every step from sound to text, with stand-ins for the models |
| `speech/WordListTest.kt` | Names and terms the way that the speech model wants them |
| `speech/CheckpointTest.kt` | Unfinished transcripts of older versions still open |
| `speech/RealSpeechTest.kt` | The real speech models. Skipped without the files |
| `speech/Evaluate.kt` | Not a test: transcribes any file and counts the wrong words |
| `speech/WordErrors.kt` | How they are counted |
| `prompt/PromptTest.kt` | What a model is told, and that a question finds its passages |
| `picture/PictureTimeTest.kt` | The time is read from cameras, phones and screenshots |
| `picture/PicturesTest.kt` | Pictures from pasting to what a chat app gets |
| `picture/PdfTest.kt` | The PDF of a phone |
| `work/ProcessorTest.kt` | The queue: recordings first, and nothing gets stuck or starts over forever |
| `work/LocalModelsTest.kt` | The app works when the local models do not |
| `work/FakeLocalModels.kt` | Stands in for them |
| `sync/SyncTest.kt` | Two devices over a real connection, only inside this computer |
| `sync/RelayTest.kt` | The same through a relay |
| `ui/MarkdownTest.kt` | How a summary is read |
| `ui/TimestampTest.kt` | Typing a time to move a picture |
| `DrawnScreens.kt` | **Draws screens to `desktopApp/build/screens`**, so look there after changing one. A test can also press what is on them, scroll and read |
| `ScreensTest.kt` | Every screen, and what the buttons do |
| `MacNotificationsTest.kt` | What happens when macOS takes no notifications from Glaud |
| `ClassScreensTest.kt` | The screens for folders, names, notes and speakers |
| `ShutdownTest.kt` | A computer that shuts down during a recording |
| `EmulatorReceiver.kt` | Not a test: a computer for an emulated phone to send to |
| `RecordingTest.kt` | On an emulator: recording in the background |
| `ScreenTest.kt` | On an emulator: text and summaries |
| `RealPhoneTest.kt` | On an emulator: real models and a real computer. On a phone: a class that begins during a summary |
| `local/SummarizerTest.kt` | Summaries in parts, tasks, headings, formulas |
| `local/ChatServerTest.kt` | What different servers answer |
| `local/LlamaServerTest.kt` | The packaged llama.cpp, with a tiny model |
| `local/OnDeviceModelsTest.kt` | Which model is used, and that no download is lost |
| `local/LocalModelsProviderTest.kt` | The base app finds the module |
| `local/RealSummaryTest.kt` | A real summary. Skipped without the model |
| `local/eval/Evaluate.kt` | Not a test: scores a model with a checklist |
| `local/PhoneTest.kt` | The same models on a phone, in an app of its own |
| `relay/test/code.test.mjs` | The relay script |
| `relay/test/google.mjs` | Stands in for Google |
| `relay/test/serve.mjs` | A relay on this computer, to try things with |

## Scripts

| File | |
|---|---|
| `scripts/check.sh` | **Everything that has to pass before a push** |
| `scripts/check-mac.sh` | Builds the Mac app and checks it without a person |
| `scripts/check-windows.py` | The same for Windows |
| `scripts/install-mac.sh` | Installs or updates Glaud on a Mac, so that it keeps its permissions |
| `scripts/torture-recording.sh` | Tries to break a recording. Only on an emulator |
| `scripts/stress-recording.sh` | Records while the phone is used. Safe on a real one, but it makes noise |
| `scripts/measure-load.sh` | How hard Glaud works on a phone. Only looks |
| `scripts/drive/Driver.java` | Presses buttons in the installed app from the inside |
| `scripts/drive/mac.py` | Tries the app on a Mac with nobody at it: starts a copy with a pretend microphone, and presses its buttons |
| `scripts/drive/sound.swift` | The sound for that |
| `scripts/drive/call.html` | A call with itself, for testing meetings |

## On the disk

Computers keep everything in `~/Glaud`, or in `~/Glaud recordings` if the source code is in that place. A phone uses the app's private storage.

| File or folder | What it is |
|---|---|
| `recordings/` | One folder for each, with `audio.opus`, `recording.json`, `transcript.json`, `summary.md` and `pictures/`. An unfinished transcript also has `transcript.partial` |
| `trash/` | Deleted recordings, for 30 days |
| `settings.json`, `voices.json` | The settings, and the voices that have a name |
| `folders.json` | The folders. Each recording has a copy of its own in `recording.json`, in case this file is damaged |
| `models/` | What was downloaded for speech and summaries |
| `active` | The name of the recording that is running, to go on with it after a crash |
| `reserve.bin` | Room for about two more hours, given up when the storage is full |

## Outside the repository

| Where | What |
|---|---|
| `~/.glaud-signing` | The certificate of the Mac app, and [the phone's key](DEVELOPING.md#the-phones-key). **Never publish it** |
| `models/` next to the code | Models and made-up lectures for tests. Git ignores the folder |
| `Recordings/Glaud` on a phone | The second copy of every recording |
| [GitHub](https://github.com/Hebleh/Glaud/pulls) | Pull requests. Which ones are open is in [HANDOVER.md](HANDOVER.md#where-things-are) |

## Adding or changing something

1. **Find the part whose line fits.** If there is none, add a folder, and its line above everything that will use it.
2. **Stay in one part** if you can. If a change needs several, go from top to bottom, with one commit for each.
3. **What only one kind of device can do** goes into its app, or into `androidMain` or `jvmMain` if a part needs it.
4. **For a bug, first write a test that fails.** For something new that can fail, add it to `GlaudTest`.
5. **A new file gets a line on this page**, or `StructureTest` fails.
6. **Something that people type or tap** and that belongs to a recording also has to reach the paired computer: put it into `details` in `Recording.kt` and into `withDetailsFrom` in `Receiver.kt`. What belongs to a folder goes into `mergedWith` in `Folder.kt`.
7. **Run `scripts/check.sh` before every push.** It takes one or two minutes and says whether anything broke.
8. **After a change to the baseline or to the phone's service**, also run `scripts/torture-recording.sh` on an emulator. After one to the computer app, run `scripts/check-windows.py` or `scripts/check-mac.sh`.
