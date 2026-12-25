# Local models

How Glaud writes summaries without the internet, how the current models were chosen, and what to try next. Speech recognition is separate and not covered here.

**Everything is in this folder, and nothing else in Glaud depends on it.** Local summaries are a convenience. The recording, the transcript and the export to a chat app work without them.

## How it connects to the app

The base app only knows the interface in [`LocalModels.kt`](../shared/src/commonMain/kotlin/app/glaud/LocalModels.kt): summarize this, answer that, and draw your part of the settings. It finds this module when it starts, through `META-INF/services`. If that fails, it carries on without.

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

Each summary takes two questions: first the tasks and deadlines, then the summary. The transcript comes first in both, so the second question reuses what was already read.

## The current choice

| Device | Model | Download | Memory in use |
|---|---|---|---|
| Phone, or a computer with less than 12 GB of memory | Gemma 4 E4B, 4-bit | 4.2 GB | 5.3 GB |
| Computer | Ternary Bonsai 27B, 2-bit | 7.7 GB | 9.7 GB |

There is one per device on purpose, so nobody has to choose.

- **Computer:** of everything that fits in 16 GB, the 27B made the fewest wrong statements in the summaries that were read. It needs a graphics card or an Apple chip. On a processor alone it takes very long.
- **Phone:** the 9B ternary model scores higher, but reads about five times slower on a processor. On classes alone the two are level.

## Results

Three public recordings, summarized three times each with the app's own code. The numbers are how many facts from a hand-written list the summary contains. Runs of the same model differ by up to 3 facts, so small differences mean nothing.

| Model | Size | Biology class (20) | Economics class (19) | Meeting (14) | Average |
|---|---|---|---|---|---|
| Qwen3.6 35B-A3B, 4-bit | 22.1 GB | 19, 20, 19 | 15, 16, 14 | 14, 13, 14 | 91% |
| Ternary Bonsai 9B, maker's settings | 2.6 GB | 18, 17, 14 | 14, 14, 14 | 13, 12, 13 | 83% |
| **Ternary Bonsai 27B, temperature 0.3** | 7.7 GB | 17, 18, 17 | 14, 15, 12 | 12, 13 | 83% |
| Ternary Bonsai 4B, temperature 0.3 | 1.2 GB | 13, 11, 17 | 16, 16, 16 | 12, 13, 13 | 81% |
| Ternary Bonsai 27B, maker's settings | 7.7 GB | 16, 17, 18 | 16, 14, 13 | 11, 11, 12 | 80% |
| Gemma 4 26B-A4B, 4-bit | 14.2 GB | 18, 16, 15 | 14, 12, 13 | 12, 13, 13 | 80% |
| Ternary Bonsai 9B, temperature 0.3 | 2.6 GB | 16, 15, 17 | 17, 13, 15 | 10, 11, 11 | 78% |
| Gemma 4 12B, 4-bit | 7.0 GB | 16, 16, 15 | 16, 14, 16 | 10, 12, 9 | 78% |
| **Gemma 4 E4B, 4-bit** | 4.2 GB | 15, 15, 13 | 14, 16, 16 | 8, 9, 6 | 69% |
| Gemma 4 E2B, 4-bit | 2.6 GB | 10, 14, 10 | 10, 13, 11 | 10, 10, 10 | 63% |
| Gemma 4 E4B, 2-bit | 3.2 GB | 4, 3, 5 | 5, 8, 5 | 5, 5, 3 | 28% |
| Gemma 4 E2B, 2-bit | 2.2 GB | 4, 4, 3 | 4, 3, 2 | 2, 2, 2 | 16% |

For comparison, a 31B model at 5 bits on a PC's own server found all 20 biology facts.

**The list does not catch wrong statements.** One or two summaries per model were read against the transcript:

- **27B:** accurate, with one slip, which mixed up activation energy and ΔG.
- **12B:** nearly as good. One wrong formula, and a guessed deadline.
- **9B:** small errors, such as an example told backwards and a guessed deadline.
- **E4B:** long and mostly right, but copies misheard words, such as "hexagonic".
- **4B:** garbles the task list and invents details, despite its score.
- **2-bit Gemma:** unusable. Much of the content is made up.

Afterwards the question about tasks was reworded, because every model filled the list with things like "change the slide". With the final wording, one run each:

