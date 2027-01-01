package app.glaud.local

import app.glaud.data.Folder
import app.glaud.data.MOST_TERMS
import app.glaud.data.Picture
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Segment
import app.glaud.data.Transcript
import app.glaud.recording.Problem
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class SummarizerTest {
    private val recording = Recording("20260901-090000-abcd", "Biology 101", RecordingKind.Class, 1_756_700_000_000)

    private class FakeModel(override val contextTokens: Int = 16_384, val tasks: String = "None", val counted: ((String) -> Int)? = null) : LanguageModel {
        val prompts = ArrayList<String>()
        override suspend fun count(text: String) = counted?.invoke(text) ?: super.count(text)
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
        assertContains(model.prompts.first(), "every hint about what will be in an exam") // whose answer replaces that part
        // The same start lets the second prompt reuse what the model read for the first.
        val shared = model.prompts[0].commonPrefixWith(model.prompts[1])
        assertContains(shared, "Sentence number 89.")
        assertContains(shared, "</text>")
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
            - [ ] Lab report, due Friday (14:05)
            - [ ] Agree on team roles (during the first meeting)
            - [ ] No specific homework or reading assignments were mentioned in the transcript
            * None.
            - No laptops in the exam (50:00)
        """.trimIndent()
        assertEquals(
            listOf("- [ ] Lab report, due Friday (12:30)", "- [ ] Read chapter 7 (48:10)", "- [ ] No laptops in the exam (50:00)"),
            Summarizer.tasksIn(answer),
        )
    }

    /** Losing a task is the worst mistake a summary can make. */
    @Test
    fun noTaskIsLost() {
        val tasks = listOf(
            "- [ ] Сдать лабораторную до пятницы (12:30)", "- [ ] Прочитать седьмую главу (48:10)", "- [ ] Διαβάστε το κεφάλαιο επτά",
            "- [ ] Présenter le budget", "- [ ] Presenter une idée", // almost the same, but not quite
            "- [ ] Anna: show the prototype (during the next meeting)", "- [ ] Send the slides (not assigned)",
            "- [ ] No formula sheet will be given in the exam (01:35)", "- [ ] No proofs discussed today will be in the exam", // hints that begin like "No homework was given"
        )
        assertEquals(tasks, Summarizer.tasksIn(tasks.joinToString("\n")))
    }

    @Test
    fun promotesTopLevelHeadingsOutsideCodeBlocks() {
        val raw = "# Overview\nText\n## Key ideas\n### Sub\n```bash\n# comment\n```\n# Review questions"
        assertEquals(
            "## Overview\nText\n## Key ideas\n### Sub\n```bash\n# comment\n```\n## Review questions",
            Summarizer.normalizeHeadings(raw),
        )
    }

    @Test
    fun aClassWithoutADiscussionHasNoHeadingForOne() {
        val summary = "## Overview\nEnzymes.\n\n## Group discussion\n%s\n\n## To do and exam hints\n- Read chapter 7"
        val without = "## Overview\nEnzymes.\n\n## To do and exam hints\n- Read chapter 7"
        val empty = listOf(
            "No group discussion content was captured in the transcript. Dr. Lee talked.", "*(None)*", "- There was no group discussion.", "Nothing was discussed.", "No group work took place.", "",
        )
        for (nothing in empty) assertEquals(without, Summarizer.withoutEmptyDiscussion(summary.replace("%s", nothing)), nothing)
        val real = listOf(
            "- Ana suggested catalase.", "**Nobody** wants to print the poster.", "- Not all agreed: Ben has a shift.", "- No decision yet: Ana suggested catalase, and Ben wants to ask first.",
            "None of them can print it, so Ben asks in the library.", "- No group has a topic yet.\n- Ana suggested catalase.",
        )
        for (something in real) assertContains(Summarizer.withoutEmptyDiscussion(summary.replace("%s", something)), something)
        assertEquals(without, Summarizer.withoutEmptyDiscussion(without))
    }

    @Test
    fun picturesThatTheModelForgotAreAdded() = runBlocking {
        val withPictures = recording.copy(pictures = listOf(Picture("a.jpg", 65_000), Picture("b.jpg", 130_000)))
        val said = "Sentence number 6. " + "The cell makes energy in this way. ".repeat(4).trim()
        val summary = Summarizer(FakeModel()).summarize(withPictures, lecture(10))
        assertEquals(listOf("## Overview", "Done", "", "## Pictures"), summary.lines().take(4))
        assertContains(summary, "- (Picture 1) 01:05: “Sentence number 3. The cell")
        assertEquals("On the board (Picture 1).\n\n## Pictures\n- (Picture 2) 02:10: “$said…”", Summarizer.withPictures("On the board (Picture 1).\n", withPictures, lecture(10)))
        assertEquals("", Summarizer(FakeModel()).summarize(withPictures, Transcript(emptyList())), "nobody said anything")
    }

    @Test
    fun smallComputersGetTheSmallModel() {
        assertEquals(LocalModel.phone, LocalModel.forComputer(8_500_000_000))
        assertEquals(LocalModel.computer, LocalModel.forComputer(17_000_000_000)) // a 16 GB laptop
        assertEquals(8_192, LocalModel.computer.contextFor(5_000))
        assertEquals(24_576, LocalModel.computer.contextFor(60_000))

        val htpPhone = LlamaServer.Hardware(hasHtp = true, hasOpenCl = true)
        val noHtpPhone = LlamaServer.Hardware(hasOpenCl = true)
        val cpuPc = LlamaServer.Hardware()
        val smallGpuPc = LlamaServer.Hardware(maxGpuVramBytes = 4_000_000_000L)
        val bigGpuPc = LlamaServer.Hardware(maxGpuVramBytes = 8_000_000_000L)
        val mac = LlamaServer.Hardware(hasMetal = true, maxGpuVramBytes = 10_000_000_000L)

        assertEquals(LocalModel.computer, LocalModel.choose(isPhone = true, 16_000_000_000L, htpPhone))
        assertEquals(LocalModel.phone, LocalModel.choose(isPhone = true, 16_000_000_000L, noHtpPhone))
        assertEquals(LocalModel.phone, LocalModel.choose(isPhone = true, 8_000_000_000L, htpPhone))
        assertEquals(LocalModel.computer, LocalModel.choose(isPhone = false, 16_000_000_000L, null))
        assertEquals(LocalModel.computer, LocalModel.choose(isPhone = false, 16_000_000_000L, mac))
        assertEquals(LocalModel.phone, LocalModel.choose(isPhone = false, 16_000_000_000L, cpuPc))
        assertEquals(LocalModel.phone, LocalModel.choose(isPhone = false, 16_000_000_000L, smallGpuPc))
        assertEquals(LocalModel.computer, LocalModel.choose(isPhone = false, 16_000_000_000L, bigGpuPc))
        assertEquals(LocalModel.phone, LocalModel.choose(isPhone = false, 8_000_000_000L, bigGpuPc))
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

    /** Czech takes more than half as many tokens again as English does. */
    @Test
    fun theModelDecidesHowMuchFits() = runBlocking {
        val lecture = lecture(60) // 41,000 characters
        fun pieces(model: FakeModel) = runBlocking { Summarizer(model).summarize(recording, lecture); model.prompts.count { "on this part only" in it } }
        assertEquals(0, pieces(FakeModel(16_384, counted = { it.length / 4 })))
        val czech = FakeModel(16_384, counted = { it.length * 10 / 24 })
        assertEquals(2, pieces(czech))
        assertTrue(czech.prompts.all { it.length * 10 / 24 < 16_384 - Summarizer.PART_TOKENS })
    }

    @Test
    fun aLongListOfTermsTakesItsRoomFromTheText() = runBlocking {
        fun count(text: String) = text.length * 10 / 35
        val model = FakeModel(8_192, counted = ::count)
        Summarizer(model).summarize(recording.copy(folder = Folder("Statistics", terms = List(MOST_TERMS) { "Sentence number $it" })), lecture(60))
        for (prompt in model.prompts) {
            val answer = if ("answer only: None" in prompt) Summarizer.TASK_TOKENS else if ("on this part only" in prompt) Summarizer.PART_TOKENS else Summarizer.ANSWER_TOKENS
            assertTrue(count(prompt) + answer <= 8_192, "${count(prompt)} tokens and $answer for the answer")
        }
    }

    /** The summary of a real lecture had a line about every term on the list, such as "Heisenberg: Physicist mentioned in passing". */
    @Test
    fun aTermThatNeverCameUpIsNotPassedOn() = runBlocking {
        val model = FakeModel()
        Summarizer(model).summarize(recording.copy(folder = Folder("Biology 101", terms = listOf("Cell", "Heisenberg"))), lecture(30))
        for (prompt in model.prompts) assertContains(prompt, "Names and terms: Cell\n")
    }

    /** Otherwise every "reaction" explains what an ion is. */
    @Test
    fun aTermInsideAnotherWordDidNotComeUp() = runBlocking {
        val model = FakeModel()
        val said = Transcript(listOf(Segment(0, 9_000, "The reaction is based on two Protons, says O'Brien.")))
        Summarizer(model).summarize(recording.copy(folder = Folder("Chemistry", terms = listOf("ion", "base", "proton", "Brien"))), said)
        for (prompt in model.prompts) assertContains(prompt, "Names and terms: proton, Brien\n")
    }

    @Test
    fun thereIsRoomForEveryLanguage() {
        val maltese = "Ftakru li l-bidla totali fl-enerġija ħielsa tibqa' eżattament l-istess. ".repeat(50) // 2.1 characters per token
        assertTrue(Summarizer.mostTokens(maltese) + Summarizer.PROMPT_TOKENS > maltese.length / 2.1)
        assertTrue(Summarizer.mostTokens("能量".repeat(500)) >= 1_000)
    }

    @Test
    fun formulasBecomePlainText() {
        // All taken from summaries of a real lecture, except the prices.
        assertEquals("**ΔG** (ΔG < 0)", plainFormulas("**$\\Delta G$** ($\\Delta G < 0$)"))
        assertEquals("Glucose (C₆H₁₂O₆)", plainFormulas("Glucose ($\\text{C}_6\\text{H}_{12}\\text{O}_6$)"))
        assertEquals("by 10⁶ to 10¹⁰ fold", plainFormulas("by $10^6$ to $10^{10}$ fold"))
        assertEquals("A → B → C", plainFormulas("A $\\rightarrow$ B $\\rightarrow$ C"))
        assertEquals("x = (-b ± √(b² - 4ac))/2a", plainFormulas("\$x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}$"))
        assertEquals("-OH, H+, pH, ΔG < 0, MR = MC, ΔG‡", plainFormulas("\$-OH\$, \$H+\$, \$pH\$, \$ΔG < 0\$, \$MR = MC\$, \$ΔG‡\$"))
        assertEquals("-1, 0, MC, MR, AVC, (P - MC) / P, -1 / E", plainFormulas("\$-1\$, \$0\$, \$MC\$, \$MR\$, \$AVC\$, \$(P - MC) / P\$, \$-1 / E\$"))
        assertEquals("|E| < 1, |E| > 1, Markup = -1 / |E|", plainFormulas("\$|E| < 1\$, \$|E| > 1\$, Markup \$= -1 / |E|\$"))
        assertEquals("cheap ($4) vs expensive ($16)", plainFormulas("cheap ($4) vs expensive ($16)"))
        assertEquals("optimal price $18 and not $12", plainFormulas("optimal price $18 and not $12"))
        assertEquals("costs $5, or $10 with lab_kit", plainFormulas("costs $5, or $10 with lab_kit"))
        assertEquals("between $5 to $10", plainFormulas("between $5 to $10"))
        assertEquals("costs $5/lb or $6/lb", plainFormulas("costs $5/lb or $6/lb"))
        assertEquals("price is $5 - $10", plainFormulas("price is $5 - $10"))
        assertEquals("price is $5 ($10 in winter)", plainFormulas("price is $5 ($10 in winter)"))
        for (prices in listOf("S$5-S$10", "HK$50/HK$60", "US$5 = S$7", "$5M-$10M", "$5-a-day", "5$ and 6$")) assertEquals(prices, plainFormulas(prices))
        assertEquals("costs $5 if Q is 3, so P = 5", plainFormulas("costs $5 if \$Q\$ is 3, so \$P = 5\$"))
    }
}
