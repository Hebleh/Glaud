package app.glaud.audio

import java.io.Closeable

/** Everything in Glaud records, stores and transcribes 16 kHz mono, which is what the speech model expects. */
const val SAMPLE_RATE = 16_000

/** A live source of such audio. */
interface PcmSource : Closeable {
    /** Blocks until some samples are ready. Returns how many were read, or -1 when the source has ended. */
    fun read(buffer: ShortArray): Int

    /** True while the system has given the microphone to something else, such as a phone call, and only silence arrives here. */
    val muted: Boolean get() = false

    /** Whether this computer's own sound has arrived as well, or null where only the microphone is recorded. */
    val computerHeard: Boolean? get() = null

    /** What people call the microphone, where the system says so. */
    val microphoneName: String? get() = null
}
