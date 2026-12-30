package com.abrah.nightmare.music

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.abrah.nightmare.npu.AudioMux
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** ⭐ A kind of sound file: what a Save Audio node was told to write. [kbps] is 0 for FLAC, which loses nothing. */
data class SoundKind(val ext: String, val kbps: Int = 0, /** Goes into the file's name where one song is kept in two qualities. */ val tag: String = "") {
    companion object {
        /**
         * ⚠ Pure: ComfyUI's [format] and [quality]. ⚠ Its "V0" is an MP3 of a changing rate, about 245 kbit/s; the encoder here
         * (`mp3enc.h`) keeps one rate, so V0 is [V0_KBPS] all along.
         */
        fun of(format: String, quality: String = ""): SoundKind = when (format) {
            "mp3" -> SoundKind("mp3", kbps(quality) ?: V0_KBPS, tag(quality))
            "opus" -> SoundKind("opus", kbps(quality) ?: OPUS_KBPS, tag(quality))
            else -> SoundKind("flac")
        }

        private fun kbps(q: String) = q.removeSuffix("k").toIntOrNull()
        private fun tag(q: String) = if (kbps(q) == null) "" else "_$q"
        const val V0_KBPS = 256
        const val OPUS_KBPS = 128
    }
}

/** ⚠ As much of [b] as there is. InputStream's own readNBytes came with Android 13, and this app runs on 12. */
internal fun InputStream.fill(b: ByteArray): Int {
    var n = 0
    while (n < b.size) { val r = read(b, n, b.size - n); if (r < 0) break; n += r }
    return n
}

/** ⭐ A WAV on disk, whose sound is read in pieces: three minutes in float are 69 MB. 16-bit, or [float] as Flash's engine writes it. */
internal class WavFile private constructor(val file: File, val rate: Int, val channels: Int, val float: Boolean, private val at: Long, val bytes: Long) {
    private val width = if (float) 4 else 2
    val frames: Long get() = bytes / (width * channels)

    /** The sound's bytes alone, as the file has them. */
    fun open(): InputStream = file.inputStream().also { it.channel.position(at) }.let { s ->
        object : java.io.FilterInputStream(s.buffered(1 shl 16)) {
            private var left = bytes
            override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                if (left <= 0) -1 else super.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
        }
    }

    /** Every sample of a [float] file, in order. ⚠ One that is no number is silence. */
    inline fun samples(each: (Float) -> Unit) {
        val b = ByteArray(1 shl 16)
        open().use { s ->
            while (true) {
                val n = s.fill(b) / 4
                if (n == 0) break
                val f = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until n) each(f.getFloat(i * 4).let { if (it.isFinite()) it else 0f })
            }
        }
    }

    companion object {
        /** ⚠ Null for what is no WAV of these two kinds. Walks the chunks, as [MusicAudio.readWav] does. */
        fun of(file: File): WavFile? = runCatching {
            RandomAccessFile(file, "r").use { f ->
                fun name() = String(ByteArray(4).also(f::readFully), Charsets.US_ASCII)
                fun u32() = Integer.reverseBytes(f.readInt()).toLong() and 0xFFFF_FFFFL
                fun u16() = java.lang.Short.reverseBytes(f.readShort()).toInt() and 0xFFFF
                if (name() != "RIFF") return null
                u32()
                if (name() != "WAVE") return null
                var format = 0; var channels = 0; var rate = 0; var bits = 0
                while (f.filePointer + 8 <= f.length()) {
                    val id = name()
                    val len = u32()
                    val body = f.filePointer
                    if (id == "fmt " && len >= 16) {
                        format = u16(); channels = u16(); rate = u32().toInt()
                        f.seek(body + 14); bits = u16()
                        // Extensible: the real format is the first two bytes of its GUID.
                        if (format == 0xFFFE && len >= 40) { f.seek(body + 24); format = u16() }
                    } else if (id == "data") {
                        val float = format == 3 && bits == 32
                        if (!float && (format != 1 || bits != 16) || channels !in 1..8 || rate <= 0) return null
                        val whole = channels * bits / 8
                        val n = minOf(len, f.length() - body) / whole * whole
                        return WavFile(file, rate, channels, float, body, n).takeIf { n > 0 }
                    }
                    f.seek(body + len + (len and 1L))
                }
                null
            }
        }.getOrNull()
    }
}

