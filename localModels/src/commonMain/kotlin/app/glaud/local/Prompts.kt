package app.glaud.local

import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.prompt.WITH_HEADINGS
import app.glaud.prompt.buildPrompt
import app.glaud.prompt.outline
import app.glaud.prompt.sourceOf

/*
 * What only local models are asked. The main prompt, `buildSummaryPrompt`, belongs to the base app, because it is also
 * what people paste into chat apps. To give local models another one, write it here instead of changing that.
 */

/**
 * Only what the listener has to do, and for a class also what will be in an exam, because the answer replaces that whole
 * part of the summary. Small models overlook a deadline mentioned in passing unless asked for it alone. It starts exactly
 * like `buildSummaryPrompt`, so the model reads the transcript once for both.
 */
internal fun buildTasksPrompt(recording: Recording, transcript: String): String {
    val task = when (recording.kind) {
        RecordingKind.Class -> "List everything the class still has to do or prepare, every exam, quiz, deadline or schedule change that was mentioned, and every hint about what will be in an exam or will not be, with what exactly it is about. If a group shared out work, also list who does what. Leave out a time that was suggested and then changed or turned down."
        RecordingKind.Meeting -> "List every task that someone still has to do after the meeting, with who does it, and every deadline or next meeting that was mentioned. Leave out what was done during the meeting."
        RecordingKind.Note -> "List everything I said I have to do."
    }
    return buildPrompt(
        recording, "Below is the transcript of ${sourceOf(recording)}. My request comes after it.", transcript,
        "$task These are often said in passing, mostly in the first and last minutes. Write one short line for each, starting with \"- [ ] \". " +
            "Include when it is due or takes place, in the words that were used, unless nothing was said about that. " +
            "End each line with its time in the transcript in parentheses. " +
            "Do not list any other topics that were taught or discussed. If there is nothing to list, answer only: None",
    )
}

/** For a recording that is too long for the model: notes on each part, which [buildCombinePrompt] then puts together. */
internal fun buildPartPrompt(recording: Recording, part: String, number: Int, of: Int): String = buildPrompt(
    recording, "Below is part $number of $of of the transcript of ${sourceOf(recording)}. My request comes after it.", part,
    "Write detailed bullet-point notes on this part only. Keep every concept, definition, example, name, number, date and task.",
)

internal fun buildCombinePrompt(recording: Recording, notes: String): String = buildPrompt(
    recording, "Below are notes on consecutive parts of ${sourceOf(recording)}. My request comes after them.", notes,
    "Combine the notes into a single summary $WITH_HEADINGS Merge repeated points.", outline(recording.kind),
)
