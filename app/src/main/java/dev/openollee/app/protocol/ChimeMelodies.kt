package dev.openollee.app.protocol

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure-JVM piezo buzzer melody definitions and 16-bit PCM synthesizer.
 *
 * Used by the Android app to play custom chimes (such as "A Cruel Angel's Thesis" for Chime #1)
 * on the phone speaker, since the Ollee Watch's closed STM32WB55 firmware does not expose a BLE
 * command to upload custom buzzer note sequences to the watch PCB.
 */
data class MelodyNote(
    val frequencyHz: Double,
    val beats: Double,
)

object ChimeMelodies {
    const val DEFAULT_SAMPLE_RATE_HZ: Int = 22_050
    const val EVANGELION_BPM: Double = 128.0

    // Pitch frequencies (equal temperament, A4 = 440 Hz)
    private const val C5 = 523.25
    private const val EB5 = 622.25
    private const val F5 = 698.46
    private const val G5 = 783.99
    private const val AB5 = 830.61
    private const val BB5 = 932.33
    private const val C6 = 1046.50

    /**
     * Iconic 4-bar opening chorus hook of "A Cruel Angel's Thesis" (Neon Genesis Evangelion OP)
     * in C minor (128 BPM):
     * - Bar 1: C5 (1), Eb5 (1), F5 (0.75), Eb5 (0.75), F5 (0.5)
     * - Bar 2: F5 (0.5), F5 (0.5), Bb5 (0.5), Ab5 (0.5), G5 (0.25), F5 (0.5), G5 (1.25)
     * - Bar 3: G5 (1), Bb5 (1), C6 (0.75), F5 (0.75), Eb5 (0.5)
     * - Bar 4: Bb5 (0.5), Bb5 (0.5), G5 (0.5), Bb5 (0.5), Bb5 (0.75), C6 (1.25)
     */
    val EVANGELION_INTRO_NOTES: List<MelodyNote> = listOf(
        // Bar 1 (4.0 beats)
        MelodyNote(C5, 1.0),
        MelodyNote(EB5, 1.0),
        MelodyNote(F5, 0.75),
        MelodyNote(EB5, 0.75),
        MelodyNote(F5, 0.5),
        // Bar 2 (4.0 beats)
        MelodyNote(F5, 0.5),
        MelodyNote(F5, 0.5),
        MelodyNote(BB5, 0.5),
        MelodyNote(AB5, 0.5),
        MelodyNote(G5, 0.25),
        MelodyNote(F5, 0.5),
        MelodyNote(G5, 1.25),
        // Bar 3 (4.0 beats)
        MelodyNote(G5, 1.0),
        MelodyNote(BB5, 1.0),
        MelodyNote(C6, 0.75),
        MelodyNote(F5, 0.75),
        MelodyNote(EB5, 0.5),
        // Bar 4 (4.0 beats)
        MelodyNote(BB5, 0.5),
        MelodyNote(BB5, 0.5),
        MelodyNote(G5, 0.5),
        MelodyNote(BB5, 0.5),
        MelodyNote(BB5, 0.75),
        MelodyNote(C6, 1.25),
    )

    /**
     * Synthesizes a retro Casio-style piezo buzzer square/harmonic waveform into 16-bit signed PCM.
     */
    fun synthesizePiezoPcm(
        notes: List<MelodyNote> = EVANGELION_INTRO_NOTES,
        bpm: Double = EVANGELION_BPM,
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
        amplitude: Double = 0.28,
    ): ShortArray {
        require(bpm > 0.0) { "BPM must be positive" }
        require(sampleRateHz > 0) { "Sample rate must be positive" }
        val secondsPerBeat = 60.0 / bpm
        val noteSampleCounts = notes.map { (it.beats * secondsPerBeat * sampleRateHz).toInt().coerceAtLeast(1) }
        val totalSamples = noteSampleCounts.sum()
        val out = ShortArray(totalSamples)

        val fadeSamples = (sampleRateHz * 0.006).toInt().coerceAtLeast(1) // 6 ms click-free edge
        val gapSamples = (sampleRateHz * 0.022).toInt() // 22 ms articulation gap between notes

        var cursor = 0
        notes.forEachIndexed { idx, note ->
            val count = noteSampleCounts[idx]
            val sounding = (count - gapSamples).coerceAtLeast(count / 2)
            if (note.frequencyHz > 0.0) {
                val omega = 2.0 * PI * note.frequencyHz / sampleRateHz
                for (i in 0 until sounding) {
                    // Band-limited piezo square-ish timbre (fundamental + 3rd + 5th harmonics)
                    val wave = sin(omega * i) +
                        0.33 * sin(3.0 * omega * i) +
                        0.18 * sin(5.0 * omega * i)
                    val envIn = min(1.0, i.toDouble() / fadeSamples)
                    val envOut = min(1.0, (sounding - 1 - i).toDouble() / fadeSamples)
                    val decay = 1.0 - 0.25 * (i.toDouble() / sounding)
                    val sample = (wave * envIn * envOut * decay * amplitude * Short.MAX_VALUE)
                        .toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    out[cursor + i] = sample.toShort()
                }
            }
            cursor += count
        }
        return out
    }
}
