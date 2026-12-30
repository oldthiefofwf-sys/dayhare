package com.abrah.nightmare.music

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** ⭐ A song from the engine's own numbers to a file: no Android in any of it. */
class SongFileTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A float WAV as audio.cpp writes one: format 3, an `fmt ` of 18 bytes and a `fact` before `data`. */
    private fun floats(name: String, channels: Int, samples: FloatArray, rate: Int = 48_000): File {
        val data = samples.size * 4
        val b = ByteBuffer.allocate(58 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(50 + data).put("WAVEfmt ".toByteArray()).putInt(18).putShort(3).putShort(channels.toShort()).putInt(rate)
            .putInt(rate * channels * 4).putShort((channels * 4).toShort()).putShort(32).putShort(0)
        b.put("fact".toByteArray()).putInt(4).putInt(samples.size / channels).put("data".toByteArray()).putInt(data)
        samples.forEach(b::putFloat)
        return tmp.newFile(name).apply { writeBytes(b.array()) }
    }

    private fun wave(n: Int, loud: Float) = FloatArray(n * 2) { i -> loud * sin(2 * PI * 220 * (i / 2) / 48_000).toFloat() }

    /** ⭐⭐ What broke up: 1.8 high, and cut flat at 1 by the engine. Now its tops are round and nothing touches the ceiling. */
    @Test fun aSongLouderThanAFileHoldsIsBroughtDownWhole() {
        val loud = wave(48_000, 1.8f)
        val out = File(tmp.root, "out.wav")
        val gain = SongFile.level(floats("loud.wav", 2, loud), out)!!
        val pcm = MusicAudio.readWav(out.readBytes())!!
        assertEquals(listOf(48_000, 2, loud.size), listOf(pcm.rate, pcm.channels, pcm.samples.size))
        assertTrue("$gain", gain < 0.2)
        for (i in loud.indices) assertTrue("sample $i", abs(pcm.samples[i] - loud[i] * gain * 32767) <= 1)
        assertTrue(pcm.samples.maxOf { abs(it.toInt()) } < 32_767)
        val std = sqrt(pcm.samples.sumOf { (it / 32767.0) * (it / 32767.0) } / pcm.samples.size)
        assertEquals("as loud as ComfyUI leaves it", 0.2, std, 0.001)
    }

    @Test fun aQuietSongStaysAsItIs() {
        val quiet = wave(20_000, 0.1f)
        val out = File(tmp.root, "out.wav")
        assertEquals(1.0, SongFile.level(floats("quiet.wav", 2, quiet), out)!!, 0.0)
        val pcm = MusicAudio.readWav(out.readBytes())!!
        for (i in quiet.indices) assertTrue(abs(pcm.samples[i] - quiet[i] * 32767) <= 1)
    }

    /** One hit far above a quiet song: the level is fine and the hit is not. */
    @Test fun thePeakCountsToo() {
        assertEquals(0.98 / 2, SongFile.gain(0.05, 2.0), 1e-9)
        assertEquals(0.5, SongFile.gain(0.4, 1.5), 1e-9)
        assertEquals("silence", 1.0, SongFile.gain(0.0, 0.0), 0.0)
        val s = wave(4_000, 0.05f).also { it[100] = Float.NaN; it[2_000] = -3f }
        val out = File(tmp.root, "out.wav")
        SongFile.level(floats("hit.wav", 2, s), out)
        val pcm = MusicAudio.readWav(out.readBytes())!!.samples
        assertEquals("no number is silence", 0, pcm[100].toInt())
        assertEquals((-0.98 * 32767).toInt().toDouble(), pcm[2_000].toDouble(), 1.0)
    }

    @Test fun aWavIsReadInPiecesToItsEnd() {
        val pcm = ShortArray(100_001 * 2) { (it * 7).toShort() }
        val f = tmp.newFile("a.wav").apply { writeBytes(MusicAudio.wavBytes(com.abrah.nightmare.npu.AudioMux.Pcm(44_100, 2, pcm)) + ByteArray(37) { 9 }) }
        val w = WavFile.of(f)!!
        assertEquals(listOf<Any>(44_100, 2, false, 100_001L), listOf(w.rate, w.channels, w.float, w.frames))
        val bytes = ByteArray(pcm.size * 2 + 10)
        assertEquals("what is behind the sound is no sound", pcm.size * 2, w.open().use { it.fill(bytes) })
        assertArrayEquals(pcm, ShortArray(pcm.size).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) })
        assertNull("16-bit has been cut already: nothing to bring down", SongFile.level(f, File(tmp.root, "b.wav")))
        assertNull(WavFile.of(tmp.newFile("c.wav").apply { writeText("ID3 no wav at all, and long enough to look at") }))
    }

    @Test fun anotherRateIsTheSameSound() {
        for ((from, to) in listOf(44_100 to 48_000, 22_050 to 48_000, 48_000 to 44_100)) {
            val hz = 1_000.0
            val made = SongFile.resample(ShortArray(from * 2) { i -> (if (i % 2 == 0) 12_000 * sin(2 * PI * hz * (i / 2) / from) else 0.0).toInt().toShort() }, 2, from, to)
            assertEquals(to * 2, made.size)
            val wrong = sqrt((2_000 until to - 2_000).sumOf { n -> (made[n * 2] - 12_000 * sin(2 * PI * hz * n / to)).let { it * it } } / (to - 4_000))
            assertTrue("$from to $to: off by ${20 * log10(wrong / 8_485)} dB", wrong < 2.0)
            assertTrue("the other side stays silent", (0 until to).all { made[it * 2 + 1].toInt() == 0 })
        }
    }

    /** STREAMINFO's last 36 bits of its middle eight bytes are the length; the 28 before them are the rate, the channels and the bits. */
    @Test fun aFlacSaysHowLongItIs() {
        val head = ByteArray(80).also { "fLaC".toByteArray().copyInto(it); it[7] = 34; ByteBuffer.wrap(it).putLong(18, (48_000L shl 44) or (1L shl 41) or (15L shl 36)) }
        val done = ByteBuffer.wrap(SongFile.finished(head, 8_640_000, ByteArray(16) { (it + 1).toByte() }))
        val v = done.getLong(18)
        assertEquals(listOf(48_000L, 1L, 15L, 8_640_000L), listOf(v ushr 44, v ushr 41 and 7, v ushr 36 and 31, v and 0xF_FFFF_FFFFL))
        assertArrayEquals(ByteArray(16) { (it + 1).toByte() }, done.array().copyOfRange(26, 42))
        assertArrayEquals("the rest of it stays", head.copyOfRange(42, 80), done.array().copyOfRange(42, 80))
        assertTrue(runCatching { SongFile.finished(ByteArray(80), 1, ByteArray(16)) }.isFailure)
    }

    @Test fun aQualityIsAKind() {
        assertEquals(SoundKind("flac"), SoundKind.of("flac"))
        assertEquals(SoundKind("mp3", 256, ""), SoundKind.of("mp3", "V0"))
        assertEquals(SoundKind("mp3", 320, "_320k"), SoundKind.of("mp3", "320k"))
        assertEquals(SoundKind("opus", 64, "_64k"), SoundKind.of("opus", "64k"))
        assertEquals(128, SoundKind.of("opus").kbps)
    }
}
