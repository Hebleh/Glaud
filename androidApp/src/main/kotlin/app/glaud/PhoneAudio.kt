package app.glaud

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Process
import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.PcmSink
import app.glaud.audio.PcmSource
import app.glaud.audio.Resampler
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.toFloats
import app.glaud.audio.toShorts
import app.glaud.data.attempt
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class MicrophoneSource(private val context: Context) : PcmSource {
    private val record = open()
    private val reading = ReentrantLock()
    @Volatile private var closed = false

    /** Calls, voice assistants and filming with sound get the microphone to themselves. Everything else has to wait for us. */
    @Volatile override var muted = false
        private set
    private val watcher = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            muted = configs.any { it.clientAudioSessionId == record.audioSessionId && it.isClientSilenced }
        }
    }

    init {
        attempt { record.registerAudioRecordingCallback(Runnable::run, watcher) }
    }

    @Suppress("MissingPermission") // checked before the recording service starts
    private fun open(): AudioRecord {
        val record = AudioRecord.Builder()
            // No noise gate or automatic gain: phone call processing would cut a professor at the far end of the room.
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO))
            .setBufferSizeInBytes(SAMPLE_RATE * 2 * 5) // five seconds, for when the phone is busy
            // Keeps the microphone ours if another app asks for it. Without this, Android would hand us silence.
            .setPrivacySensitive(true)
            .setContext(context)
            .build()
        record.preferredDevice = builtIn()
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            throw IOException("The microphone is not available")
        }
        return record
    }

    /**
     * Stays with the phone's own microphone, because earphones plugged in halfway hear their wearer instead of the room.
     * One that is already connected is there on purpose, so then Android chooses as usual.
     */
    private fun builtIn(): AudioDeviceInfo? {
        val microphones = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
        val external = listOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADSET)
        return microphones.find { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }.takeIf { microphones.none { it.type in external } }
    }

    override fun read(buffer: ShortArray): Int {
        if (closed) return -1
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val count = reading.withLock { record.read(buffer, 0, buffer.size) }
        if (count < 0) throw IOException("The microphone stopped working (error $count)") // the recorder opens it again
        return count
    }

    override fun close() {
        if (closed) return
        closed = true
        attempt { record.stop() } // wakes a read that is stuck
        // Releasing it under a running read would crash the app. Leaking a broken microphone is better.
        if (reading.tryLock(1, TimeUnit.SECONDS)) {
            try {
                record.release()
            } finally {
                reading.unlock()
            }
        }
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
    if (OggOpusWriter.import({ context.contentResolver.openInputStream(source) ?: throw IOException("The other app did not hand it over") }, target)) return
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

/** Converts a recording to M4A, about 22 MB an hour. Chat apps do not all take Opus files. */
fun exportM4a(source: File, target: File, onProgress: (Float) -> Unit = {}) {
    val length = OggOpusReader.durationMs(source).coerceAtLeast(1)
    val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
        setInteger(MediaFormat.KEY_BIT_RATE, 48_000)
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
    }
    val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    val muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    try {
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        OggOpusReader(source).use { reader -> encode(reader, encoder, muxer) { onProgress((it.toFloat() / length).coerceAtMost(1f)) } }
        muxer.stop()
    } finally {
        encoder.release()
        muxer.release()
    }
}

private fun encode(reader: OggOpusReader, encoder: MediaCodec, muxer: MediaMuxer, onMs: (Long) -> Unit) {
    val info = MediaCodec.BufferInfo()
    var block = ShortArray(0)
    var used = 0
    var samples = 0L
    var inputEnded = false
    var track = -1
    while (true) {
        val slot = if (inputEnded) -1 else encoder.dequeueInputBuffer(10_000)
        if (slot >= 0) {
            val time = samples * 1_000_000 / SAMPLE_RATE
            if (used == block.size) {
                block = reader.read() ?: ShortArray(0)
                used = 0
                onMs(samples * 1000 / SAMPLE_RATE)
            }
            if (block.isEmpty()) {
                encoder.queueInputBuffer(slot, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputEnded = true
            } else {
                val buffer = encoder.getInputBuffer(slot)!!.apply { clear() }.order(ByteOrder.nativeOrder()).asShortBuffer()
                val count = minOf(buffer.remaining(), block.size - used)
                buffer.put(block, used, count)
                used += count
                samples += count
                encoder.queueInputBuffer(slot, 0, count * 2, time, 0)
            }
        }
        val out = encoder.dequeueOutputBuffer(info, if (inputEnded) 10_000 else 0)
        if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            track = muxer.addTrack(encoder.outputFormat)
            muxer.start()
        }
        if (out < 0) continue
        val isAudio = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
        if (isAudio) muxer.writeSampleData(track, encoder.getOutputBuffer(out)!!, info)
        encoder.releaseOutputBuffer(out, false)
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
    }
}
