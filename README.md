# Glaud

A Plaud-style recorder that uses hardware you already own. Record a class or meeting on an Android phone, a Mac or a Windows PC. Glaud transcribes it on your own devices, then summarizes it with a local model or hands it to Gemini, ChatGPT or Claude.

## What it does

- **Records in the background**, with the phone locked or the computer's window closed.
- **Boosts quiet voices**, such as a professor at the far end of the room, and warns you when the sound is too weak.
- **Records both sides of a call** on a Mac or PC, with no bot in the meeting.
- **Transcribes offline** and labels who is speaking. Name a voice once and Glaud recognizes it from then on.
- **Lets you mark a moment** while recording. Marked parts are always covered in the summary.
- **Answers questions** across all your recordings, with links to the moment each answer came from.
- **Uses your computer for the heavy work.** The phone can send recordings to a paired Mac or PC over any network that connects the two, and gets the notes back.
- **Imports audio files**, including those from your phone's own call recorder.

Audio stays on your devices unless you export it. The status of each part is in [docs/PLAN.md](docs/PLAN.md).

## Install

You need the Android SDK (installing Android Studio is the easiest way), and [Rust](https://rustup.rs) if you want to record calls. Gradle downloads the rest.

| Device | Command | Result |
|---|---|---|
| Phone | `.\gradlew.bat :androidApp:installDebug` | Installs on a phone connected with USB debugging on |
| Windows | `.\gradlew.bat :desktopApp:packageMsi` | Installer in `desktopApp/build/compose/binaries` |
| Mac | `./gradlew :desktopApp:packageDmg` | Disk image in the same folder. Has to be run on a Mac |

## First steps

1. Open **Settings** and download the speech model (704 MB). For offline summaries, add a Gemma model (2.5 or 3.5 GB).
2. On the phone, tap **Let Glaud run in the background**. Then add the **Record** tile to Quick Settings.
3. To let a computer do the processing, turn on **Receive recordings from my phone** there and scan its code from the phone's settings.

School and other public Wi-Fi often stops devices from reaching each other. Recordings then wait on the phone until the computer is reachable. To connect from anywhere, install [Tailscale](https://tailscale.com) on both devices before pairing.

Recording laws and school rules vary, so ask before you record.

To work on the code, see [docs/DEVELOPING.md](docs/DEVELOPING.md).
