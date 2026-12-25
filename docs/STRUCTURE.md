# What goes where

Everything in Glaud has one place. A test compares this page with the code, so what it says is true.

```
Glaud/
├── shared/                  the base app, the same on every device
│   └── src/
│       ├── commonMain/      almost everything, sorted into the parts below
│       ├── androidMain/     what a phone does in its own way
│       ├── jvmMain/         what a computer does in its own way, and receiving recordings
│       ├── commonTest/      tests, in the same folders as what they test
│       └── jvmTest/         tests that need files, sound or a network
├── androidApp/src/main/kotlin/app/glaud/
│   ├── GlaudApp.kt          starts the phone app, and keeps recording if something else crashes
│   ├── GlaudService.kt      keeps recording and transcribing while the phone does other things
│   ├── Recovery.kt          goes on with a recording after Android has ended the app
│   ├── SecondCopy.kt        the copies in the phone's own Recordings folder
│   ├── PhoneAudio.kt        the microphone, playing, and other audio formats
│   ├── RecordTile.kt        the tile in Quick Settings
│   ├── Alerts.kt            notifications and warnings
│   ├── SyncWorker.kt        sends to a computer when there is a connection
│   ├── MainActivity.kt      the window, and what other apps share with Glaud
│   ├── Phone.kt             what the screens can ask the phone to do, such as opening a chat app
│   └── OneFile.kt           the PDF with text and pictures
├── desktopApp/src/main/kotlin/app/glaud/
│   ├── Main.kt              the window, the tray, and only one Glaud at a time
│   ├── DesktopApp.kt        starts the computer app, recording, receiving from a phone
│   ├── DesktopChat.kt       what chat apps get through the clipboard
│   └── DesktopPictures.kt   pictures that are pasted, dropped or chosen
├── localModels/             summaries written on the device, an extra that can be left out
├── native/capture/          records what a computer plays, and restarts Glaud after a crash. In Rust
├── relay/                   passes encrypted recordings on between networks. In Google Apps Script
├── scripts/                 checks, tests on real devices, and installing on a Mac
└── docs/                    these pages
```

## The parts of `shared`

They are folders in `shared/src/commonMain/kotlin/app/glaud`, and some continue in `androidMain` or `jvmMain`. **A part may use the ones above it, never the ones below.** So a change can only break what is further down.

| Part | What goes in |
|---|---|
| `data/` | The plain things that all others share, such as a recording, a transcript or a picture. No files, no sound, no screens |
| `audio/` | Sound: microphones, what a computer plays, the Opus format, playing |
| `store/` | Files: recordings, the bin, settings, names, downloading models |
| `recording/` | Recording, going on after trouble, and noticing when something is wrong |
| `speech/` | From sound to text, and who said what |
| `prompt/` | What chat apps and local models are asked, and finding passages for a question |
| `picture/` | When a picture was taken, where it belongs, making it smaller |
| `work/` | Everything heavy, one thing at a time and in the background. Also the door to the local models |
| `sync/` | Other devices: pairing, sending, receiving, the relay |
| `Glaud.kt` | Puts the parts together |
| `ui/` | The screens |

**The first four are the baseline.** With them alone, Glaud records and keeps what it recorded. The others can fail without harming a recording, and `GlaudTest` makes sure of that: it breaks everything else at once and records anyway.

## Adding or changing something

1. **Find the part whose line fits.** If there is none, add a folder, and its line above everything that will use it.
2. **Stay in one part** if you can. If a change needs several, go from top to bottom, with one commit for each.
3. **What only one kind of device can do** goes into its app, or into `androidMain` or `jvmMain` if a part needs it.
4. **For a bug, first write a test that fails.** For something new that can fail, add it to `GlaudTest`.
5. **Run `scripts/check.sh` before every push.** It takes about two minutes and says whether anything broke.
6. **After a change to the baseline or to the phone's service**, also run `scripts/torture-recording.sh` on an emulator. After one to the computer app, run `scripts/check-windows.py` or `scripts/check-mac.sh`.

## On the disk

Computers keep everything in `~/Glaud`, or in `~/Glaud recordings` if the source code is in that place. A phone uses the app's private storage.

| File or folder | What it is |
|---|---|
| `recordings/` | One folder for each, with `audio.opus`, `recording.json`, `transcript.json`, `summary.md` and `pictures/`. An unfinished transcript also has `transcript.partial` |
| `trash/` | Deleted recordings, for 30 days |
| `settings.json`, `voices.json` | The settings, and the voices that have a name |
| `models/` | What was downloaded for speech and summaries |
| `active` | The name of the recording that is running, to go on with it after a crash |
| `reserve.bin` | Room for about two more hours, given up when the storage is full |

## Which page answers what

| Question | Page |
|---|---|
| How do I start? | [CONTRIBUTING.md](../CONTRIBUTING.md) |
| Which rules are there? | [AGENTS.md](../AGENTS.md) |
| Why is it like this, what works, and what comes next? | [PLAN.md](PLAN.md) |
| What was done and tested last, and what is still open? | [HANDOVER.md](HANDOVER.md) |
| How do I build and test? | [DEVELOPING.md](DEVELOPING.md) |
| How do pictures, names and chat apps work? | [PICTURES.md](PICTURES.md) |
| What is different on a Mac? | [MAC.md](MAC.md) |
| How do devices reach each other from anywhere? | [RELAY.md](RELAY.md) |
| Which local models were tried? | [localModels](../localModels/README.md) |
