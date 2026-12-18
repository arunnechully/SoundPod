package com.github.soundpod.service

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.sqrt

object AudioVisualizer {
    const val BAND_COUNT = 5

    @Volatile
    var targetLevels: FloatArray = FloatArray(BAND_COUNT) { 0.12f }
        private set

    internal fun update(values: FloatArray) {
        targetLevels = values
    }

    internal fun reset() {
        targetLevels = FloatArray(BAND_COUNT) { 0.12f }
    }
}

@OptIn(UnstableApi::class)
class VisualizerAudioProcessor : BaseAudioProcessor() {

    private var lp1Alpha = 0.02f // ~180 Hz
    private var lp2Alpha = 0.07f // ~550 Hz
    private var lp3Alpha = 0.16f // ~1400 Hz
    private var lp4Alpha = 0.34f // ~3600 Hz

    private var lp1 = 0f
    private var lp2 = 0f
    private var lp3 = 0f
    private var lp4 = 0f

    private val sums = DoubleArray(AudioVisualizer.BAND_COUNT)
    private var sampleCount = 0

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount <= 0) {
            return AudioFormat.NOT_SET
        }
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8000).toFloat()
        lp1Alpha = lowPassAlpha(180f, sr)
        lp2Alpha = lowPassAlpha(550f, sr)
        lp3Alpha = lowPassAlpha(1400f, sr)
        lp4Alpha = lowPassAlpha(3600f, sr)
        return inputAudioFormat
    }

    private fun lowPassAlpha(cutoffHz: Float, sampleRate: Float): Float {
        val dt = 1f / sampleRate
        val rc = 1f / (2f * PI.toFloat() * cutoffHz)
        return dt / (rc + dt)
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

            val stride = 2
            var frameIndex = 0
            while (readBuffer.remaining() >= bytesPerFrame) {
                var mono = 0f
                repeat(channels) {
                    mono += readBuffer.short.toFloat()
                }
                mono /= (channels * 32768f)

                if (frameIndex % stride == 0) {
                    lp1 += lp1Alpha * (mono - lp1)
                    lp2 += lp2Alpha * (mono - lp2)
                    lp3 += lp3Alpha * (mono - lp3)
                    lp4 += lp4Alpha * (mono - lp4)

                    val b0 = lp1
                    val b1 = lp2 - lp1
                    val b2 = lp3 - lp2
                    val b3 = lp4 - lp3
                    val b4 = mono - lp4

                    sums[0] += (b0 * b0).toDouble()
                    sums[1] += (b1 * b1).toDouble()
                    sums[2] += (b2 * b2).toDouble()
                    sums[3] += (b3 * b3).toDouble()
                    sums[4] += (b4 * b4).toDouble()
                    sampleCount++
                }
                frameIndex++
            }

            if (sampleCount > 0) {
                val invCount = 1.0 / sampleCount
                val output = FloatArray(AudioVisualizer.BAND_COUNT)
                for (i in 0 until AudioVisualizer.BAND_COUNT) {
                    output[i] =
                        (sqrt(sums[i] * invCount).toFloat() * BAND_GAINS[i]).coerceIn(0.12f, 1f)
                    sums[i] = 0.0
                }
                sampleCount = 0
                AudioVisualizer.update(output)
            }
        }
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        resetState()
    }

    override fun onReset() {
        resetState()
    }

    private fun resetState() {
        lp1 = 0f
        lp2 = 0f
        lp3 = 0f
        lp4 = 0f
        sums.fill(0.0)
        sampleCount = 0
        AudioVisualizer.reset()
    }

    private companion object {
        val BAND_GAINS = floatArrayOf(4.2f, 5.2f, 5.8f, 6.8f, 8.2f)
    }
}
