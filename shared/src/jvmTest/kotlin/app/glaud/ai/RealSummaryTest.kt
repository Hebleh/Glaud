package app.glaud.ai

import app.glaud.Segment
import app.glaud.Transcript
import app.glaud.store.Mark
import app.glaud.store.Recording
import app.glaud.store.RecordingKind
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

/** Runs Gemma on the CPU. Skipped unless the model has been downloaded to `models/` (see docs/DEVELOPING.md). */
class RealSummaryTest {
    @Test
    fun summarizesALectureAndAnswersAQuestion() = runBlocking {
        val model = File("../models/gemma/gemma-4-E2B-it.litertlm")
        val text = File("../models/test/lecture.txt")
        assumeTrue("model not downloaded", model.exists() && text.exists())
        val sentences = text.readText().trim().split(Regex("(?<=[.?]) "))
        val transcript = Transcript(sentences.mapIndexed { i, s -> Segment(i * 5_000L, i * 5_000L + 4_900, s) })
        val exam = transcript.segments.first { "midterm" in it.text }
        val recording = Recording("20260901-090000-abcd", "Biology 101", RecordingKind.Class, 1_756_700_000_000, marks = listOf(Mark(exam.startMs + 1_000)))
        var started = System.nanoTime()
        fun lap(what: String) {
            println("== $what: %.1f s".format((System.nanoTime() - started) / 1e9))
            started = System.nanoTime()
        }
        LiteRtModel.open(model, contextTokens = 8_192, cpuThreads = 4, allowGpu = false).use { llm ->
            lap("load")
            val summary = Summarizer(llm, 8_192).summarize(recording, transcript)
            lap("summary")
            println(summary)
            val question = "When is the lab report due?"
            val answer = llm.generate(buildQuestionPrompt(question, PassageSearch(PassageSearch.passagesOf(recording, transcript)).find(question)), 200)
            lap("answer")
            println(answer)
            assertContains(summary, "Calvin", ignoreCase = true)
            assertContains(summary, "midterm", ignoreCase = true)
            assertContains(answer, "Friday")
        }
    }
}
