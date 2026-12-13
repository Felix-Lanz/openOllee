package dev.openollee.app.integrations

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import dev.openollee.app.protocol.ChimeMelodies
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Offline Android [AudioTrack] player for app-synthesized watch chime previews.
 * All PCM synthesis and AudioTrack setup runs on a dedicated background worker so
 * tapping "Play Eva Intro" never stalls the UI main thread.
 */
class ChimeMelodyPlayer {
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OpenOllee-ChimeSynth").apply { isDaemon = true }
    }
    private val activeTrack = AtomicReference<AudioTrack?>(null)
    private val playGeneration = AtomicLong(0L)

    @Volatile
    private var cachedEvangelionPcm: ShortArray? = null

    fun playEvangelionIntro() {
        val gen = playGeneration.incrementAndGet()
        worker.execute {
            if (playGeneration.get() != gen) return@execute
            val pcm = cachedEvangelionPcm ?: ChimeMelodies.synthesizePiezoPcm(
                notes = ChimeMelodies.EVANGELION_INTRO_NOTES,
                bpm = ChimeMelodies.EVANGELION_BPM,
                sampleRateHz = ChimeMelodies.DEFAULT_SAMPLE_RATE_HZ,
            ).also { cachedEvangelionPcm = it }

            if (playGeneration.get() != gen) return@execute
            playPcmOnWorker(pcm, ChimeMelodies.DEFAULT_SAMPLE_RATE_HZ, gen)
        }
    }

    fun stop() {
        playGeneration.incrementAndGet()
        worker.execute { releaseActiveTrack() }
    }

    fun release() {
        playGeneration.incrementAndGet()
        worker.execute { releaseActiveTrack() }
        worker.shutdown()
    }

    private fun releaseActiveTrack() {
        activeTrack.getAndSet(null)?.let { track ->
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
            }
            runCatching { track.release() }
        }
    }

    private fun playPcmOnWorker(samples: ShortArray, sampleRateHz: Int, gen: Long) {
        releaseActiveTrack()
        if (samples.isEmpty() || playGeneration.get() != gen) return

        val byteLength = samples.size * 2
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRateHz)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(byteLength)
            .build()

        activeTrack.set(track)
        val written = track.write(samples, 0, samples.size)
        if (written <= 0 || playGeneration.get() != gen) {
            releaseActiveTrack()
            return
        }
        runCatching { track.play() }.onFailure { releaseActiveTrack() }
    }
}
