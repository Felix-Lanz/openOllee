package dev.openollee.app.integrations

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import dev.openollee.app.protocol.ChimeMelodies
import java.util.concurrent.atomic.AtomicReference

/**
 * Offline Android [AudioTrack] player for app-synthesized watch chime previews.
 */
class ChimeMelodyPlayer {
    private val activeTrack = AtomicReference<AudioTrack?>(null)
    private val evangelionPcm: ShortArray by lazy {
        ChimeMelodies.synthesizePiezoPcm(
            notes = ChimeMelodies.EVANGELION_INTRO_NOTES,
            bpm = ChimeMelodies.EVANGELION_BPM,
            sampleRateHz = ChimeMelodies.DEFAULT_SAMPLE_RATE_HZ,
        )
    }

    fun playEvangelionIntro() {
        playPcm(evangelionPcm, ChimeMelodies.DEFAULT_SAMPLE_RATE_HZ)
    }

    fun stop() {
        activeTrack.getAndSet(null)?.let { track ->
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
            }
            runCatching { track.release() }
        }
    }

    private fun playPcm(samples: ShortArray, sampleRateHz: Int) {
        stop()
        if (samples.isEmpty()) return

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
        if (written <= 0) {
            stop()
            return
        }
        track.setNotificationMarkerPosition(samples.size)
        track.setPlaybackPositionUpdateListener(
            object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(finished: AudioTrack) {
                    if (activeTrack.compareAndSet(finished, null)) {
                        runCatching { finished.stop() }
                        runCatching { finished.release() }
                    }
                }

                override fun onPeriodicNotification(track: AudioTrack) = Unit
            },
        )
        runCatching { track.play() }.onFailure { stop() }
    }
}
