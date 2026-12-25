package com.github.soundpod.service

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object AudioVisualizer {
    const val BAND_COUNT = 5
    const val MIN_LEVEL = 0.12f

    private const val RING_SIZE = 256 // ~5.1s at 20 ms per window
    private const val MAX_SYNC_DRIFT_US = 2_500_000L

    private val frameTimesUs = LongArray(RING_SIZE)
    private val frameLevels = Array(RING_SIZE) { FloatArray(BAND_COUNT) { MIN_LEVEL } }

    @Volatile
    private var writeSeq = 0L

    @Volatile
    private var epoch = 0

    @Volatile
    var targetLevels: FloatArray = FloatArray(BAND_COUNT) { MIN_LEVEL }
        private set

    internal fun push(positionUs: Long, values: FloatArray) {
        val seq = writeSeq
        val slot = (seq % RING_SIZE).toInt()
        frameTimesUs[slot] = positionUs
        System.arraycopy(values, 0, frameLevels[slot], 0, BAND_COUNT)
        targetLevels = frameLevels[slot]
        writeSeq = seq + 1
    }

    internal fun reset() {
        epoch++
        writeSeq = 0L
        targetLevels = FloatArray(BAND_COUNT) { MIN_LEVEL }
    }

    /**
     * Reads linearly interpolated band levels matching [playbackPositionUs] into [out],
     * keeping visuals aligned with speaker/Bluetooth audio output instead of
     * ahead-of-time decoded PCM buffers.
     */
    fun readLevelsAt(playbackPositionUs: Long, out: FloatArray) {
        val startEpoch = epoch
        val end = writeSeq
        if (end <= 0L) {
            out.fill(MIN_LEVEL)
            return
        }

        if (playbackPositionUs < 0L) {
            copySlot(((end - 1) % RING_SIZE).toInt(), out)
            return
        }

        val oldestSeq = (end - RING_SIZE).coerceAtLeast(0L)
        val latestSeq = end - 1
        val latestSlot = (latestSeq % RING_SIZE).toInt()
        val oldestSlot = (oldestSeq % RING_SIZE).toInt()
        val latestTimeUs = frameTimesUs[latestSlot]
        val oldestTimeUs = frameTimesUs[oldestSlot]

        // Guard against gapless transitions or clock jumps
        if (
            (abs(latestTimeUs - playbackPositionUs) > MAX_SYNC_DRIFT_US) &&
            (abs(oldestTimeUs - playbackPositionUs) > MAX_SYNC_DRIFT_US)
        ) {
            copySlot(latestSlot, out)
            return
        }

        // Find the newest frame at or before playbackPositionUs, then interpolate to the next
        for (seq in latestSeq downTo oldestSeq) {
            val slot = (seq % RING_SIZE).toInt()
            val t0 = frameTimesUs[slot]
            if (t0 <= playbackPositionUs) {
                if (seq < latestSeq) {
                    val nextSlot = ((seq + 1) % RING_SIZE).toInt()
                    val t1 = frameTimesUs[nextSlot]
                    val span = t1 - t0
                    if (span in 1L..200_000L) {
                        val frac =
                            ((playbackPositionUs - t0).toFloat() / span.toFloat()).coerceIn(0f, 1f)
                        val a = frameLevels[slot]
                        val b = frameLevels[nextSlot]
                        for (i in 0 until BAND_COUNT) {
                            out[i] = a[i] + ((b[i] - a[i]) * frac)
                        }
                    } else {
                        copySlot(slot, out)
                    }
                } else {
                    copySlot(slot, out)
                }
                if (epoch != startEpoch) {
                    out.fill(MIN_LEVEL)
                }
                return
            }
        }

        // Playback is still slightly behind the earliest buffered frame
        copySlot(oldestSlot, out)
        if (epoch != startEpoch) {
            out.fill(MIN_LEVEL)
        }
    }

    private fun copySlot(slot: Int, out: FloatArray) {
        System.arraycopy(frameLevels[slot], 0, out, 0, BAND_COUNT)
    }
}

/**
 * Direct Form II Transposed constant-peak-gain (0 dB) biquad bandpass filter
 * using Double state for numerical stability at low frequencies.
 */
private class BiquadBandPass {
    private var b0 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    fun configure(centerHz: Double, q: Double, sampleRate: Double) {
        val safeCenter = centerHz.coerceIn(20.0, sampleRate * 0.45)
        val omega = (2.0 * PI * safeCenter) / sampleRate
        val sinW = sin(omega)
        val cosW = cos(omega)
        val alpha = sinW / (2.0 * q)
        val a0 = 1.0 + alpha

        b0 = alpha / a0
        a1 = (-2.0 * cosW) / a0
        a2 = (1.0 - alpha) / a0
        reset()
    }

    fun process(input: Double): Double {
        val out = (b0 * input) + z1
        z1 = z2 - (a1 * out)
        z2 = (-b0 * input) - (a2 * out)
        return out
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }
}

@OptIn(UnstableApi::class)
class VisualizerAudioProcessor : BaseAudioProcessor() {

    private val filters = Array(AudioVisualizer.BAND_COUNT) { BiquadBandPass() }

    private var sampleRate = 48000
    private var windowTargetFrames = 960 // 20 ms at 48 kHz
    private var basePositionUs = 0L
    private var processedFrames = 0L

    private val sums = DoubleArray(AudioVisualizer.BAND_COUNT)
    private val energies = FloatArray(AudioVisualizer.BAND_COUNT)
    private val bandAvgs = FloatArray(AudioVisualizer.BAND_COUNT)
    private val outputScratch = FloatArray(AudioVisualizer.BAND_COUNT)
    private var globalPeak = MIN_PEAK_FLOOR
    private var sampleCount = 0

