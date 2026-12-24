package app.glaud

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.PcmSink
import app.glaud.audio.PcmSource
import app.glaud.audio.Resampler
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.toFloats
import app.glaud.audio.toShorts
import java.io.File
import java.io.IOException
import java.nio.ByteOrder

class MicrophoneSource(private val context: Context) : PcmSource {
    private var record = open()
    @Volatile private var closed = false

    @Suppress("MissingPermission") // checked before the recording service starts
    private fun open(): AudioRecord {
        val record = AudioRecord.Builder()
            // No noise gate or automatic gain: phone call processing would cut a professor at the far end of the room.
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO))
            .setBufferSizeInBytes(SAMPLE_RATE * 2 * 2) // two seconds, for when the phone is busy
            // Keeps the microphone ours if another app asks for it. Without this, Android would hand us silence.
            .setPrivacySensitive(true)
            .setContext(context)
            .build()
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            throw IOException("The microphone is not available")
        }
        return record
    }

    override fun read(buffer: ShortArray): Int {
        if (closed) return -1
        val count = record.read(buffer, 0, buffer.size)
        if (count == AudioRecord.ERROR_DEAD_OBJECT) { // Android's audio service restarted
            record.release()
            record = open()
            return 0
        }
        if (count < 0) throw IOException("The microphone stopped working (error $count)")
        return count
    }

    override fun close() {
        closed = true
        record.release()
    }
}

class SpeakerSink : PcmSink {
    private val track = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        .setAudioFormat(format(AudioFormat.CHANNEL_OUT_MONO))
        .setBufferSizeInBytes(SAMPLE_RATE) // half a second
        .build().apply { play() }

    override fun write(samples: ShortArray) {
        if (track.write(samples, 0, samples.size) < 0) throw IOException("Playback stopped")
    }

    override fun close() = track.release()
}

private fun format(channelMask: Int) =
    AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SAMPLE_RATE).setChannelMask(channelMask).build()

/** Decodes any audio file the phone can play into [target]. */
fun importAudio(context: Context, source: Uri, target: File) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, source, null)
        val index = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            ?: throw IOException("There is no audio in this file")
        extractor.selectTrack(index)
        val input = extractor.getTrackFormat(index)
        val decoder = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME)!!)
        try {
            decoder.configure(input, null, null, 0)
            decoder.start()
            OggOpusWriter(target).use { writer -> decode(extractor, decoder, writer) }
        } finally {
            decoder.release()
        }
    } finally {
        extractor.release()
    }
}

private fun decode(extractor: MediaExtractor, decoder: MediaCodec, writer: OggOpusWriter) {
    val info = MediaCodec.BufferInfo()
    var resampler: Resampler? = null
    var inputEnded = false
    while (true) {
        if (!inputEnded) {
            val slot = decoder.dequeueInputBuffer(10_000)
            if (slot >= 0) {
                val size = extractor.readSampleData(decoder.getInputBuffer(slot)!!, 0)
                inputEnded = size < 0
                if (inputEnded) {
                    decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                } else {
                    decoder.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
        }
        val slot = decoder.dequeueOutputBuffer(info, 10_000)
        if (slot < 0) continue
        val samples = ShortArray(info.size / 2)
        val decoded = decoder.getOutputBuffer(slot)!!
        decoded.position(info.offset)
        decoded.order(ByteOrder.nativeOrder()).asShortBuffer().get(samples)
        decoder.releaseOutputBuffer(slot, false)
        if (samples.isNotEmpty()) {
            val current = resampler ?: decoder.outputFormat.let {
                Resampler(it.getInteger(MediaFormat.KEY_SAMPLE_RATE), it.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            }.also { resampler = it }
            writer.write(current.process(samples.toFloats()).toShorts())
        }
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
    }
}
