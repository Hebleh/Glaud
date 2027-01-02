# Glaud

A Plaud-style recorder for hardware you already own. Record a class or meeting on an Android phone, a Mac or a Windows PC. Glaud transcribes it on your own device, then summarizes it with a local model or hands it to Gemini, ChatGPT or Claude.

> **This is a pre-release.** It was tested hard on Windows, on a Mac and on an emulated phone. A real phone recorded nearly two hours, one of them in one go, with nothing missing. It has never been in a real class or call. Until you have tried it on your own devices, do not rely on it as your only recorder.

<p>
  <img src="docs/images/phone-recording.png" height="300" alt="Glaud on a phone while it records a class, with the names of the people to tap, and a note for the summary">
  <img src="docs/images/phone-summary.png" height="300" alt="A class on a phone, with its summary and the buttons that hand it to a chat app">
  <img src="docs/images/computer.png" height="300" alt="Glaud on a computer, with the folder of a class next to a summary that has a part about the group discussion">
</p>

## What it does

**While you record**

- **It runs in the background**, with the phone locked or the computer's window closed.
- **It is built not to lose a recording.** It survives crashes, a full storage and restarts, and the phone keeps a second copy. If sound stops coming in, it warns you, and the phone vibrates even on silent.
- **If a device drops out, go on with another one.** Afterwards, Glaud makes one recording and one transcript out of both, notes what is missing in between, and asks what you missed there. [How it works](docs/DROPS.md)
- **Quiet voices get louder**, such as a professor at the far end of the room, and Glaud tells you when to move closer.
- **Both sides of a call** are recorded on a Mac or PC, with no bot in the meeting.
- **Write notes and mark moments.** The summary covers every one of them.
- **Take photos of the board, or paste a screenshot.** Glaud finds the moment when it was taken, and the chat app sees it next to what was being said.

**For your classes**

- **A folder for each class.** Open it and press Record. The recording is named and sorted from the start, and so is every file that you make from it.
- **Glaud knows who is speaking.** Add your professor and your group, and tap a name while that person talks. It recognizes the voice from then on, in every recording.
- **Group discussions** have their own part in the summary: who suggested what, and what you agreed on.
- **Names and terms are right more often.** Type them once into the folder, such as "Siobhan Nguyen, exergonic". Glaud listens for them, and tells the chat app how they are spelled.

**Afterwards**