/**
 * ⭐⭐ A song's sound on its way out of the engine and into a file of the kind somebody asked for.
 *
 * Flash's engine cuts what is louder than a 16-bit file holds flat at its ceiling: 1 in 100 samples of the last minute of a wall of guitars
 * (2026-12-31), which is heard as breaking up. It is asked for its own numbers instead (`--out-format float32`), and [level] brings
 * the whole song down until it fits.
 */
object SongFile {
    /** ⭐ How loud a song may be, as ComfyUI's VAE Decode Audio has it: a standard deviation of 0.2, about -14 dB. A quieter song stays as it is. */
    private const val LOUDEST = 0.2
    /** …and no sample past this, so that an MP3 or AAC of it has room as well. */
    private const val CEILING = 0.98

    /** ⚠ Pure: what to multiply a song by whose samples have this standard deviation and this largest value. Never above 1. */
    internal fun gain(std: Double, peak: Double): Double = minOf(1.0, if (std > 0) LOUDEST / std else 1.0, if (peak > 0) CEILING / peak else 1.0)

    /** ⭐ The engine's [wav] in float as a 16-bit WAV at [out], brought down to fit. What it was multiplied by, or null when [wav] is no float WAV. */
    internal fun level(wav: File, out: File): Double? {
        val w = WavFile.of(wav)?.takeIf { it.float } ?: return null
        var n = 0L; var sum = 0.0; var squares = 0.0; var peak = 0f
        w.samples { v -> n++; sum += v; squares += v.toDouble() * v; if (abs(v) > peak) peak = abs(v) }
        val mean = sum / n
        val gain = gain(sqrt((squares / n - mean * mean).coerceAtLeast(0.0)), peak.toDouble())
        var kept = false
        try {
            MusicAudio.WavSink(out).use { sink ->
                val b = ByteBuffer.allocate((1 shl 14) * w.channels * 2).order(ByteOrder.LITTLE_ENDIAN)
                fun flush() { sink.write(b.array().copyOf(b.position()), w.channels); b.clear() }
                w.samples { v -> b.putShort((v * gain * 32767).roundToInt().coerceIn(-32768, 32767).toShort()); if (!b.hasRemaining()) flush() }
                flush()
                sink.finish(w.rate, w.channels)
            }
            kept = true
        } finally {
            if (!kept) out.delete()
        }
        return gain
    }

    // ---- the sound a song was made with, for the files made of it ----

    /** ⚠ In the cache: Android may take it, and the newest few are all there is. A song of three minutes is 34 MB. */
    private const val KEPT = 3
    private fun whole(context: Context, clip: File): File = File(File(File(context.cacheDir, "music"), "whole"), clip.nameWithoutExtension + ".wav")

