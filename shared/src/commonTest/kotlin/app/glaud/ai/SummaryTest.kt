package app.glaud.ai

import app.glaud.Segment
import app.glaud.ai.local.LocalModel
import app.glaud.Speaker
import app.glaud.Transcript
import app.glaud.speech.Checkpoint
import app.glaud.store.Library
import app.glaud.store.Mark
import app.glaud.store.Recording
import app.glaud.store.RecordingKind
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class SummaryTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val recording = Recording("20260901-090000-abcd", "Biology 101", RecordingKind.Class, 1_756_700_000_000)

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        root.deleteRecursively()
    }

    private class FakeModel(override val contextTokens: Int = 16_384, val tasks: String = "None") : LanguageModel {
        val prompts = ArrayList<String>()
        override suspend fun generate(prompt: String, maxTokens: Int, onReading: (Float) -> Unit, onText: (String) -> Unit): String {
            prompts += prompt
            onReading(1f)
            return if ("answer only: None" in prompt) tasks else if ("on this part only" in prompt) "- a note" else "## Overview\nDone"
        }
        override fun close() = Unit
    }

    private fun lecture(minutes: Int) = Transcript(
        List(minutes * 3) { Segment(it * 20_000L, it * 20_000L + 19_000, "Sentence number $it. " + "The cell makes energy in this way. ".repeat(6)) },
    )

    @Test
    fun aRecordingThatFitsIsSummarizedInOneGo() = runBlocking {
        val model = FakeModel()
        assertEquals("## Overview\nDone", Summarizer(model).summarize(recording, lecture(30)))
        assertEquals(2, model.prompts.size) // the tasks, then the summary
        assertContains(model.prompts.last(), "exam hints")
        // The same start lets the second prompt reuse what the model read for the first.
        val shared = model.prompts[0].commonPrefixWith(model.prompts[1])
        assertContains(shared, "Sentence number 89.")
    }

    @Test
    fun tasksReplaceWhateverTheSummarySaidAboutThem() = runBlocking {
        val tasks = "Here is the list:\n- [ ] Problem set, due at three (48:21)\n* Read chapter 7\n1. Midterm tomorrow night"
        assertEquals(
            "## Overview\nDone\n\n## To do and exam hints\n- [ ] Problem set, due at three (48:21)\n- [ ] Read chapter 7\n- [ ] Midterm tomorrow night",
            Summarizer(FakeModel(tasks = tasks)).summarize(recording, lecture(10)),
        )
        val summary = "## Overview\nHi\n## To do and exam hints\nNo assignments were mentioned.\n## Review questions\n1. Why?"
        assertEquals(
            "## Overview\nHi\n## To do and exam hints\n- [ ] Midterm\n\n## Review questions\n1. Why?",
            Summarizer.withTasks(summary, listOf("- [ ] Midterm"), "To do and exam hints"),
        )
        for (nothing in listOf("None", "None.", "- None", "- [ ] None.")) assertEquals(emptyList(), Summarizer.tasksIn(nothing))
    }

    @Test
    fun fillerIsNotATask() {
        val answer = """
            Here are the tasks:
            - [ ] Lab report, due Friday (12:30)
            2. Read chapter 7 (48:10)
            - [ ] No specific homework or reading assignments were mentioned in the transcript
            * None.
            - No laptops in the exam (50:00)
        """.trimIndent()
        assertEquals(
            listOf("- [ ] Lab report, due Friday (12:30)", "- [ ] Read chapter 7 (48:10)", "- [ ] No laptops in the exam (50:00)"),
            Summarizer.tasksIn(answer),
        )
    }

    @Test
    fun smallComputersGetTheSmallModel() {
        assertEquals(LocalModel.phone, LocalModel.forComputer(8_500_000_000))
        assertEquals(LocalModel.computer, LocalModel.forComputer(17_000_000_000)) // a 16 GB laptop
        assertEquals(8_192, LocalModel.computer.contextFor(5_000))
        assertEquals(24_576, LocalModel.computer.contextFor(60_000))
    }

    @Test
    fun longLecturesAreSplitWithoutLosingAnything() {
        for (contextTokens in listOf(8_192, 16_384)) runBlocking {
            val model = FakeModel(contextTokens)
            val progress = ArrayList<Float>()
            Summarizer(model).summarize(recording, lecture(180)) { progress += it }
            val parts = model.prompts.filter { "on this part only" in it }
            assertTrue(parts.size in 4..20, "${parts.size} parts")
            repeat(540) { n -> assertEquals(1, parts.count { "Sentence number $n." in it }, "sentence $n") }
            assertEquals(parts.size, model.prompts.count { "answer only: None" in it })
            assertTrue(model.prompts.all { it.length / 4 < contextTokens - Summarizer.ANSWER_TOKENS })
            assertContains(model.prompts.last(), "Combine the notes")
            assertEquals(progress.sorted(), progress)
            assertEquals(1f, progress.last())
        }
    }

    @Test
    fun markedMomentsAreStarred() {
        val transcript = Transcript(listOf(Segment(0, 4_000, "Intro.", 0), Segment(5_000, 9_000, "Know this.", 0)), listOf(Speaker(0, "Dr. Lee")))
        val lines = transcriptLines(transcript, listOf(Mark(6_000, "on the exam")))
        assertEquals(listOf("[00:00] Dr. Lee: Intro.", "★ [00:05] Dr. Lee: Know this. (listener's note: on the exam)"), lines)
        assertContains(buildSummaryPrompt(recording, lines.joinToString("\n")), "Cover every one of them")
        assertFalse("★" in buildSummaryPrompt(recording, "nothing marked"))
    }

    @Test
    fun findsTheRightPassage() {
        val other = recording.copy(id = "20260902-090000-abcd", title = "Economics")
        val passages = PassageSearch.passagesOf(recording, Transcript(listOf(Segment(0, 1, "The deadline for the lab report is Friday."), Segment(2, 3, "Mitochondria produce energy.")))) +
            PassageSearch.passagesOf(other, Transcript(listOf(Segment(0, 1, "Inflation is a rise in prices."))))
        val search = PassageSearch(passages)
        assertEquals("Biology 101", search.find("When are the deadlines for reports?").first().recording.title)
        assertEquals("Economics", search.find("what is inflation").single().recording.title)
        assertTrue(search.find("what is the").isEmpty())
        assertTrue(PassageSearch(emptyList()).find("anything").isEmpty())
        assertContains(buildQuestionPrompt("Why?", passages), "[2] Economics")
    }

    @Test
    fun findsMisheardTechnicalWords() {
        // What a real lecture transcript contained where the professor said "exergonic" and "endergonic".
        val lecture = listOf("An exagonic reaction has a negative delta G.", "Cellulose is a polymer in plants.", "Blood type O is the universal donor.")
        val search = PassageSearch(lecture.flatMap { PassageSearch.passagesOf(recording, Transcript(listOf(Segment(0, 1, it)))) })
        assertContains(search.find("What does exergonic mean?").first().text, "exagonic")
        assertEquals(1, search.find("What is cellulose?").size)
        assertEquals(2, PassageSearch.editDistance("exergonic", "exagonic", limit = 2))
        assertEquals(3, PassageSearch.editDistance("exergonic", "polymer", limit = 2))
    }

    @Test
    fun formulasBecomePlainText() {
        // All taken from summaries of a real lecture, except the prices.
        assertEquals("**ΔG** (ΔG < 0)", plainFormulas("**$\\Delta G$** ($\\Delta G < 0$)"))
        assertEquals("Glucose (C₆H₁₂O₆)", plainFormulas("Glucose ($\\text{C}_6\\text{H}_{12}\\text{O}_6$)"))
        assertEquals("by 10⁶ to 10¹⁰ fold", plainFormulas("by $10^6$ to $10^{10}$ fold"))
        assertEquals("A → B → C", plainFormulas("A $\\rightarrow$ B $\\rightarrow$ C"))
        assertEquals("x = (-b ± √(b² - 4ac))/2a", plainFormulas("\$x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}$"))
        assertEquals("costs $5, or $10 with lab_kit", plainFormulas("costs $5, or $10 with lab_kit"))
    }

    private inner class FakeEngines : Engines {
        var transcriptions = 0
        val started = CompletableDeferred<Unit>()
        var failWith: Throwable? = null
        var stepMs = 0L
        override fun transcribe(audio: File, labelSpeakers: Boolean, checkpoint: Checkpoint, onText: (Transcript) -> Unit, onProgress: (Float) -> Unit): Transcript {
            transcriptions++
            started.complete(Unit)
            failWith?.let { throw it }
            repeat(100) { Thread.sleep(stepMs); onProgress(it / 100f) }
            return lecture(1)
        }
        override suspend fun openLanguageModel(textTokens: Int) = FakeModel()
    }

    @Test
    fun transcribesThenSummarizes() = runBlocking {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        val processor = Processor(library, FakeEngines(), MutableStateFlow(false), scope)
        processor.enqueue(id, Step.Transcribe, Step.Summarize)
        withTimeout(5_000) { processor.jobs.first { it.isEmpty() } }
        assertEquals("## Overview\nDone", library.summary(id))
        assertEquals("Done", processor.answer("which sentence number").text.lines().last())
    }

    @Test
    fun recordingInterruptsProcessingWhichStartsOverAfterwards() = runBlocking {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        val engines = FakeEngines().apply { stepMs = 5 }
        val isRecording = MutableStateFlow(false)
        val processor = Processor(library, engines, isRecording, scope)
        processor.enqueue(id, Step.Transcribe)
        engines.started.await()
        isRecording.value = true
        withTimeout(5_000) { processor.jobs.first { jobs -> jobs.single().progress == null } }
        delay(100)
        assertEquals(1, engines.transcriptions)
        assertFalse(library.items.value.single().hasTranscript)
        isRecording.value = false
        withTimeout(5_000) { processor.jobs.first { it.isEmpty() } }
        assertEquals(2, engines.transcriptions)
        assertTrue(library.items.value.single().hasTranscript)
    }

    @Test
    fun aFailureIsReportedAndTheQueueMovesOn() = runBlocking {
        val library = Library(root)
        val first = library.create(RecordingKind.Class).id
        val second = library.create(RecordingKind.Class).id
        val engines = FakeEngines().apply { failWith = OutOfMemoryError("too big") }
        val processor = Processor(library, engines, MutableStateFlow(false), scope)
        processor.enqueue(first, Step.Transcribe)
        withTimeout(5_000) { processor.jobs.first { it.isEmpty() } }
        assertEquals("too big", library.get(first)?.error)
        engines.failWith = null
        processor.enqueue(second, Step.Transcribe)
        withTimeout(5_000) { processor.jobs.first { it.isEmpty() } }
        assertTrue(library.items.value.first { it.recording.id == second }.hasTranscript)
    }

    @Test
    fun aTranscriptThatKeepsCrashingIsGivenUpOn() = runBlocking {
        val id = Library(root).create(RecordingKind.Class).id
        // Each crash takes the whole app with it, so only what is on disk counts.
        repeat(Processor.MAX_ATTEMPTS) { Library(root).update(id) { it.copy(attempts = it.attempts + 1) } }
        val library = Library(root)
        val engines = FakeEngines()
        val processor = Processor(library, engines, MutableStateFlow(false), scope)
        processor.enqueue(id, Step.Transcribe)
        withTimeout(5_000) { processor.jobs.first { it.isEmpty() } }
        assertEquals(0, engines.transcriptions)
        assertContains(library.get(id)?.error.orEmpty(), "The audio is safe")
    }

    @Test
    fun rawTextIsSavedEvenIfTheRestFails() = runBlocking {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        val engines = object : Engines {
            override fun transcribe(audio: File, labelSpeakers: Boolean, checkpoint: Checkpoint, onText: (Transcript) -> Unit, onProgress: (Float) -> Unit): Transcript {
                onText(lecture(3))
                error("the phone ran out of memory")
            }
            override suspend fun openLanguageModel(textTokens: Int) = error("no model")
        }
        val processor = Processor(library, engines, MutableStateFlow(false), scope)
        processor.enqueue(id, Step.Transcribe, Step.Summarize)
        withTimeout(5_000) { processor.jobs.first { it.isEmpty() } }
        assertEquals(lecture(3), library.transcript(id))
    }

    @Test
    fun exportsNameWhatWasNotRecorded() {
        val transcript = Transcript(listOf(Segment(0, 5_000, "Before"), Segment(60_000, 65_000, "After")))
        assertEquals(
            listOf("[00:00] Before", "[00:06] (02:00 not recorded here)", "[01:00] After"),
            transcriptLines(transcript, emptyList(), listOf(app.glaud.store.Gap(6_000, 120_000))),
        )
        val audio = buildSummaryPrompt(recording.copy(marks = listOf(Mark(65_000))), "", Stage.Audio)
        assertContains(audio, "attached recording")
        assertContains(audio, "01:05")
        assertFalse("<text>" in audio)
    }
}
