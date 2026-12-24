# Plan

## How it works

Record → transcribe on-device → label speakers → summarize, either:

- **Locally**, with Gemma 4 on the phone or Mac, or
- **By export**, sending the prompt and transcript to Gemini, ChatGPT, Claude or any other app.

## Decisions

| Area | Choice | Why |
|---|---|---|
| App | Kotlin + Compose Multiplatform | One codebase for both devices. Both AI libraries below publish Android and Apple Silicon builds, and the desktop app also runs on the Windows dev machine. |
| Speech to text | Parakeet TDT 0.6B v3 int8 through sherpa-onnx | 465 MB download, and the same library also does speaker labels. |
| Local summaries | Gemma 4 through LiteRT-LM, E4B by default and E2B as the light option | Apache-2.0, official Kotlin API for Android and macOS. |
| Export | Android share sheet; on Mac, copy and open the chat site | Works with any chat app, with no API keys. |
| Model delivery | Download on first use | E4B is 3.65 GB, too large to ship inside the app. |

### Expected speed

Google's published GPU numbers. Neither of our devices is in the table, so measure before relying on them.

| Model | Size | Galaxy S26 Ultra, reads / writes | MacBook Pro M4 Max, reads / writes |
|---|---|---|---|
| Gemma 4 E2B | 2.58 GB | 3,808 / 52 tokens/s | 7,835 / 160 tokens/s |
| Gemma 4 E4B | 3.65 GB | 1,293 / 22 tokens/s | 2,560 / 101 tokens/s |

An hour of talk is roughly 13,000 tokens, so an E4B summary on the phone should take under a minute at those speeds. The M3 Air will be a lot slower than an M4 Max.

Source: <https://developers.google.com/edge/litert-lm/overview>

## Milestones

1. **Phone recorder.** Records with the screen off, survives the app being closed, and keeps the audio if the process is killed. Done when a 2-hour recording on the OnePlus 15 has no gaps.
2. **Transcription.** Recorded or imported audio to timestamped text, on both devices.
3. **Export.** Share the prompt and transcript to a chat app. This is the first version that is useful every day.
4. **Local summaries.** Download Gemma 4, summarize offline, and compare E2B with E4B on real recordings.
5. **Mac recorder.** Microphone plus system audio, so Zoom and Meet calls are captured without a bot.
6. **Speakers and search.** Speaker labels, then search and questions across all recordings.
7. **Phone to Mac sync.** Record on the phone, process on the Mac over local Wi-Fi.

## Known risks

- **Background recording.** Android needs a foreground service of type `microphone`, started while the app is visible. OxygenOS may still stop it, so the app should ask for a battery exemption.
- **Interrupted files.** An `.m4a` is unreadable if the app dies before closing it. Record to a format that survives truncation, such as ADTS AAC.
- **Phone calls.** Android does not let third-party apps record call audio. Support importing files from the phone's own call recorder instead.
- **Mac system audio.** Needs macOS 14.2 or later and a small Swift helper, because Java cannot reach that API.
- **Consent.** Recording laws vary, and some places need everyone's agreement. Show clearly when recording is on.
