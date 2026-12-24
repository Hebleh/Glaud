# Plan

## How it works

Record → transcribe on-device → label speakers → summarize, either:

- **Locally**, with Gemma 4 on the phone, Mac or PC, or
- **By export**, copying the prompt and transcript and opening Gemini, ChatGPT or Claude.

Classes come first and meetings second. That means quiet, distant voices, long recordings, and devices that are busy with other things.

## Decisions

| Area | Choice | Why |
|---|---|---|
| App | Kotlin + Compose Multiplatform | One codebase for phone, Mac and Windows. Both AI libraries publish builds for all three. |
| Recording format | 16 kHz mono Ogg Opus, written one page per second | About 15 MB an hour. If the app dies, only the last second is lost. |
| Quiet voices | Up to 36 dB of boost before transcription. The saved audio is left as recorded | The original can always be processed again. |
| Speech to text | Parakeet TDT 0.6B v3 int8 through sherpa-onnx, in chunks of 24 s at most | On longer chunks the model dropped the opening words. |
| Speakers | pyannote segmentation and wespeaker voiceprints. Voices heard for under 20 s join the closest main speaker unless clearly different | Runs in the same library, and voiceprints let Glaud recognize people later. Without the 20 s rule, one real meeting came out with 16 speakers instead of 4. |
| Local summaries | Gemma 4 through LiteRT-LM, E4B by default and E2B as the light option | Apache-2.0, with an official Kotlin API. Needs Java 25 on computers. |
| Export | Copy the text, then open the chosen chat app | Share menus can cut off long text. Needs no API keys. |
| Model delivery | Download on first use, checked against a pinned hash | Too large to ship inside the app. |
| Computer sound | Small Rust helper using cpal: WASAPI loopback on Windows, Core Audio tap on macOS 14.6+ | Java cannot reach either API. One program covers both. |
| When to record it | On for meetings, off for classes, switchable per recording type | Otherwise a video or game running during a lecture would end up in it. |
| Phone link | HTTPS with a pinned certificate and a token, both carried by the pairing code | Safe on networks nobody controls, such as school Wi-Fi. No account or server. |
| Finding the computer | Every address known at pairing, then local discovery | Works on any network, and with Tailscale from anywhere. |
| Processing | Pauses while recording | Recording always gets the device's full attention. |

## Status

| Part | State |
|---|---|
| Phone recorder | Works on an emulator with the screen off. **Not yet run on the OnePlus 15** |
| Transcripts, speakers, summaries, questions | Work on Windows. Transcription and Gemma also ran on the emulator |
| Windows app | Packaged app starts and stays in the tray. Computer sound was captured for 3 seconds. **No full call recorded yet** |
| Mac app | The helper passes a type check. **Nothing has been run on a Mac** |
| Phone to computer | Works between the emulator and the PC. **Not tried on real Wi-Fi or Tailscale** |

### Measurements

Taken on the Windows PC at the lowest priority, with other work running, so an idle PC should be faster. Recordings and references are public: MIT OpenCourseWare 7.016 lecture 5 and the AMI Meeting Corpus.

| Recording | Words wrong | Speakers |
|---|---|---|
| Real 49-minute biology lecture, professor's own microphone | 5.8% | Professor, a video played in class and one student |
| 8 minutes of it | 6.0% | 1, correct |
| The same 8 minutes as if from the back of the room: 34 dB quieter, with echo and noise | 8.0% | 1, correct |
| Three real meetings of 14 to 25 minutes, one microphone on the table | 23 to 27% | 5 found each time, 4 present. 81 to 88% of words credited correctly |

About half of the lecture "errors" are repeats and false starts that the captions leave out. The rest are mostly rare technical words, such as "exergonic" heard as "hexagonic". Summaries usually correct these, and search looks for similar spellings. Misheard names are not corrected: "Cima" became "SEMA" in a summary. In meetings, most errors are words lost when people talk over each other.

| Step | Time for the 49-minute lecture |
|---|---|
| Transcribing with speaker labels | 16 min |
| Summary, Gemma E2B on the CPU | 6 min |

E4B takes about twice as long as E2B. Both summaries covered the lecture's main points, and both models said so when the lecture did not contain an answer. Of four questions, E2B garbled one and E4B got all of them right. Once search matched similar spellings, E2B got that one right too. This is one lecture and one meeting, checked by reading, so treat it as a first impression.

## Next

1. A 2-hour recording on the OnePlus 15 while using other apps. Done when it has no gaps.
2. Build and run on the Mac, including a call.
3. Time E2B and E4B on the phone and the Mac.
4. Get the graphics card working for summaries on Windows. LiteRT-LM looks for `dxcompiler.dll`, which is not bundled, so Windows uses the CPU for now.
5. Per-course word lists, so technical terms are recognized as they are spoken.

## Known risks

- **Background recording.** OxygenOS may stop apps even when they follow Android's rules. The app asks for a battery exemption, but only a long test on the phone will tell.
- **Phone calls.** Android does not let apps record call audio, and silences the microphone during calls. Glaud warns when that happens. Import files from the phone's own call recorder instead.
- **Calls through loudspeakers.** The microphone hears the other side as well, slightly late. Headphones avoid this.
- **Six-hour limit.** Android allows background processing for six hours a day. Unfinished work continues when the app is opened.
- **Consent.** Recording laws and school rules vary, and some places need everyone's agreement.
