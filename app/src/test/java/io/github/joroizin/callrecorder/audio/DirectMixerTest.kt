package io.github.joroizin.callrecorder.audio

import io.github.joroizin.callrecorder.shell.CaptureStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class DirectMixerTest {
    private val rate = 16_000
    private val split = CaptureStream.Format(rate, 2, CaptureStream.LAYOUT_SPLIT)
    private val mixed = CaptureStream.Format(rate, 1, CaptureStream.LAYOUT_MIXED)

    /** [seconds] of interleaved stereo: a tone of the given amplitude on each channel. */
    private fun stereo(seconds: Double, nearAmplitude: Int, farAmplitude: Int): ShortArray {
        val frames = (seconds * rate).toInt()
        return ShortArray(frames * 2) { i ->
            val tone = sin(2 * PI * 440 * (i / 2) / rate)
            ((if (i % 2 == 0) nearAmplitude else farAmplitude) * tone).toInt().toShort()
        }
    }

    private fun run(mixer: DirectMixer, input: ShortArray, channels: Int): ShortArray {
        val block = 320
        val out = ShortArray(block * 2)
        val result = ArrayList<Short>()
        var frame = 0
        val frames = input.size / channels
        while (frame < frames) {
            val n = minOf(block, frames - frame)
            val chunk = input.copyOfRange(frame * channels, (frame + n) * channels)
            val written = mixer.process(chunk, n, out)
            for (i in 0 until written) result += out[i]
            frame += n
        }
        return result.toShortArray()
    }

    @Test
    fun `stereo output keeps you left and the other party right`() {
        val input = shortArrayOf(100, -200, 300, -400, 500, -600)
        val mixer = DirectMixer(split, separateChannels = true, maxGainDb = 0f)
        val out = ShortArray(6)
        assertEquals(6, mixer.process(input, 3, out))
        assertArrayEquals(input, out)
        assertEquals(2, mixer.outputChannels)
    }

    @Test
    fun `mono output is the sum of both sides and never wraps around`() {
        val input = shortArrayOf(100, 200, -300, -400, 30_000, 30_000, -30_000, -30_000)
        val mixer = DirectMixer(split, separateChannels = false, maxGainDb = 0f)
        val out = ShortArray(4)
        assertEquals(4, mixer.process(input, 4, out))
        assertArrayEquals(shortArrayOf(300, -700, 32_767, -32_768), out)
        assertEquals(1, mixer.outputChannels)
    }

    @Test
    fun `a mixed capture passes through as one channel`() {
        val input = shortArrayOf(1, 2, 3, 4)
        val mixer = DirectMixer(mixed, separateChannels = true, maxGainDb = 0f)
        val out = ShortArray(4)
        assertEquals(4, mixer.process(input, 4, out))
        assertArrayEquals(input, out)
        assertEquals(1, mixer.outputChannels)
    }

    @Test
    fun `a silent far end is measured as never heard`() {
        val mixer = DirectMixer(split, separateChannels = false, maxGainDb = 0f)
        run(mixer, stereo(2.0, nearAmplitude = 8_000, farAmplitude = 0), 2)
        val stats = mixer.stats(completed = true)
        assertEquals(2_000L, stats.durationMs)
        assertEquals(0L, stats.farEndActiveMs)
        assertTrue(stats.nearLevelDb > -20f)
        assertTrue(stats.farLevelDb < -100f)
    }

    @Test
    fun `speech on the far end counts as heard and faint noise does not`() {
        val speech = DirectMixer(split, separateChannels = false, maxGainDb = 0f)
        run(speech, stereo(2.0, nearAmplitude = 0, farAmplitude = 3_000), 2)
        assertEquals(2_000L, speech.stats(completed = true).farEndActiveMs)

        val noise = DirectMixer(split, separateChannels = false, maxGainDb = 0f)
        run(noise, stereo(2.0, nearAmplitude = 0, farAmplitude = 20), 2)
        assertEquals(0L, noise.stats(completed = true).farEndActiveMs)
    }

    @Test
    fun `levelling raises a quiet side without touching the measurements`() {
        val input = stereo(3.0, nearAmplitude = 8_000, farAmplitude = 400)
        val plain = DirectMixer(split, separateChannels = true, maxGainDb = 0f)
        val levelled = DirectMixer(split, separateChannels = true, maxGainDb = 12f)
        val a = run(plain, input, 2)
        val b = run(levelled, input, 2)
        fun farPeak(x: ShortArray) = (x.size / 2 until x.size step 2).maxOf { kotlin.math.abs(x[it + 1].toInt()) }
        assertTrue("far side should be louder", farPeak(b) > farPeak(a) * 2)
        assertEquals(plain.stats(true).farLevelDb, levelled.stats(true).farLevelDb, 0.001f)
    }

    // ---- which recording to keep -----------------------------------------------------------

    private fun direct(
        ms: Long,
        farMs: Long = ms / 2,
        completed: Boolean = true,
        stallMs: Long = 0,
        nearMs: Long = ms / 2,
        /** A connected line hisses between words, so by default there is sound all along. */
        farSignalMs: Long = if (farMs > 0) ms else 0,
    ) = DirectStats(ms, farMs, -25f, -25f, completed, stallMs, nearMs, farSignalMs)

    @Test
    fun `a good direct capture replaces the microphone recording`() {
        assertEquals(Keep.DIRECT, chooseRecording(micMs = 60_000, direct = direct(59_500)))
    }

    @Test
    fun `without a direct capture the microphone recording stays`() {
        assertEquals(Keep.MIC, chooseRecording(micMs = 60_000, direct = null))
        assertEquals(Keep.NONE, chooseRecording(micMs = null, direct = null))
    }

    @Test
    fun `a direct capture with a dead far side loses to the microphone`() {
        val dead = direct(60_000, farMs = 0)
        assertEquals(Keep.MIC, chooseRecording(micMs = 60_000, direct = dead))
        // A click when the audio path opens does not make it live.
        val click = direct(60_000, farMs = 0, farSignalMs = 40)
        assertEquals(Keep.MIC, chooseRecording(micMs = 60_000, direct = click))
        // ... unless it is all there is.
        assertEquals(Keep.DIRECT, chooseRecording(micMs = null, direct = dead))
    }

    @Test
    fun `a short hello from the other party is enough to trust the direct capture`() {
        assertEquals(Keep.DIRECT, chooseRecording(micMs = 60_000, direct = direct(60_000, farMs = 300)))
        // Also on a line that is digitally silent between words.
        val gated = direct(60_000, farMs = 300, farSignalMs = 300)
        assertEquals(Keep.DIRECT, chooseRecording(micMs = 60_000, direct = gated))
    }

    @Test
    fun `both recordings are kept when the far side was live but the other party was barely heard`() {
        // Less than a hello.
        assertEquals(Keep.BOTH, chooseRecording(micMs = 60_000, direct = direct(60_000, farMs = 200)))
        val gated = direct(60_000, farMs = 200, farSignalMs = 200)
        assertEquals(Keep.BOTH, chooseRecording(micMs = 60_000, direct = gated))
        // Only hiss, or a line too faint to count as speech.
        val faint = direct(60_000, farMs = 0, farSignalMs = 55_000)
        assertEquals(Keep.BOTH, chooseRecording(micMs = 60_000, direct = faint))
        assertEquals(Keep.DIRECT, chooseRecording(micMs = null, direct = faint))
    }

    @Test
    fun `calls from a Galaxy S23 Ultra log are judged as they should be`() {
        // 15 s phone call, each side said about a second: high quality used to be thrown away.
        val shortCall = DirectStats(
            durationMs = 14_640, farEndActiveMs = 980, nearLevelDb = -43.5f, farLevelDb = -42.9f,
            completed = true, longestStallMs = 64, nearEndActiveMs = 1_020, farEndSignalMs = 14_000,
        )
        assertEquals(Keep.DIRECT, chooseRecording(micMs = 15_200, direct = shortCall, directStartDelayMs = 793))
        // The same call on a line that is silent between words.
        assertEquals(
            Keep.DIRECT,
            chooseRecording(micMs = 15_200, direct = shortCall.copy(farEndSignalMs = 980), directStartDelayMs = 793),
        )
        // Calls that were kept before stay kept.
        val kept = DirectStats(13_500, 1_280, -37.4f, -42.2f, true, 126, 1_240, 13_000)
        assertEquals(Keep.DIRECT, chooseRecording(micMs = 13_800, direct = kept, directStartDelayMs = 611))
        // Wi-Fi calling read from the phone's call audio: digital silence on both sides.
        val deadPath = DirectStats(61_940, 0, -120f, -120f, true, 60, 0, 0)
        assertEquals(Keep.MIC, chooseRecording(micMs = 61_800, direct = deadPath))
        val deadFarSide = DirectStats(18_560, 0, -76.5f, -120f, true, 53, 0, 0)
        assertEquals(Keep.MIC, chooseRecording(micMs = 19_520, direct = deadFarSide))
        // An app's call in which nothing was played.
        val nothingPlayed = DirectStats(5_860, 0, -55.5f, -120f, true, 182, 220, 0)
        assertEquals(
            Keep.MIC,
            chooseRecording(micMs = 6_660, direct = nothingPlayed, directStartDelayMs = 713, nearFromMicrophone = true),
        )
    }

    @Test
    fun `hiss counts as sound but not as the other party, digital silence as neither`() {
        fun farSide(amplitude: Int): DirectStats {
            val mixer = DirectMixer(split, separateChannels = true, maxGainDb = 0f)
            run(mixer, stereo(2.0, nearAmplitude = 8_000, farAmplitude = amplitude), 2)
            return mixer.stats(completed = true)
        }
        // A dead path: zeros, or a stray count of one.
        assertEquals(0L, farSide(0).farEndSignalMs)
        assertEquals(0L, farSide(2).farEndSignalMs)
        // The hiss of a connected line, around -67 dBFS.
        val hiss = farSide(20)
        assertEquals(2_000L, hiss.farEndSignalMs)
        assertEquals(0L, hiss.farEndActiveMs)
        // Speech.
        val speech = farSide(8_000)
        assertEquals(2_000L, speech.farEndSignalMs)
        assertEquals(2_000L, speech.farEndActiveMs)
    }

    @Test
    fun `a short call measured from its audio keeps the direct capture`() {
        val mixer = DirectMixer(split, separateChannels = true, maxGainDb = 12f)
        run(mixer, stereo(6.0, nearAmplitude = 0, farAmplitude = 20), 2)
        run(mixer, stereo(0.98, nearAmplitude = 0, farAmplitude = 1_500), 2)
        run(mixer, stereo(1.0, nearAmplitude = 1_500, farAmplitude = 20), 2)
        run(mixer, stereo(6.66, nearAmplitude = 0, farAmplitude = 20), 2)
        val stats = mixer.stats(completed = true, longestStallMs = 64)
        assertEquals(980L, stats.farEndActiveMs)
        assertEquals(Keep.DIRECT, chooseRecording(micMs = 15_200, direct = stats, directStartDelayMs = 793))
    }

    @Test
    fun `a direct capture that came up late, dropped out or broke off is kept next to the full recording`() {
        assertEquals(Keep.BOTH, chooseRecording(micMs = 60_000, direct = direct(50_000), directStartDelayMs = 9_000))
        assertEquals(Keep.BOTH, chooseRecording(micMs = 60_000, direct = direct(50_000, stallMs = 8_000)))
        assertEquals(Keep.BOTH, chooseRecording(micMs = 60_000, direct = direct(59_900, completed = false)))
    }

    @Test
    fun `an internet-call capture without your voice does not replace the microphone recording`() {
        val withoutYou = direct(60_000, nearMs = 0)
        assertEquals(Keep.BOTH, chooseRecording(micMs = 60_000, direct = withoutYou, nearFromMicrophone = true))
        assertEquals(Keep.DIRECT, chooseRecording(micMs = null, direct = withoutYou, nearFromMicrophone = true))
        // A few words are enough to show the microphone was live.
        val fewWords = direct(60_000, nearMs = 800)
        assertEquals(Keep.DIRECT, chooseRecording(micMs = 60_000, direct = fewWords, nearFromMicrophone = true))
        // The phone's call audio is silent on your side whenever you say nothing.
        assertEquals(Keep.DIRECT, chooseRecording(micMs = 60_000, direct = withoutYou))
    }

    @Test
    fun `each side is measured on its own`() {
        val mixer = DirectMixer(split, separateChannels = true, maxGainDb = 0f)
        run(mixer, stereo(2.0, nearAmplitude = 0, farAmplitude = 8_000), 2)
        run(mixer, stereo(1.0, nearAmplitude = 8_000, farAmplitude = 8_000), 2)
        val stats = mixer.stats(completed = true)
        assertEquals(1_000L, stats.nearEndActiveMs)
        assertEquals(3_000L, stats.farEndActiveMs)

        // A mixed capture has one channel, which is both sides.
        val single = DirectMixer(mixed, separateChannels = false, maxGainDb = 0f)
        run(single, stereo(1.0, nearAmplitude = 8_000, farAmplitude = 8_000), 1)
        val whole = single.stats(completed = true)
        assertEquals(2_000L, whole.farEndActiveMs)
        assertEquals(2_000L, whole.nearEndActiveMs)
    }

    @Test
    fun `time spent ringing before the call audio flows does not count against the direct capture`() {
        // 25 s of ringing: the microphone recorded all of it, the call audio only the conversation.
        assertEquals(Keep.DIRECT, chooseRecording(micMs = 60_000, direct = direct(35_000), directStartDelayMs = 400))
    }

    @Test
    fun `direct capture alone is kept when the microphone failed`() {
        assertEquals(Keep.DIRECT, chooseRecording(micMs = null, direct = direct(60_000)))
    }

    // ---- stream header ---------------------------------------------------------------------

    @Test
    fun `header survives a round trip`() {
        assertEquals(split, CaptureStream.parse(CaptureStream.header(split)))
        assertEquals(mixed, CaptureStream.parse(CaptureStream.header(mixed)))
    }

    @Test
    fun `garbage is not accepted as a header`() {
        assertNull(CaptureStream.parse(ByteArray(CaptureStream.HEADER_BYTES)))
        assertNull(CaptureStream.parse(ByteArray(4)))
        // A layout that does not match its channel count.
        assertNull(CaptureStream.parse(CaptureStream.header(CaptureStream.Format(rate, 1, CaptureStream.LAYOUT_SPLIT))))
        assertFalse(CaptureStream.parse(CaptureStream.header(split)) == mixed)
    }
}
