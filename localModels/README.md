# Local models

How Glaud writes summaries without the internet, how the current models were chosen, and what to try next. Speech recognition is separate and not covered here.

**Everything is in this folder, and nothing else in Glaud depends on it.** Local summaries are a convenience. The recording, the transcript and the export to a chat app work without them.

## How it connects to the app

The base app only knows the interface in [`LocalModels.kt`](../shared/src/commonMain/kotlin/app/glaud/work/LocalModels.kt): summarize this, answer that, and draw your part of the settings. It finds this module when first used, through `META-INF/services`. If that fails, it carries on without.

- The base app decides **when**: after a tap, or by itself on a computer where **Summarize automatically after transcribing** is on, which it is not at first. Recordings and transcripts always come first, so a summary can be cancelled at any moment and asked for again later.
- This module decides **how**: which model, which engine, which questions.
- An error only shows up as "The summary did not work out", with the reason, below the recording's title. A summary that hangs is left behind after 5 seconds.

To build Glaud without this module, add `-PlocalModels=false` to any Gradle command.

## Where things are

In `src/commonMain/kotlin/app/glaud/local`:

| Part | Where |
|---|---|
| The model for each kind of device, with its settings | `LocalModel.kt` |
| Choosing between that model and your own server | `OnDeviceModels.kt` |
| Starting and stopping the engine | `LlamaServer.kt` |
| Talking to a model, local or your own server | `ChatServer.kt`, `OwnServers.kt` |
| What the model is asked | `Summarizer.kt` and `Prompts.kt` |
| The settings screen | `LocalModelSettings.kt` |

And elsewhere:

| Part | Where |
|---|---|
| The engine: official llama.cpp builds, pinned by hash | `llama/build.gradle.kts`, version in `gradle/libs.versions.toml` |
| The main summary prompt, which chat apps get too | `SummaryPrompt.kt` in the base app |
| Scoring a change on real recordings | `src/jvmTest/kotlin/app/glaud/local/eval/Evaluate.kt` |

Glaud starts the packaged `llama-server` as a separate program for each job and stops it afterwards. A crash or a full memory in the engine therefore cannot touch a recording. It only listens on the device itself, with a new random key each time.

Pictures are mentioned in the transcript, as `(Picture 1)`, but the models cannot see them. They are asked to keep those notes in the summary. In the first try, the 27B left out all three, so Glaud adds the missing ones at the end, with what was being said.

Notes that the user typed are in the transcript, too, as `(My note: …)`, and the instructions say who the professor is and who belongs to the group, see [FOLDERS.md](../docs/FOLDERS.md). For a class, they ask for a part called "Group discussion". If there was none, Glaud takes the empty heading out.

A one-part summary takes two questions: first the tasks and deadlines, then the summary. Longer transcripts ask about parts and combine their notes.

## The current choice

| Device | Model | Download |
|---|---|---|
| Phone (≤ 12 GB RAM, or without Hexagon NPU access), Mac (≤ 12 GB RAM), PC (≤ 12 GB RAM, or < 6 GB GPU VRAM) | Qwen3.5 4B, Q4_0 | 2.6 GB |
| Phone (> 12 GB RAM with Hexagon NPU), Mac (> 12 GB RAM), PC (> 12 GB RAM with ≥ 6 GB GPU VRAM) | Qwen3.5 9B, Q4_0 | 5.4 GB |

Both models are Apache 2.0, run on `llama.cpp` `b13712` with `-fa on -ctk q8_0 -ctv q8_0`, `temperature = 0.3`, `top_p = 0.9`, `top_k = 20`, `min_p = 0`, and `enable_thinking: false`.

Selection is automatic via `LocalModel.choose` in `LocalModel.kt` and `LlamaServer.probeHardware` in `LlamaServer.kt`. It only happens when the settings offer a download:

- **A model that is already on the device stays and is used**, also half a download, whatever the hardware reports today.
- **Asking the engine for its devices can take long.** On a Mac that had not used it for a while it took 5.6 seconds, and 0.05 seconds after that. So it runs in the background, and never while the app starts.

What runs where:

- **Android (Snapdragon build):** probes `llama-server -v --list-devices` (setting `LD_LIBRARY_PATH` system-first with `/system/lib64:/vendor/lib64` and `ADSP_LIBRARY_PATH` so vendor `libc++` does not shadow system `libc++`). Runs `HTP0 -ngl 99 --fit off` → `GPUOpenCL -ngl 99 --fit off` → `--device none`. `--fit off` is required because `llama-server` enables `--fit` by default, and `HTP0` reports `0 MiB` free memory.
- **Desktop:** uses the default GPU, falling back to `--device none` if it fails or crashes. A graphics chip inside the processor reports the memory of the whole computer, so by that number it would get the large model, which is far too slow there. With `-v`, the engine also says `uma: 1` for such a chip, and Glaud then takes the small model.
- **Own server:** LM Studio, Ollama, llama.cpp or vLLM on ports `1234`, `11434`, `8080`, `8000` (or any OpenAI-compatible API address).