- **Transcripts are written offline**, on the device itself.
- **Dates for your calendar** come from your chat app, together with the summary. Glaud asks it to list only what was confirmed, such as meetings, lessons, exams and deadlines, and to offer to add them if it can reach your calendar. [How to connect it](docs/FOLDERS.md#dates-for-your-calendar)
- **Ask questions** across all your recordings, with links to the moment each answer came from.
- **A stronger computer can do the work.** Your phone or laptop sends it the recording and gets the text back, from any network. Paired devices also share your folders and the voices they know.
- **Import audio files**, including those from your phone's own call recorder.

[More about folders, notes and voices](docs/FOLDERS.md), and [about pictures](docs/PICTURES.md)

## Install

There are no downloads yet, so you build it yourself. [Set up your computer](CONTRIBUTING.md#get-it-running) for it first, which takes a few minutes.

| Device | Command | Result |
|---|---|---|
| Phone | `.\gradlew.bat :androidApp:installRelease` | Installs on a phone connected with USB debugging on. Needs Android 14 |
| Windows | `.\gradlew.bat :desktopApp:packageMsi` | Installer in `desktopApp/build/compose/binaries` |
| Mac | `scripts/install-mac.sh` | Puts Glaud into Applications, also as an update. Needs an Apple chip and macOS 14.6. An installer for other Macs is in [docs/MAC.md](docs/MAC.md#1-install-it) |

## First steps

1. Open **Settings** and download the speech model (704 MB). You can record without it, and transcribe later.
2. On the phone, deal with any red card on the first screen. It means that a setting of the phone could cut a recording short.
3. Make a folder for each class, and record in it. If you like, add your professor and your group there.
4. Make a short test recording with the screen off, and play it back. On a computer, do the same with the window closed. The icon in the tray or menu bar has a red dot while Glaud records, and an orange one when no sound is being recorded.

Recording laws and school rules vary, so ask before you record.

## Ways to get a summary

| Way | What you need |
|---|---|
| **Summarize in Gemini, ChatGPT or Claude** hands over the instructions, the transcript and your pictures. On a phone, all that is left is to press Send. On a computer, paste them into the page that opens. **Share as one file** (**Copy as one file** on a computer) is for any other app. | Nothing. This is the recommended way |
| **Send audio** hands over the recording itself, for when there is no transcript. | A chat app that takes long audio |
| **Summarize on this device**, without the internet. | A 2.6 GB download, or 5.4 GB on devices that are fast enough for the better model |
| **Your own models** on a computer, through LM Studio, Ollama or any server with an OpenAI-compatible API. | A running server. Choose it in the computer's settings |
| **Another computer does the work.** Turn on **Transcribe recordings from my other devices** there, and **Summarize automatically after transcribing** if you want that too. Then scan or paste its pairing code. | Both devices on one network, [Tailscale](https://tailscale.com), or a [relay in your own Google account](docs/RELAY.md) |

## Good to know

- **You can use the phone for other things** while it records: browse, watch videos, take photos, switch apps.
- **Some things take the microphone away.** Those are answering a call, filming with sound and talking to a voice assistant. Glaud warns you, goes on afterwards, and notes in the transcript what is missing. A call you do not answer changes nothing.
- **Summaries only start by themselves if you turn that on**, because they keep a computer busy for some minutes.
- **Pictures find their place by the time they were taken**, also hours later. On a phone, share them to Glaud from the gallery. On a computer, press Cmd+V or Ctrl+V, or drop them on the window.
- **Other apps get silence** while Glaud records, for example when you send a voice message.
- **Glaud uses the phone's own microphone**, unless another one is already plugged in when you start.
- **After a phone restarts**, Android needs one tap on Glaud's notification before it can use the microphone again.
- **After a force stop**, Glaud can do nothing until you open it.
- **Closing a laptop's lid** leaves a gap, which is noted in the transcript.
- **Deleted recordings** stay under **Recently deleted** for 30 days.
- **The second copy** on the phone is in `Recordings/Glaud`. It survives uninstalling Glaud, and other apps that may read audio can see it. You can turn it off in the settings.

## Privacy

Audio and text stay on your devices unless you send them somewhere. There are no accounts and no analytics. Devices talk to each other over an encrypted connection that only accepts paired devices. The relay only ever sees encrypted files.

## Take part

- [docs/MAP.md](docs/MAP.md): **where everything is**, and which page answers what
- [CONTRIBUTING.md](CONTRIBUTING.md): how to get started and how we work
- [docs/PLAN.md](docs/PLAN.md): decisions, status and what comes next
- [docs/HANDOVER.md](docs/HANDOVER.md): what has just been done and tested, and where to pick up
- [docs/DEVELOPING.md](docs/DEVELOPING.md): setup and tests
- [docs/FOLDERS.md](docs/FOLDERS.md): folders, notes, who is speaking, and dates for your calendar
- [docs/DROPS.md](docs/DROPS.md): what happens when a recording drops, and how two become one
- [docs/PICTURES.md](docs/PICTURES.md): how pictures find their place, and what each chat app gets
- [docs/MAC.md](docs/MAC.md): installing and testing on a Mac, and what is left to do there
- [localModels](localModels/README.md): which models were tested, and how they did

## Built on

[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) and [llama.cpp](https://github.com/ggml-org/llama.cpp) run the models. Glaud downloads these when you ask for them:

- Speech: [Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) by NVIDIA (CC BY 4.0), and [Silero VAD](https://github.com/snakers4/silero-vad) (MIT)
- Speakers: [WeSpeaker ResNet34-LM](https://huggingface.co/Wespeaker/wespeaker-voxceleb-resnet34-LM) (CC BY 4.0)
- Summaries: [Qwen3.5 4B](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF) and [Qwen3.5 9B](https://huggingface.co/unsloth/Qwen3.5-9B-GGUF) (Apache 2.0)

Glaud is not connected to Plaud or to any of the companies named here.
