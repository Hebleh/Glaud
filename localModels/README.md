# Local models

How Glaud writes summaries without the internet, how the current models were chosen, and what to try next. Speech recognition is separate and not covered here.

**Everything is in this folder, and nothing else in Glaud depends on it.** Local summaries are a convenience. The recording, the transcript and the export to a chat app work without them.

## How it connects to the app

The base app only knows the interface in [`LocalModels.kt`](../shared/src/commonMain/kotlin/app/glaud/work/LocalModels.kt): summarize this, answer that, and draw your part of the settings. It finds this module when first used, through `META-INF/services`. If that fails, it carries on without.

- The base app decides **when**. Recordings and transcripts always come first, so a summary can be cancelled at any moment and asked for again later.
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

A one-part summary takes two questions: first the tasks and deadlines, then the summary. Longer transcripts ask about parts and combine their notes.

## The current choice

| Device | Model | Download |
|---|---|---|
| Phone (≤ 12 GB RAM, or without Hexagon NPU access), Mac (≤ 12 GB RAM), PC (≤ 12 GB RAM, or < 6 GB GPU VRAM) | Qwen3.5 4B, Q4_0 | 2.6 GB |
| Phone (> 12 GB RAM with Hexagon NPU), Mac (> 12 GB RAM), PC (> 12 GB RAM with ≥ 6 GB GPU VRAM) | Qwen3.5 9B, Q4_0 | 5.4 GB |

Both models are Apache 2.0, run on `llama.cpp` `b13712` with `-fa on -ctk q8_0 -ctv q8_0`, `temperature = 0.3`, `top_p = 0.9`, `top_k = 20`, `min_p = 0`, and `enable_thinking: false`.

Selection is automatic via `LocalModel.choose` in `LocalModel.kt` and `LlamaServer.probeHardware` in `LlamaServer.kt`:

- **Android (Snapdragon build):** probes `llama-server --list-devices` (setting `LD_LIBRARY_PATH` system-first with `/system/lib64:/vendor/lib64` and `ADSP_LIBRARY_PATH` so vendor `libc++` does not shadow system `libc++`). Runs `HTP0 -ngl 99 --fit off` → `GPUOpenCL -ngl 99 --fit off` → `--device none`. `--fit off` is required because `llama-server` enables `--fit` by default, and `HTP0` reports `0 MiB` free memory.
- **Desktop:** uses the default GPU, falling back to `--device none` if it fails or crashes.
- **Own server:** LM Studio, Ollama, llama.cpp or vLLM on ports `1234`, `11434`, `8080`, `8000` (or any OpenAI-compatible API address).

`Summarizer.kt` keeps `buildSummaryPrompt` for the summary call (preserving the shared transcript prefix so call #2 reuses the KV cache), promotes stray H1 headings (`# `) to H2 (`## `) outside code blocks, filters in-meeting/unassigned task noise, deduplicates tasks ignoring trailing timestamps, and converts LaTeX math (including signed numbers, short acronyms, chemical ions, Greek letters and simple algebraic expressions) to plain symbols via `Formulas.kt`.

## Results

### Phase 2 — Verified via `:localModels:evaluate` (current code)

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

*Not yet measured on a real MacBook Air M3 for Qwen3.5 9B (the earlier `b13368` Bonsai 27B measurement was 46 t/s read / 10 t/s write, 5m46s for a 29-min lecture).*

### BigMoeOnEdge

[BigMoeOnEdge](https://github.com/Helldez/BigMoeOnEdge) `v0.59.0` (Apache 2.0) streams MoE experts from storage so a 20.6 GiB `Qwen3.6 35B-A3B` fits in less RAM. On a 16 GB laptop simulation (`--cache-mb 6000 --overlap -t 4`, 5K-token biology prompt + 256 output tokens, RTX 3090 prefill + CPU-4T decode):

- Wall time: `204.1 s` (`282.2 ms/tok`, ~3.5 t/s decode ceiling), `87%` expert cache hit rate.
- Flash read: `4,129.5 MiB` during decode alone (plus streaming reads during prefill).

It is not used as the default because `Qwen3.5 9B` (5.4 GB) comes within ~1% of 35B's quality with zero flash streaming and ~10× faster speeds.

## What to try next

1. **Measure Qwen3.5 9B on the MacBook Air M3 (16 GB)** to confirm memory headroom and wall-clock time on a 50-minute class.
2. **Test `GPUOpenCL` fallback on a non-Hexagon phone** (or an Android device where the FastRPC HAL is restricted).
3. **Per-course word lists** to fix misheard proper nouns (like "Cima" heard as "SEMA") where text context alone gives no clue.
4. **Optional overnight MoE mode** (BigMoeOnEdge) only if users ask for a plugged-in, >20 GB tier.

### Measuring on a phone

This installs a separate test app (`app.glaud.local.test`), so it is safe on a phone with real recordings. It runs the engine exactly as Glaud does, and writes the speed to the log:

```powershell
.\gradlew.bat :localModels:assembleAndroidDeviceTest
adb install -r -t localModels/build/outputs/apk/androidTest/localModels-androidTest.apk
adb push model.gguf /data/local/tmp/model.gguf
adb shell am instrument -w -e model /data/local/tmp/model.gguf app.glaud.local.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s GlaudTest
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

If the `recording.json` is next to the transcript, its marks, gaps and pictures count as well. Add `device=none` to leave out the graphics card, or `request={...}` for other settings. The rest is at the top of `Evaluate.kt`. The recordings behind the results are named in the files in `src/jvmTest/facts`. Run each at least three times, then read the summaries.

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