`Summarizer.kt` keeps `buildSummaryPrompt` for the summary call (preserving the shared transcript prefix so call #2 reuses the KV cache), promotes stray H1 headings (`# `) to H2 (`## `) outside code blocks, leaves out tasks that were done during the meeting, removes duplicates, passes on only those terms of the folder that came up, and converts LaTeX math to plain symbols via `Formulas.kt`. When in doubt it keeps a task, because losing one is the worst mistake a summary can make.

**How much text fits** is counted by the engine itself, because languages differ a lot. With Qwen3.5, transcript lines have 3.5 characters per token in English, 3.3 in German, 2.4 in Czech and 2.1 in Maltese. A fixed estimate for English made the engine refuse an hour of Czech. Servers of your own cannot count, so there the estimate for English still applies, and other languages may need a longer context than the text suggests.

## Results

### With the instructions of today

Since 26 December 2026, the instructions also ask for the user's notes, for group discussions, and to keep dates that people agreed on apart from those that they only suggested. On 27 December, the three public recordings were scored again on the PC, with `llama.cpp` `b13712` on the RTX 3090. No summary had a wrong fact:

| Model | Biology class (20) | Economics class (19) | Meeting (14) | Mean | Before |
|---|---|---|---|---:|---:|
| **Qwen3.5 9B, Q4_0** | 17.6 in nine runs | 17.2 in six | 13.5 in four | **48.3 / 53 (91%)** | 46.3 |
| **Qwen3.5 4B, Q4_0** | 17.2 in six | 14.7 in six | 12.8 in four | **44.6 / 53 (84%)** | 45.0 |

**The question about the tasks** comes first, and its answer goes into the summary as it is, so every word of it counts. Each wording was tried 24 times with each model, on the public recordings and on made-up talks in which a date is changed or left open. These are the tasks and dates that were found, and the wrong ones:

| Wording | Qwen3.5 9B | Qwen3.5 4B |
|---|---|---|
| Class, until 26 December | 231, and 43 wrong | 167, and 47 wrong |
| **Class, now** | **248, and 15 wrong** | **215, and 39 wrong** |
| **Meeting, until 26 December and now again** | **157, none wrong** | **122, and 5 wrong** |
| Meeting, with the words for a class | 153, none wrong | 96, and 2 wrong |

Five more wordings for a class were worse with one of the two models. The smaller one lost something with the new words: it no longer finds "problem set due at three" in the biology class, which it did in 10 of 24 tries.

**Since 1 January 2027, the question for a class also asks for exam hints**, such as "I always ask about that" or "you do not have to know this proof". The summary itself often had them, but the answer to this question replaces that whole part, so they were always lost. On a MacBook Air M3, with four made-up classes of one to three minutes, one of them without any task:

| Wording, with Qwen3.5 9B | Tasks and dates | Exam hints | Tries for each class |
|---|---|---|---|
| Class, until 1 January | 28 of 30 | 0 of 12 | 3 |
| **Class, now** | **69 of 70** | **21 of 28** | 7 |
| The same, with two examples of a hint | 62 of 70 | 22 of 28 | 7 |

None of them listed anything in the class without tasks. Five more wordings found fewer tasks or hints. Sometimes a hint brings the formulas along that it is about.

Later that day, both models got the words from before and the words of now on the PC, 24 times each, with the public recordings and nine made-up talks:

| What was found, before → now | Qwen3.5 9B | Qwen3.5 4B |
|---|---|---|
| Tasks and dates in classes | 444 → **438** of 480 | 351 → **399** of 480 |
| Exam hints in classes | 87 → **174** of 360 | 34 → **155** of 360 |
| Wrong ones in classes, such as a date that was left open | 5 → **0** of 96 | 42 → **31** of 96 |
| Tasks and dates in meetings | 158 → **156** of 216 | 95 → **96** of 216 |
| Wrong ones in meetings | 0 → **0** of 48 | 2 → **1** of 48 |

So both keep the new words, and the smaller model gains the most from them. **Hints in the middle of a long lecture are still missed:** of three that were put into the 49 minutes of biology, such as "Inhibitors are something that I like to put on the midterm", neither model ever listed one. In the economics lecture, what will be on the midterm and on the final is there most of the time.

**Since 2 January 2027, a rule says not to write "he" or "she" about somebody who speaks.** Nothing in a transcript says which one is right, but on the phone the larger model called a made-up Dr. Stone "he". On the PC, three made-up classes with a named professor were summarized eight times each, and the question about the tasks was asked eight times for each of 13 recordings:

| Without the rule → with it | Qwen3.5 9B | Qwen3.5 4B |
|---|---|---|
| Summaries with a sentence that begins with He or She | 21 → **8** of 24 | 17 → **4** of 24 |
| "he", "she", "his" and "her" in all of them | 48 → **25** | 31 → **13** |
| Facts in them | 147 → **147** of 152 | 151 → **151** of 152 |
| Tasks and dates, in classes and meetings | 205 → **212** of 240 | 184 → **191** of 240 |
| Exam hints, in classes | 60 → **66** of 120 | 56 → **74** of 120 |
| Wrong ones, in classes and meetings | 0 → **1** of 48 | 11 → **12** of 48 |

So the rule costs nothing, but both models still break it. Some of what is left is "her sister", about a student who said "my sister". Five other wordings were no better. In a class about Marie Curie, she was still "she" in every summary.

Before that, made-up recordings were tried on a MacBook Air M3 with Qwen3.5 9B, while other programs came first:

| Recording | Time | What came out |
|---|---|---|
| A class of 47 minutes that ends with a discussion between four people | 250 s | Who suggested what, who does what, the date they agreed on, what is open, and both notes |
| A lecture of 45 minutes without a discussion | 205 s | Nothing made up. The model wrote that there was no discussion, and Glaud took that part out |
| The discussion alone, as a meeting | 58 s | The same as in the class, and the date that somebody refused is not listed as agreed |
| Two classes of 59 and 91 seconds, transcribed from computer voices | 46 s and 1 minute | The same. In the shorter one nobody settled on a date, and the summary says so |

### Phase 2 — Verified via `:localModels:evaluate`, before 26 December

Three public recordings (MIT 7.016 F18 lecture 5, MIT 14.01 F18 lecture 11, AMI ES2004a meeting), three runs each with the app's own `Summarizer` and `Formulas` code on `llama.cpp` `b13712` (idle RTX 3090, `Vulkan1`, `-fa on -ctk q8_0 -ctv q8_0`, 0 anti-fact mistakes on both models):

| Model | Download | Biology class (20) | Economics class (19) | Meeting (14) | 3-run mean |
|---|---:|---|---|---|---:|
| **Qwen3.5 9B, Q4_0** | 5.4 GB | 17, 18, 18 (17.7) | 15, 17, 16 (16.0) | 12, 13, 13 (12.7) | **46.3 / 53 (87.4%)** |
| **Qwen3.5 4B, Q4_0** | 2.6 GB | 19, 18, 18 (18.3) | 13, 16, 16 (15.0) | 11, 11, 13 (11.7) | **45.0 / 53 (84.9%)** |

All 18 runs had `0` H1 headings and `0` in-meeting action-item noise; 17 of 18 runs had `0` leftover `$...$` LaTeX fragments (one 9B economics run left `$P(Q)$` and `$P < Average Variable Cost (AVC)$`).

> Note: an earlier draft of `localModels` added `presence_penalty = 0.1`, `min_p = 0.05`, and extra negative rules in `buildTasksPrompt`, which regressed 9B to 83.6% and 4B to 79.9% (with 1 anti-fact) and truncated 9B's meeting task list. Reverting those restored 87.4% / 84.9% with 0 anti-facts.

### Phase 1 — Candidate Comparison (`llama.cpp` `b13712`, RTX 3090 `Vulkan1`, `-fa on -ctk q8_0 -ctv q8_0`)

1-pass scores across the same three recordings:

| Model | File | Bio (20) | Econ (19) | Meet (14) | Total (53) | Avg |
|---|---:|---:|---:|---:|---:|---:|
| **Qwen3.5 4B, Q4_0** | 2.41 GB | 18 | 17 | 13 | 48 | 90.6% |
| Qwen3.6 35B-A3B, UD-Q4_K_M *(ceiling)* | 20.61 GB | 19 | 15 | 13 | 47 | 88.7% |
| **Qwen3.5 9B, Q4_0** | 5.01 GB | 17 | 17 | 10 | 44 | 83.0% |
| Ternary Bonsai 2.5 27B, Q2_0 *(previous desktop)* | 7.15 GB | 17 | 15 | 12 | 44 | 83.0% |
| Gemma 4 12B QAT, Q4_0 | 6.50 GB | 17 | 15 | 10 | 42 | 79.2% |
| NVIDIA Nemotron 3.5 Bolt E4B, UD-Q4_K_XL | 4.71 GB | 17 | 15 | 10 | 42 | 79.2% |
| Gemma 4 26B-A4B QAT, UD-Q4_K_XL *(ceiling)* | 13.27 GB | 16 | 14 | 12 | 42 | 79.2% |
| Ternary Bonsai 2 4B, Q2_0 | 1.13 GB | 12 | 17 | 9 | 38 | 71.7% |
| Gemma 4 E4B QAT, UD-Q4_K_XL *(previous phone)* | 3.93 GB | 15 | 14 | 8 | 37 | 69.8% |
| Gemma 4 E4B, Q4_0 | 4.50 GB | 13 | 15 | 7 | 35 | 66.0% |
| Ternary Bonsai 2 9B, Q2_0 | 2.38 GB | 12 | 13 | 7 | 32 | 60.4% |

3-run verification of the top five contenders (9 runs each, 0 anti-facts):

| Model | Bio (20) | Econ (19) | Meet (14) | 3-run mean |
|---|---:|---:|---:|---:|
| **Qwen3.5 9B, Q4_0** | 17.3 | 16.7 | 12.3 | **46.3 / 53 (87.4%)** |
| **Qwen3.5 4B, Q4_0** | 17.7 | 15.3 | 12.7 | **45.7 / 53 (86.2%)** |
| Ternary Bonsai 2.5 27B, Q2_0 | 17.7 | 15.0 | 12.0 | 44.7 / 53 (84.3%) |
| Gemma 4 12B QAT, Q4_0 | 15.7 | 14.3 | 11.0 | 41.0 / 53 (77.4%) |
| NVIDIA Nemotron 3.5 Bolt E4B | 17.0 | 14.7 | 7.7 | 39.3 / 53 (74.2%) |

Eliminated variants in `b13712`:

- **Ternary Bonsai 2.5 27B `PTQ1_0`:** lacks Vulkan shaders and Hexagon HTP kernels (spilled to CPU / timed out).
- **Ternary Bonsai 2.5 27B `Q2_0-mtp`:** identical decode speed to non-MTP (`59.9 / 62.1` vs `59.7 / 62.3 t/s`) at +220 MB.
- **Qwen3.8 27B `UD-IQ2_XS`:** fell back to CPU on Vulkan `b13712`.
- **Thinking mode (`--reasoning-budget 512`):** slower and worse (triggered an anti-fact error on 9B and 14-item task spam on 4B). Passing `reasoning_budget` in JSON is ignored by `b13712`.

### Earlier baseline (`llama.cpp` `b13368`, pre-upgrade)

| Model | Size | Biology class (20) | Economics class (19) | Meeting (14) | Average |
|---|---|---|---|---|---|
| Qwen3.6 35B-A3B, 4-bit | 22.1 GB | 19, 20, 19 | 15, 16, 14 | 14, 13, 14 | 91% |
| Ternary Bonsai 9B, maker's settings | 2.6 GB | 18, 17, 14 | 14, 14, 14 | 13, 12, 13 | 83% |
| Ternary Bonsai 27B, temperature 0.3 | 7.7 GB | 17, 18, 17 | 14, 15, 12 | 12, 13 | 83% |
| Gemma 4 E4B, 4-bit | 4.2 GB | 15, 15, 13 | 14, 16, 16 | 8, 9, 6 | 69% |
| Gemma 4 E2B, 2-bit | 2.2 GB | 4, 4, 3 | 4, 3, 2 | 2, 2, 2 | 16% |

### Speed & Memory

**Flash attention + Q8 KV cache (`-fa on -ctk q8_0 -ctv q8_0`, RTX 3080 Ti, `ctx = 24,576`, Bonsai 27B):** cut VRAM by `498 MiB`, peak RSS by `553 MiB`, sped up meeting prefill `2.86×` (`142.0 → 406.6 t/s`, `41.3 → 24.9 s`), and turned a `>7 min` stall on the 12K economics class into `87.7 s`. Prompt-prefix KV cache reuse hits `87–96%` on call #2 for Qwen3.5 and Bonsai (`95–98%` for Gemma 4).

**Desktop (Ryzen 9 5900XT, RTX 3090 `Vulkan1` / CPU-4T):**

| Where | Model | Reads (t/s) | Writes (t/s) | Bio wall |
|---|---|---:|---:|---:|
| RTX 3090, `Vulkan1` | **Qwen3.5 9B, Q4_0** | 3,687 | 104 | 16–18 s |
| RTX 3090, `Vulkan1` | **Qwen3.5 4B, Q4_0** | 5,090 | 144 | 10–13 s |
| CPU, 4 threads (`-p 1024 -n 128`) | **Qwen3.5 4B, Q4_0** | 31.7 | 6.45 | — |
| CPU, 4 threads (`-p 1024 -n 128`) | Gemma 4 E4B, Q4_K_XL | 48.2 | 5.65 | — |
| CPU, 4 threads (`-p 1024 -n 128`) | **Qwen3.5 9B, Q4_0** | 17.1 | 3.34 | — |

**OnePlus 15 (`CPH2747`, `SM8850`, 16 GB RAM, Adreno 840 + Hexagon v81, `llama.cpp` `b13712`):**

`llama-bench` (`pp2048/tg128` on `HTP0`, `pp512/tg64` on OpenCL/CPU):

| Model | `HTP0` | `GPUOpenCL` | `CPU-t6` | `CPU-t4` |
|---|---:|---:|---:|---:|
| **Qwen3.5 4B, Q4_0** | **3,741 / 24.93** | 445 / 19.28 | 58.1 / 14.55 | 45.1 / 10.46 |
| **Qwen3.5 9B, Q4_0** | **2,464 / 13.88** | 196 / 10.76 | 30.1 / 8.89 | 20.6 / 5.96 |
| Gemma 4 E4B, Q4_K_XL | 4,485 / 24.59 | 793 / 11.93 | 121.8 / 18.92 | 80.3 / 14.55 |
| Ternary Bonsai 2.5 27B, Q2_0 | 508 / 8.42 | 38.8 / 5.61 | timeout | timeout |

End-to-end `llama-server` on OnePlus 15 via `adb shell` (`ctx = 16,384`, 1,853-token biology excerpt):

| Model | Flags | Startup | Reads (t/s) | Writes (t/s) | Peak RSS | Temp |
|---|---|---:|---:|---:|---:|---|
| Qwen3.5 4B, Q4_0 | `--device HTP0` *(default `--fit on`)* | 21.1 s | 35.9 | 7.8 | 3,039 MB | 39.2 → 39.4 °C |
| **Qwen3.5 4B, Q4_0** | **`--device HTP0 -ngl 99 --fit off -fa on -ctk q8_0 -ctv q8_0`** | **5.1 s** | **2,705** | **23.9** | **631 MB** | **38.0 → 38.0 °C** |
| **Qwen3.5 9B, Q4_0** | **`--device HTP0 -ngl 99 --fit off -fa on -ctk q8_0 -ctv q8_0`** | **13.2 s** | **1,552** | **13.1** | **935 MB** | **36.8 → 36.7 °C** |

Inside Android's `untrusted_app` sandbox (`PhoneTest`, `app.glaud.local.test`, `Qwen3.5 9B Q4_0`), `fastrpc_apps_user` automatically routed through the `dsp-manager` HAL (`domain 3`): `probeHardware` reported `hasHtp=true, hasOpenCl=true`, the default chain loaded in `9,320 ms` and answered in `848 ms`, and explicit `HTP0` loaded in `7,194 ms` and answered in `839 ms`.

**A whole class in Glaud itself**, on the same phone with Qwen3.5 9B on 1 January 2027: the 49-minute biology lecture, with the text that the phone had written, while it lay on a charger.

- Both questions together took 3 minutes and 47 seconds, with 0.6 of one processor core. The battery went from 33.8 to 38.7 °C, and 1.6 GB of the memory stayed free. An earlier try that began at 36.4 °C was stopped after three and a half minutes, at 40.9 °C.
- 16 of the 20 points on the checklist are in it, and nothing on it is wrong. The two tasks of the class became one: "Have a preview of the DNA reading material by Monday at 3".
- **It explained terms that nobody had said.** The folder had a list of 81, and the summary went through all of them, although the instructions say to leave out those that never come up. So now the model only gets the ones that are in the text. On the PC, with the same model and text, 63 of 63 such terms were in the summary before, and none after that. It also became a third shorter, so the phone should be done sooner.

**When a class begins during a summary**, the engine has to be gone with all of its memory. On Android, that went wrong one time in ten:

- Java's `destroyForcibly` only asks a program to end there, and closes its input. The engine then closes the connection to the NPU while that is still at work, which `ggml-hexagon` takes for an error.
- To report an error, ggml copies its own process and looks for a debugger in the copy. That copy sometimes waited forever, most likely for a lock that another thread held when it was made. With Qwen3.5 4B, it kept 3.3 GB.
- With `GGML_NO_BACKTRACE=1` there is no such copy. Before, 3 of 30 stops left one behind. Since then, none of 60 did, and the engine was gone after 75 milliseconds at the latest.

**MacBook Air M3 (16 GB, macOS 26.6.2, `llama.cpp` `b13712`, Metal `MTL0`):**

`llama-server --list-devices` reports `MTL0: Apple M3 (12124 MiB, 12123 MiB free)` and `BLAS: Accelerate (0 MiB, 0 MiB free)`. `LlamaServer.parseDevices` detects `hasMetal=true` and `LocalModel.choose` selects **Qwen3.5 9B**.

Verified via `:localModels:evaluate` on the same three public recordings (3 runs each, 0 anti-facts, `h1=0` and `inMeet=0` across all 18 runs; MIT 7.016 Bio `49m 19s`, MIT 14.01 Econ `50m 33s`, AMI ES2004a Meet `17m 29s`, freshly transcribed on M3 via `:shared:evaluate`):

| Model | Bio (20) | Econ (19) | Meet (14) | 3-run mean | Mean wall (Bio / Econ / Meet) |
|---|---|---|---:|---:|---|
| **Qwen3.5 9B, Q4_0** | 17, 18, 18 (17.7) | 15, 16, 15 (15.3) | 11, 13, 12 (12.0) | **45.0 / 53 (84.9%)** | **189 s / 231 s / 76 s** |
| **Qwen3.5 4B, Q4_0** | 14, 18, 17 (16.3) | 17, 17, 17 (17.0) | 10, 11, 12 (11.0) | **44.3 / 53 (83.6%)** | **96 s / 124 s / 39 s** |

*(Before the `Formulas.kt` `|` edge fix, 1 of 9 Qwen3.5 9B runs left `$|E| < 1$` and 2 of 9 Qwen3.5 4B Econ runs left `$|E| > 1$`/`$|E| < 1$`/`$= -1 / |E|$`; run 3's 2 `$` matches were real dollar prices `$4`/`$16`. `Formulas.kt` now handles `|`-bounded expressions. Spot-reading Qwen3.5 9B found accurate biology/meeting summaries; 4B missed "problem set due at three" in one Bio run and "next meeting in half an hour" in all three Meet runs.)*

Direct `llama-server` throughput and memory telemetry on the 49m 19s Biology prompt (`10,358` tokens, `ctx = 24,576`, `-fa on -ctk q8_0 -ctv q8_0`, idle Gradle daemon, 72% system RAM free before launch, `95.0%` KV cache reuse on call #2 for all three):

| Model | Startup | Reads (t/s) | Writes (t/s) | Bio wall | `MTL0` / Host | Peak RSS | Pressure | Swap delta |
|---|---:|---:|---:|---:|---|---:|---|---:|
| **Qwen3.5 9B, Q4_0** | **0.89 s** *(warm)* | **154.5** | **14.93** | **173.5 s (2m 54s)** | 5.47 GB / 0.64 GB | **5.91 GB** | **`green`** | **0 MB** *(−8 MB)* |
| **Qwen3.5 4B, Q4_0** | **2.12 s** | **268.0** | **24.66** | **110.7 s (1m 51s)** | — | **3.16 GB** | **`green`** | **0 MB** *(−8 MB)* |
| Ternary Bonsai 2.5 27B, Q2_0 | 6.17 s | 38.7 | 7.39 | 485.3 s (8m 05s) | — | 7.85 GB | `yellow` | +111.6 MB |

*(When Safari, Claude, Antigravity, and a Gradle daemon were simultaneously using memory against a `1.47 GB` swap baseline, a cold Qwen3.5 9B load took `9.49 s` and briefly spiked to `red` pressure / `+2.2 GB` swap; Qwen3.5 4B stayed `green` with `+0.2 MB`. Killing `llama-server` mid-generation stopped it in `75.4 ms` with zero orphan processes.)*

### Late-2026 Model Exploration on M3 (`llama.cpp` `b13712`, Metal `MTL0`)

Beyond Qwen3.5, seven newer/ultra-quantized/MoE candidates were probed and evaluated (1 pass each across the same Bio/Econ/Meet prompts, `ctx = 24,576`, `-fa on -ctk q8_0 -ctv q8_0`). `b13712` macOS ARM64 includes Metal kernels for `Q1_0`, `TQ1_0`, `IQ1_S/M`, `IQ2_XXS/XS/S`, `IQ3_XXS`, `Q2_0`, `Q4_0` (not `PQ2_0`), and architectures including `qwen4exp`, `inkling2_loop`, `lfm2moe`, `granite_hybrid`, `glm4_moe`, and `muse_glimmer`.

| Model | License | File | Bio / Econ / Meet | Total (53) | Bio pp / tg (t/s) | Bio wall | Peak RSS | Pressure / Swap Δ | Notes |
|---|---|---:|---|---:|---:|---:|---:|---|---|
| **Muse Glimmer 1.5 30B, `GSQ-RCO-7950M`** | Apache 2.0 | 7.95 GB | 19 / 18 / 12 | **49 (92.5%)** | 38.0 / 5.09 | 523 s | 8.13 GB | `green` / 0 MB | Needs `--reasoning-budget 0` (`--reasoning off` still reasoned). Tiny **`0.23 GB` KV** (`ctx=24,576`), `dollar=0` raw (3/3), great Econ derivation; 1 Bio phrasing slip & **3.0× slower** than Qwen3.5 9B. |
| Muse Glimmer 1.5 30B, `GSQ-RCO-7950M` + `dflash Q4_0` | Apache 2.0 | 9.52 GB | 18 / — / 13 | — | 30.5 / 5.89 | 532 s | 9.37 GB | `yellow` / +41 MB | Slight decode gain (`+0.8 t/s`) offset by slower prefill (`−7.5 t/s`); net Bio wall time slightly worse. |
| **Muse Glimmer 1.5 30B, `UD-IQ2_XXS`** | Apache 2.0 | 10.74 GB | **20** / 18 / 11 | **49 (92.5%)** | 29.6 / 4.05 | 685 s | 10.47 GB | `yellow` / +174 MB | Needs `--reasoning-budget 0`. Best Bio summary read (`20/20`, 0 raw LaTeX across all 3 runs; 1 `$` match was `$4`/`$16`), **3.9× slower** than Qwen3.5 9B (`MTL0=10.54 GB`). |
| **Qwen3.8 27B, `UD-IQ2_XS`** | Apache 2.0 | 7.63 GB | 19 / 16 / 13 | **48 (90.6%)** | 27.8 / 4.00 | 732 s | 9.23 GB | `green` / 0 MB | Cleanest Bio summary read; **4.2× slower** than Qwen3.5 9B on M3 and fell back to CPU on Vulkan `b13712`. |
| Granite 4.2 8B, `Q4_K_M` | Apache 2.0 | 5.35 GB | 18 / 17 / 14 | 49 (92.5%)* | 101.6 / 10.16 | 301 s | 7.26 GB | `yellow` / +1.40 GB | *Inflated by task spam (13–16 items, hit 500-tok cap on Bio & Meet); factual error ("A/B/AB cannot receive O blood"); 4.4× larger KV cache (`2.14 GB` vs `0.48 GB`). |
| **Gemma 4 26B-A4B, `UD-IQ2_XXS`** | Apache 2.0 | 9.92 GB | 17 / 15 / 13 | **45 (84.9%)** | **227.5 / 9.95** *(16.8 Econ, 21.4 Meet)* | **125 s** | 8.41 GB | `yellow` / +1.26 GB | Fastest clean 2-bit MoE (1.4–2.2× faster than Qwen3.5 9B), accurate and concise (527–553 words), but `MTL0` takes `10.56 GB` (only `2.16 GB` free). |
| Bonsai 27B, `Q1_0` | Apache 2.0 | 3.80 GB | 11 / 14 / 12 | 37 (69.8%) | 45.2 / 11.14 | 312 s | 5.62 GB | `green` / 0 MB | Full Metal offload (`4.87 GB` GPU), but terse (448–543 words) and far less accurate than Qwen3.5 9B. |
| GLM-4.7-Flash, `UD-TQ1_0` | MIT | 8.33 GB | 10 / 9 / 5 | 24 (45.3%) | 74.0 / 7.31 | 286 s | 9.37 GB | `green` / 0 MB | `TQ1_0` runs on Metal, but 1.56 bpw collapses quality and hits the 500-token task cap on all 3 calls. |
| LFM2.5 24B-A2B, `UD-IQ3_XXS` | `lfm1.0` | 8.96 GB | 0 / 0 / 0 | 0 | **385.3 / 29.42** | 128 s | 9.17 GB | `green` / 0 MB | Fastest overall (`0.27 GB` KV), **but ignored both `enable_thinking: false` and `--reasoning off`**, writing 100% into `reasoning_content` (`content=""`). |
| Inkling-2-Mini, `UD-IQ2_XXS` | Apache 2.0 | 8.49 GB | timeout | — | — | >600 s | 9.76 GB | `green` / 0 MB | BLAS outer-product fallback warning; timed out on Bio and Meet even with `--reasoning off`. |
| Ternary Bonsai 2.5 27B, `PTQ1_0` | Apache 2.0 | 5.99 GB | probe fail | — | 0.27 / 0.07 | — | 5.93 GB | `green` / 0 MB | Put `5.88 GB` on Host CPU (`83.5 s` for `"ready"`). |

Also checked as non-fits on 16 GB unified memory: **Qwen4-35B-A3B** (`≥ 21.27 GB` even at `UD-IQ1_S` due to a fixed `11.52 GB` Engram shard) and **NVIDIA Nemotron 3.5 Lightning 30B-A3B** (`≥ 18.90 GB`).

**Takeaway:** `LocalModel.kt` remains on **Qwen3.5 9B / 4B** for now because it is the best cross-platform balance of accuracy, speed, memory headroom (`green` / 0 MB swap), KV cache efficiency (`0.48 GB`), Apache 2.0 licensing, and Vulkan/Metal/Hexagon parity. **Muse Glimmer 1.5 30B `GSQ-RCO-7950M`** (`49/53`, `green`, `0.23 GB` KV, `--reasoning-budget 0`, 3× slower), **Gemma 4 26B-A4B `UD-IQ2_XXS`** (fast MoE, tight RAM), and **Qwen3.8 27B `UD-IQ2_XS`** (`48/53`, 4.2× slower / Vulkan CPU fallback) are the top candidates for an optional desktop/Mac-only tier.

### BigMoeOnEdge

[BigMoeOnEdge](https://github.com/Helldez/BigMoeOnEdge) `v0.59.0` (Apache 2.0) streams MoE experts from storage so a 20.6 GiB `Qwen3.6 35B-A3B` fits in less RAM. On a 16 GB laptop simulation (`--cache-mb 6000 --overlap -t 4`, 5K-token biology prompt + 256 output tokens, RTX 3090 prefill + CPU-4T decode):

- Wall time: `204.1 s` (`282.2 ms/tok`, ~3.5 t/s decode ceiling), `87%` expert cache hit rate.
- Flash read: `4,129.5 MiB` during decode alone (plus streaming reads during prefill).

It is not used as the default because `Qwen3.5 9B` (5.4 GB) comes within ~1% of 35B's quality with zero flash streaming and ~10× faster speeds.

## What to try next

1. **Exam hints in the middle of a long lecture**, which both models overlook. A question of its own for them could help, or one for each part of the text. The engine still knows the transcript from the question before, so it would only cost the time to write the answer.
2. **Try it on a computer with only a graphics chip inside the processor.** It should get the small model. That rests on the source of the engine and on a made-up report, because no such computer was at hand.
3. **Test `GPUOpenCL` fallback on a non-Hexagon phone** (or an Android device where the FastRPC HAL is restricted).
4. **Optional desktop/Mac-only tier evaluation:** consider Gemma 4 26B-A4B `UD-IQ2_XXS` (fast MoE, tight on 16 GB) or Qwen3.8 27B `UD-IQ2_XS` (90.6% quality once Vulkan/Metal speed improves).
5. **Optional overnight MoE mode** (BigMoeOnEdge) only if users ask for a plugged-in, >20 GB tier.

### Measuring on a phone

This installs a separate test app (`app.glaud.local.test`), so it is safe on a phone with real recordings. It runs the engine exactly as Glaud does, and writes the speed to the log:

```powershell
.\gradlew.bat :localModels:assembleAndroidDeviceTest
adb install -r -t localModels/build/outputs/apk/androidTest/localModels-androidTest.apk
adb push model.gguf /data/local/tmp/model.gguf
adb shell am instrument -w -e model /data/local/tmp/model.gguf app.glaud.local.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s GlaudTest
```

**Does the engine leave anything behind** when a recording stops it in the middle of its work? This stops it 30 times, takes about two minutes, and warms up the phone by a degree or two. Run it after every new version of llama.cpp, with a model of 2 GB or more, because a tiny one is gone too quickly for anything to go wrong:

```powershell
adb shell am instrument -w -e class app.glaud.local.PhoneTest#leavesNothingBehind -e model /data/local/tmp/model.gguf -e rounds 30 app.glaud.local.test/androidx.test.runner.AndroidJUnitRunner
```

To compare the processor with the phone's other chips, unpack `llama-b13712-bin-android-arm64-snapdragon.tar.gz` from the [llama.cpp release](https://github.com/ggml-org/llama.cpp/releases/tag/b13712), then:

```powershell
adb push llama-b13712 /data/local/tmp/llama
adb push model.gguf /data/local/tmp/model.gguf
adb shell "cd /data/local/tmp/llama && chmod +x llama-bench && LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=. ./llama-bench -m ../model.gguf --list-devices"
adb shell "cd /data/local/tmp/llama && LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=. ./llama-bench -m ../model.gguf -dev none -t 4 -p 2048 -n 64"
```

Then replace `none` with each device from the list (e.g. `HTP0`, `GPUOpenCL`). Run every test twice, because phones slow down when they get warm. Delete both from `/data/local/tmp` afterwards.

### Trying another model

Any GGUF file works, without changing the app. Make a transcript once, then summarize it as often as you like:

```powershell
.\gradlew.bat :shared:evaluate --args="C:/audio/lecture.mp4 C:/audio/out"
.\gradlew.bat :localModels:evaluate --args="C:/audio/out/transcript.json C:/audio/new facts=C:/audio/facts.txt model=C:/models/new.gguf"
```

If the `recording.json` is next to the transcript, its marks, gaps and pictures count as well. Without one, the model is told that the recording is from today. Add `device=none` to leave out the graphics card, or `request={...}` for other settings. The rest is at the top of `Evaluate.kt`. The recordings behind the results are named in the files in `src/jvmTest/facts`. Run each at least three times, then read the summaries.

To switch, change `LocalModel.kt`: address with a fixed commit, exact size, SHA-256 and settings. Give the file a new name, and Glaud deletes the old one from people's devices. Then run the tests.

## Tests

| Command | What it covers | Time |
|---|---|---|
| `gradlew :localModels:jvmTest` | Everything, with the packaged llama.cpp and a 1 MB model. Draws the settings to `build/screens` | 10 s |
| `gradlew :localModels:modelTest` | Summarizes a lecture with the phone's model. Needs that model in `models/summary/` and a text in `models/test/lecture.txt`, both at the top of the repository | 1 to 2 min |

## Rules

- A recording that starts must stop the engine at once. `LlamaServerTest` checks this.
- One model in memory at a time.
- Models are downloaded, never committed, and always checked against a hash.
- Do not add a menu of models. People with special wishes can connect their own server.
- Say which numbers were measured and on what. Leave a result out rather than guess it.
