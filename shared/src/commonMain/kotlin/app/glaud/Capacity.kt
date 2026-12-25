package app.glaud

/**
 * What a device has to spare for everything besides recording. Glaud mostly runs behind something else, so it has to stay
 * light: it must not warm up a phone, drain its battery or slow down a computer.
 */
data class Capacity(
    /** Someone has Glaud in front of them. If not, it works with few threads and a low priority. */
    val inFront: Boolean = true,
    /** Enough to write down what was said. */
    val text: Boolean = true,
    /** Enough to tell speakers apart and to summarize. Each takes several times as much as the text. */
    val extras: Boolean = true,
) {
    fun allows(job: Job): Boolean = job.asked || if (job.step == Step.Transcribe) text else extras

    companion object {
        /** It has to last the day, so on battery it only writes the text. */
        fun ofPhone(inFront: Boolean, charging: Boolean, batteryLow: Boolean = false, warm: Boolean = false, hot: Boolean = false) = Capacity(
            inFront,
            text = inFront || !hot && (charging || !batteryLow),
            extras = charging && !warm && !hot,
        )
    }
}