| Model | Biology class (20) | Economics class (19) | Meeting (14) |
|---|---|---|---|
| Ternary Bonsai 27B, on a graphics card | 17 | 15 | 14 |
| Gemma 4 E4B, on four processor cores | 14 | 16 | 11 |

### Speed

Reading speed matters most: a 50-minute class is about 10,400 tokens to read and 1,300 to write.

| Where | Model | Reads per second | Writes per second |
|---|---|---|---|
| Four cores of a Ryzen 9 5900XT | E2B, 4-bit | 308 tokens | 27 |
| | E4B, 4-bit | 82 | 14 |
| | Ternary 4B | 29 | 19 |
| | Ternary 9B | 16 | 11 |
| An Apple laptop, through LM Studio | E4B | 220 | not measured |
| MacBook Air, M3, 16 GB | **Ternary 27B** | 46 | 10 |

With an RTX 3090 and a 3080 Ti, the 27B summarizes a class in 26 to 39 seconds.

**Nothing has been measured on a phone.** On the MacBook Air, the 27B summarized a 29-minute lecture in 5 minutes and 46 seconds, so a 50-minute class should take 7 to 8. Its memory filled up to the yellow level in Activity Monitor, and 3 GB of other programs moved to the disk. A recording that ran at the same time lost nothing.

### BigMoeOnEdge

[BigMoeOnEdge](https://github.com/Helldez/BigMoeOnEdge) runs models larger than the memory by reading the needed parts from storage. It would bring the best model in the table, the 35B, to a phone. Version 0.59.0 with a 4.3 GB cache, on eight cores of the PC:

- It read the class in 144 seconds (72 tokens a second) and wrote 4 tokens a second, so about 8 minutes in all.
- It used 10 GB of memory and read 31 GB from the drive for the one class.
- Its makers report 5 to 6 tokens a second for writing on a 12 GB phone.

It is not used because it needs a 21 GB download, a second engine, and heavy reading from the phone's storage for every class. It is worth another look for work done overnight on a charger.

## What to try next

In order of what it is likely to bring:

1. **Measure on the real phone.** Everything about the phone's choice rests on a PC's processor.
2. **Use the phone's graphics or AI chip.** llama.cpp publishes a Snapdragon build with both. If the ternary 9B reads fast there, it should replace E4B.
3. **Use the 27B on a Mac with 16 GB in daily life.** It works, but the memory is tight. If other apps get slow meanwhile, the ternary 9B needs 3.7 GB.
4. **Better questions.** The task list and misheard words are the weakest parts. `Prompts.kt` is only for local models. `SummaryPrompt.kt` in the base app also changes what chat apps get, so check both.
5. **Choose by graphics memory on Windows.** A PC without a graphics card gets the 27B too, which is slow there.

### Measuring on a phone

This installs a separate test app, so it is safe on a phone with real recordings. It runs the engine exactly as Glaud does, and writes the speed to the log:

```powershell
.\gradlew.bat :localModels:assembleAndroidDeviceTest
adb install -r -t localModels/build/outputs/apk/androidTest/localModels-androidTest.apk
adb push model.gguf /data/local/tmp/model.gguf
adb shell am instrument -w -e model /data/local/tmp/model.gguf app.glaud.local.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s GlaudTest
```

To compare the processor with the phone's other chips, unpack `llama-b13368-bin-android-arm64-snapdragon.tar.gz` from the [llama.cpp release](https://github.com/ggml-org/llama.cpp/releases/tag/b13368), then:

```powershell
adb push llama-b13368 /data/local/tmp/llama
adb push model.gguf /data/local/tmp/model.gguf
adb shell "cd /data/local/tmp/llama && chmod +x llama-bench && LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=. ./llama-bench -m ../model.gguf --list-devices"
adb shell "cd /data/local/tmp/llama && LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=. ./llama-bench -m ../model.gguf -dev none -t 4 -p 2048 -n 64"
```

Then replace `none` with each device from the list. Run every test twice, because phones slow down when they get warm. Delete both from `/data/local/tmp` afterwards.

To package that build, change the `android` entry in `llama/build.gradle.kts`. The app also has to declare `libOpenCL.so` and `libcdsprpc.so` with `<uses-native-library android:required="false">`. If the chip fails, `LlamaServer` already starts again on the processor.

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