    init {
        configureFilters(sampleRate)
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if ((inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) || (inputAudioFormat.channelCount <= 0)) {
            return AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        windowTargetFrames = (sampleRate * WINDOW_SECONDS).toInt().coerceAtLeast(256)
        configureFilters(sampleRate)
        return inputAudioFormat
    }

    private fun configureFilters(sr: Int) {
        val srDouble = sr.toDouble()
        for (i in 0 until AudioVisualizer.BAND_COUNT) {
            filters[i].configure(BAND_CENTERS_HZ[i], BAND_Q[i], srDouble)
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val startPos = inputBuffer.position()
        val outBuffer = replaceOutputBuffer(remaining)
        outBuffer.put(inputBuffer)
        outBuffer.flip()

        val channels = inputAudioFormat.channelCount
        val bytesPerFrame = channels * 2
        if (bytesPerFrame in 1..remaining) {
            val readBuffer = inputBuffer.duplicate().order(inputBuffer.order())
            readBuffer.position(startPos)
            readBuffer.limit(startPos + remaining)
            val invScale = 1.0 / (channels * 32768.0)

            while (readBuffer.remaining() >= bytesPerFrame) {
                var mono = 0.0
                repeat(channels) {
                    mono += readBuffer.short.toDouble()
                }
                mono *= invScale

                for (i in 0 until AudioVisualizer.BAND_COUNT) {
                    val y = filters[i].process(mono)
                    sums[i] += y * y
                }
                processedFrames++
                sampleCount++

                if (sampleCount >= windowTargetFrames) {
                    // Timestamp the center of the window for tighter perceived beat sync
                    val centerFrame = processedFrames - (sampleCount / 2L)
                    val windowPosUs = basePositionUs + (centerFrame * 1_000_000L) / sampleRate
                    emitWindow(windowPosUs)
                }
            }
        }
    }

    private fun emitWindow(windowPosUs: Long) {
        val invCount = 1.0 / sampleCount
        var frameMax = 0f
        var frameSum = 0f
        for (i in 0 until AudioVisualizer.BAND_COUNT) {
            val energy = sqrt(sums[i] * invCount).toFloat() * BAND_GAINS[i]
            sums[i] = 0.0
            energies[i] = energy
            if (energy > frameMax) frameMax = energy
            frameSum += energy
        }

        // Shared peak keeps quiet/bleed bands low while active bands spike
        val decayedGlobal = (globalPeak * PEAK_DECAY).coerceAtLeast(MIN_PEAK_FLOOR)
        globalPeak = maxOf(frameMax, decayedGlobal)
        val frameAvg = frameSum / AudioVisualizer.BAND_COUNT

        for (i in 0 until AudioVisualizer.BAND_COUNT) {
            val energy = energies[i]
            if (energy < NOISE_GATE) {
                bandAvgs[i] *= 0.85f
                outputScratch[i] = AudioVisualizer.MIN_LEVEL
            } else {
                val rel = (energy / globalPeak).coerceIn(0f, 1f)
                val dominance = if (frameAvg > 0f) {
                    (energy / (frameAvg * 1.12f)).coerceIn(0.45f, 1.35f)
                } else {
                    1f
                }
                val focused = (rel.pow(SENSITIVITY_EXPONENT) * dominance).coerceIn(0f, 1f)

                val prevAvg = bandAvgs[i]
                bandAvgs[i] = prevAvg + ((rel - prevAvg) * AVG_ALPHA)
                val transient = ((rel - prevAvg) * BEAT_BOOST).coerceAtLeast(0f)

                val level = ((focused * 0.85f) + transient)
                    .coerceIn(0f, 1f)
                    .pow(CONTRAST_EXPONENT)
                outputScratch[i] = (
                        AudioVisualizer.MIN_LEVEL + (level * (1f - AudioVisualizer.MIN_LEVEL))
                        ).coerceIn(AudioVisualizer.MIN_LEVEL, 1f)
            }
        }

        sampleCount = 0
        AudioVisualizer.push(windowPosUs, outputScratch)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        resetState()
        basePositionUs = if (streamMetadata.positionOffsetUs != C.TIME_UNSET) {
            streamMetadata.positionOffsetUs.coerceAtLeast(0L)
        } else {
            0L
        }
    }

    override fun onReset() {
        resetState()
        basePositionUs = 0L
    }

    private fun resetState() {
        for (i in 0 until AudioVisualizer.BAND_COUNT) {
            filters[i].reset()
        }
        sums.fill(0.0)
        energies.fill(0f)
        bandAvgs.fill(0f)
        globalPeak = MIN_PEAK_FLOOR
        processedFrames = 0L
        sampleCount = 0
        AudioVisualizer.reset()
    }

    private companion object {
        const val WINDOW_SECONDS = 0.020f
        const val MIN_PEAK_FLOOR = 0.14f
        const val PEAK_DECAY = 0.990f
        const val NOISE_GATE = 0.012f
        const val SENSITIVITY_EXPONENT = 0.72f
        const val CONTRAST_EXPONENT = 1.15f
        const val AVG_ALPHA = 0.20f
        const val BEAT_BOOST = 0.90f

        // Distinct musical ranges: kick, bass/body, main vocals, vocal clarity, hi-hats/air
        val BAND_CENTERS_HZ = doubleArrayOf(75.0, 200.0, 700.0, 2000.0, 5800.0)
        val BAND_Q = doubleArrayOf(1.0, 1.1, 1.0, 1.1, 0.9)
        val BAND_GAINS = floatArrayOf(4.5f, 4.8f, 5.4f, 7.5f, 10.5f)
    }
}
