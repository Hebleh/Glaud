# Local models

How Glaud writes summaries without the internet, how the current models were chosen, and what to try next. Speech recognition is separate and not covered here.

Local summaries are a convenience. The recording, the transcript and the export to a chat app must keep working when they fail.

## Where things are

| Part | Where |
|---|---|
| The model for each kind of device, with its settings | `shared/src/commonMain/kotlin/app/glaud/ai/local/LocalModel.kt` |
| Starting and stopping the engine | `LlamaServer.kt`, next to it |
| The engine: official llama.cpp builds, pinned by hash | `native/llama/build.gradle.kts`, version in `gradle/libs.versions.toml` |
| Talking to a model, local or your own server | `ai/ChatServer.kt`, `ai/OwnServers.kt` |
| What the model is asked | `ai/SummaryPrompt.kt` and `ai/Summarizer.kt` |
| Scoring a change on real recordings | `shared/src/jvmTest/kotlin/app/glaud/eval/Evaluate.kt` |

Glaud starts the packaged `llama-server` as a separate program for each job and stops it afterwards. A crash or a full memory in the engine therefore cannot touch a recording. It only listens on the device itself, with a new random key each time.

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

Afterwards the question about tasks was reworded, because every model filled the list with things like "change the slide". With the final wording the 27B scored 17, 15 and 14.

### Speed

Reading speed matters most: a 50-minute class is about 10,400 tokens to read and 1,300 to write.

| Where | Model | Reads per second | Writes per second |
|---|---|---|---|
| Four cores of a Ryzen 9 5900XT | E2B, 4-bit | 308 tokens | 27 |
| | E4B, 4-bit | 82 | 14 |
| | Ternary 4B | 29 | 19 |
| | Ternary 9B | 16 | 11 |
| An Apple laptop, through LM Studio | E4B | 220 | not measured |

With an RTX 3090 and a 3080 Ti, the 27B summarizes a class in 26 to 39 seconds.

**Nothing has been measured on a phone, and the 27B has not run on a Mac.** Going by E4B, expect it to read a 50-minute class in about five minutes on a MacBook Air. That is an estimate.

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
3. **Run the 27B on the Mac** while other apps are open. If 9.7 GB is too much for a 16 GB Mac in daily use, the ternary 9B needs 3.7 GB.
4. **Better questions.** The task list and misheard words are the weakest parts. Changes to `SummaryPrompt.kt` also change what is exported to chat apps, so check both.
5. **Choose by graphics memory on Windows.** A PC without a graphics card gets the 27B too, which is slow there.

### Measuring on a phone

This leaves the app alone. Unpack `llama-b13368-bin-android-arm64-snapdragon.tar.gz` from the [llama.cpp release](https://github.com/ggml-org/llama.cpp/releases/tag/b13368), then:

```powershell
adb push llama-b13368 /data/local/tmp/llama
adb push model.gguf /data/local/tmp/model.gguf
adb shell "cd /data/local/tmp/llama && chmod +x llama-bench && LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=. ./llama-bench -m ../model.gguf --list-devices"
adb shell "cd /data/local/tmp/llama && LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=. ./llama-bench -m ../model.gguf -dev none -t 4 -p 2048 -n 64"
```

Then replace `none` with each device from the list. Run every test twice, because phones slow down when they get warm. Delete both from `/data/local/tmp` afterwards.

To package that build, change the `android` entry in `native/llama/build.gradle.kts`. The app also has to declare `libOpenCL.so` and `libcdsprpc.so` with `<uses-native-library android:required="false">`. If the chip fails, `LlamaServer` already starts again on the processor.

### Trying another model

Any GGUF file works, without changing the app:

```powershell
.\gradlew.bat :shared:evaluate --args="C:/audio/lecture.mp4 C:/audio/out facts=C:/audio/facts.txt model=C:/models/new.gguf"
```

Add `device=none` to leave out the graphics card, `request={...}` for other settings, and `steps=summarize` to reuse a transcript. The recordings behind the results are named at the top of the files in `shared/src/jvmTest/facts`. Run each at least three times, then read the summaries.

To switch, change `LocalModel.kt`: address with a fixed commit, exact size, SHA-256 and settings. Give the file a new name, and Glaud deletes the old one from people's devices. Then run `gradlew :shared:modelTest`.

## Rules

- A recording that starts must stop the engine at once. `LlamaServerTest` checks this.
- One model in memory at a time.
- Models are downloaded, never committed, and always checked against a hash.
- Do not add a menu of models. People with special wishes can connect their own server.
- Say which numbers were measured and on what. Leave a result out rather than guess it.
