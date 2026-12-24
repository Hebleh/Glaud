package app.glaud.ai

import app.glaud.Segment
import app.glaud.Transcript
import app.glaud.ai.local.LlamaServer
import app.glaud.ai.local.LocalModel
import app.glaud.store.Mark
import app.glaud.store.Recording
import app.glaud.store.RecordingKind
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

/** Runs the phone's model with the packaged llama.cpp. Skipped unless the model is in `models/` (see docs/DEVELOPING.md). */
class RealSummaryTest {
    @Test
    fun summarizesALectureAndAnswersAQuestion() = runBlocking {
        // On the processor, as on a phone, which also leaves the graphics card to whoever is using this computer.
        val model = LocalModel.phone.run { LocalModel(files, maxContextTokens, request, arguments + listOf("--device", "none")) }
        val file = File("../models", model.files.files.single().path)
        val text = File("../models/test/lecture.txt")
        assumeTrue("model not downloaded", file.exists() && text.exists())
        val sentences = text.readText().trim().split(Regex("(?<=[.?]) "))
        val transcript = Transcript(sentences.mapIndexed { i, s -> Segment(i * 5_000L, i * 5_000L + 4_900, s) })
        val exam = transcript.segments.first { "midterm" in it.text }
        val recording = Recording("20260901-090000-abcd", "Biology 101", RecordingKind.Class, 1_756_700_000_000, marks = listOf(Mark(exam.startMs + 1_000)))
        LlamaServer(packagedLlama, threads = 4).open(file, model, contextTokens = 8_192).use { llm ->
            val summary = Summarizer(llm).summarize(recording, transcript)
            println(summary)
            val question = "When is the lab report due?"
            val answer = llm.generate(buildQuestionPrompt(question, PassageSearch(PassageSearch.passagesOf(recording, transcript)).find(question)), 200)
            println("== $question\n$answer")
            assertContains(summary, "Calvin", ignoreCase = true)
            assertContains(summary, "midterm", ignoreCase = true)
            assertContains(answer, "Friday")
        }
    }
}