    /** ⭐ Keeps the engine's [wav] of the song whose clip is [clip], which holds it as AAC only. ⚠ Moves it; a song that cannot be kept is only gone. */
    fun keep(context: Context, clip: File, wav: File) {
        val to = whole(context, clip)
        runCatching {
            to.parentFile?.mkdirs()
            to.delete()
            if (wav.renameTo(to)) {
                to.setLastModified(System.currentTimeMillis())
                to.parentFile?.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEPT)?.forEach { it.delete() }
            }
        }
        wav.delete()
    }

    /** ⭐ The song of [clip] as it was made, or null when only the clip is left. */
    fun kept(context: Context, clip: File): File? = whole(context, clip).takeIf { it.length() > 44 }

    // ---- files ----

    /** ⭐ The sound of [clip] as a [kind] at [out]: from the song as it was made where that is still here, else from the clip's own AAC. */
    fun write(context: Context, clip: File, out: File, kind: SoundKind, stopped: () -> Boolean = { false }) {
        val whole = kept(context, clip)
        val wav = whole ?: File(out.path + ".wav")
        val half = File(out.path + ".part")
        try {
            if (whole == null) MusicAudio.decodeToWav(clip, wav, stopped) ?: throw IllegalStateException("${clip.name} has no sound that can be read")
            encode(wav, half, kind, stopped)
            out.delete()
            check(half.renameTo(out)) { "could not write ${out.name}" }
        } finally {
            half.delete()
            if (whole == null) wav.delete()
        }
    }

    private fun encode(wav: File, out: File, kind: SoundKind, stopped: () -> Boolean) {
        val w = WavFile.of(wav)?.takeIf { !it.float && it.channels <= 2 } ?: throw IllegalStateException("${wav.name} is no sound this can write")
        when (kind.ext) {
            "flac" -> flac(w, out, stopped)
            "opus" -> opus(w, out, kind.kbps, stopped)
            "mp3" -> {
                val pcm = at(w, MP3_RATES) ?: AudioMux.Pcm(w.rate, w.channels, w.open().use { shorts(it, w.bytes) })
                out.writeBytes(Mp3Encoder.encode(pcm, kind.kbps) ?: error("no MP3 of ${pcm.rate} Hz, ${pcm.channels} channels"))
            }
            else -> error("no sound file of the kind ${kind.ext}")
        }
    }

    private val MP3_RATES = setOf(32_000, 44_100, 48_000)
    private val OPUS_RATES = setOf(8_000, 12_000, 16_000, 24_000, 48_000)

    private fun shorts(s: InputStream, bytes: Long): ShortArray =
        ByteBuffer.wrap(ByteArray(Math.toIntExact(bytes)).also { s.fill(it) }).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().let { b -> ShortArray(b.remaining()).also(b::get) }

    /** [w] at 48 kHz, or null when it is at one of [rates] already. */
    private fun at(w: WavFile, rates: Set<Int>): AudioMux.Pcm? =
        if (w.rate in rates) null else AudioMux.Pcm(48_000, w.channels, resample(w.open().use { shorts(it, w.bytes) }, w.channels, w.rate, 48_000))

    /**
     * ⚠ Pure: interleaved [pcm] from the rate [from] to [to], each sample a weighted sum of the [TAPS] nearest (a sinc under a Blackman
     * window). ⭐ The rates' ratio repeats after a few hundred samples, so the weights are worked out once.
     */
    internal fun resample(pcm: ShortArray, channels: Int, from: Int, to: Int): ShortArray {
        if (from == to) return pcm
        val g = java.math.BigInteger.valueOf(from.toLong()).gcd(java.math.BigInteger.valueOf(to.toLong())).toInt()
        val up = to / g
        val down = from / g
        // Going down, everything above the new rate's half has to go first.
        val cut = minOf(1.0, to.toDouble() / from) * 0.95
        val weights = Array(up) { p ->
            val at = p.toDouble() / up
            DoubleArray(TAPS) { k ->
                val x = k - (TAPS / 2 - 1) - at
                val sinc = if (abs(x) < 1e-9) cut else sin(PI * cut * x) / (PI * x)
                val u = (x + TAPS / 2) / TAPS
                sinc * (0.42 - 0.5 * cos(2 * PI * u) + 0.08 * cos(4 * PI * u))
            }.also { w -> val s = w.sum(); for (k in w.indices) w[k] /= s }
        }
        val frames = pcm.size / channels
        val out = ShortArray(Math.toIntExact(frames.toLong() * up / down) * channels)
        for (n in 0 until out.size / channels) {
            val t = n.toLong() * down
            val first = (t / up).toInt() - (TAPS / 2 - 1)
            val w = weights[(t % up).toInt()]
            for (c in 0 until channels) {
                var v = 0.0
                for (k in 0 until TAPS) { val i = first + k; if (i in 0 until frames) v += w[k] * pcm[i * channels + c] }
                out[n * channels + c] = v.roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }
    private const val TAPS = 64

    /** ⭐ FLAC by Android's own encoder. ⚠ It writes the header before it knows the length, so players showed none: [finished] says it. */
    private fun flac(w: WavFile, out: File, stopped: () -> Boolean) {
        val said = java.security.MessageDigest.getInstance("MD5")
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, w.rate, w.channels).apply { setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5) }
        val head = java.io.ByteArrayOutputStream()
        val body = File(out.path + ".frames")
        try {
            body.outputStream().buffered(1 shl 16).use { frames ->
                val b = ByteArray(1 shl 16)
                java.security.DigestInputStream(w.open(), said).use { pcm ->
                    run(format, w.rate, w.channels, pcm, stopped, { f -> f.getByteBuffer("csd-0")?.let { h -> head.write(ByteArray(h.remaining()).also(h::get)) } }) { data, info ->
                        if (info.size > b.size) frames.write(ByteArray(info.size).also { data.get(it) }) else { data.get(b, 0, info.size); frames.write(b, 0, info.size) }
                    }
                }
            }
            out.outputStream().use { o -> o.write(finished(head.toByteArray(), w.frames, said.digest())); body.inputStream().use { it.copyTo(o) } }
        } finally {
            body.delete()
        }
    }

    /** ⚠ Pure: a FLAC file's [head] ("fLaC" and its STREAMINFO first) with the song's length and the MD5 of its samples in it. */
    internal fun finished(head: ByteArray, frames: Long, md5: ByteArray): ByteArray {
        check(head.size >= 42 && String(head, 0, 4, Charsets.US_ASCII) == "fLaC" && head[4].toInt() and 0x7F == 0) { "the FLAC encoder gave no header" }
        val b = ByteBuffer.wrap(head.copyOf())
        // Its last 36 bits are the length; the rate, the channels and the bits of a sample are before it.
        b.putLong(18, b.getLong(18) and (0xF_FFFF_FFFFL).inv() or (frames and 0xF_FFFF_FFFFL))
        md5.copyInto(b.array(), 26, 0, 16)
        return b.array()
    }

    private fun opus(w: WavFile, out: File, kbps: Int, stopped: () -> Boolean) {
        val pcm = at(w, OPUS_RATES)
        val rate = pcm?.rate ?: w.rate
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, rate, w.channels).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            setInteger(MediaFormat.KEY_COMPLEXITY, 10)
        }
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        try {
            var track = -1
            val sound = pcm?.let { p -> ByteBuffer.allocate(p.samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(p.samples) }.array().inputStream() } ?: w.open()
            sound.use { s ->
                run(format, rate, w.channels, s, stopped, { f -> track = muxer.addTrack(f); muxer.start() }) { data, info -> muxer.writeSampleData(track, data, info) }
            }
            muxer.stop()
        } finally {
            runCatching { muxer.release() }
        }
    }

    /** [pcm] (16-bit, interleaved) through Android's encoder of [format]: [start] gets the format it gives, [packet] each piece. */
    private fun run(
        format: MediaFormat, rate: Int, channels: Int, pcm: InputStream, stopped: () -> Boolean,
        start: (MediaFormat) -> Unit, packet: (ByteBuffer, MediaCodec.BufferInfo) -> Unit,
    ) {
        // ⚠ As in [AudioMux]: each input buffer is a round trip to the codec service, so big ones.
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 256 shl 10)
        val codec = MediaCodec.createEncoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var started = false
            var fed = 0L
            var done = false
            var some = ByteArray(0)
            while (true) {
                if (stopped()) throw java.util.concurrent.CancellationException("cancelled")
                if (!done) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val room = buf.capacity() / (2 * channels) * (2 * channels)
                        if (some.size != room) some = ByteArray(room)
                        val n = pcm.fill(some)
                        val us = fed / (2 * channels) * 1_000_000L / rate
                        done = n == 0
                        buf.clear()
                        buf.put(some, 0, n)
                        codec.queueInputBuffer(i, 0, n, us, if (done) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        fed += n
                    }
                }
                // ⚠ Every piece that is ready, each time ([AudioMux]): an input buffer is free only once what came of it is taken.
                while (true) {
                    val o = codec.dequeueOutputBuffer(info, if (done) 10_000 else 0)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { if (!started) { started = true; start(codec.outputFormat) }; continue }
                    if (o < 0) break
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        check(started) { "the encoder gave no format" }
                        val data = codec.getOutputBuffer(o)!!
                        data.position(info.offset)
                        data.limit(info.offset + info.size)
                        packet(data, info)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
    }
}
