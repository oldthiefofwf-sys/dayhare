package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.api.comfy.ComfyNodes.EDGE
import com.abrah.nightmare.api.comfy.ComfyNodes.bool
import com.abrah.nightmare.api.comfy.ComfyNodes.entry
import com.abrah.nightmare.api.comfy.ComfyNodes.float
import com.abrah.nightmare.api.comfy.ComfyNodes.int
import com.abrah.nightmare.api.comfy.ComfyNodes.link
import com.abrah.nightmare.api.comfy.ComfyNodes.out
import com.abrah.nightmare.api.comfy.ComfyNodes.pick
import com.abrah.nightmare.api.comfy.ComfyNodes.seed
import com.abrah.nightmare.api.comfy.ComfyNodes.text
import com.abrah.nightmare.music.MusicAudio
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/**
 * ⭐⭐ ComfyUI's nodes for clips and songs, by the names, inputs and outputs ComfyUI gives them; none of its code. What a sampler makes of
 * them is [ComfyClips]' to say.
 */
internal object ComfyClipNodes {
    private val clip = link("clip", "CLIP")
    private val vae = link("vae", "VAE")
    private val positive = link("positive", "CONDITIONING")
    private val negative = link("negative", "CONDITIONING")
    private val samples = link("samples", "LATENT", clips = true)
    private val LATENT = listOf(out("LATENT"))
    private val AUDIO = listOf(out("AUDIO"))
    private val THREE = listOf(out("CONDITIONING", "positive"), out("CONDITIONING", "negative"), out("LATENT", "latent"))

    private fun side(name: String, default: Long, step: Long = 16, min: Long = 16) = int(name, default, min, EDGE, step)
    private fun length(default: Long, step: Long = 4, min: Long = 1) = int("length", default, min, EDGE, step, tip = "Frames. A clip is as long as its model makes them: the nearest length is used, and said.")
    private val batch = int("batch_size", 1, 1, 4096)
    private fun picture(name: String) = link(name, "IMAGE", required = false)

    private fun PlanNode.one() { if (int("batch_size") > 1) fail("batch_size", "one clip a run", "batch_size 1, and the workflow again with another seed") }
    private fun PlanNode.empty(start: ImageV? = null, control: FilmV? = null): VideoLatent { one(); return VideoLatent(int("width"), int("height"), int("length"), def.cls, start, null, control) }

    private const val GIVEN = "a video of LoadVideo or a clip made here, through GetVideoComponents"

    /** ⭐ A clip's file of the phone's, planned: it is looked at now, so a video that cannot be read is a refusal. */
    fun loaded(p: PlanNode, f: File, input: String): FilmV {
        val c = p.planner.phone.film(f) ?: p.fail(input, "\"${f.name}\" is not a video this phone can read", "an MP4 (H.264 or HEVC)")
        return FilmV(p.id, c.w, c.h, c.frames, c.fps, c.sound) { c }
    }

    private val latents = listOf(
        NodeDef("EmptyHunyuanLatentVideo", "Empty Hunyuan Video 1.0 Latent", "model/latent/hunyuan video", listOf(side("width", 848), side("height", 480), length(25), batch), LATENT,
            about = "An empty clip for a video model that starts from a text: Wan 2.2 5B, Wan 2.1.") { listOf(empty()) },
        NodeDef("Wan22ImageToVideoLatent", "Wan22ImageToVideoLatent", "model/conditioning/wan", listOf(vae, side("width", 1280, 32, 32), side("height", 704, 32, 32), length(49), batch, picture("start_image")), LATENT,
            about = "Wan 2.2 5B: a clip from a text, or from start_image as its first frame.") { listOf(empty(imageOrNull("start_image"))) },
        NodeDef(
            "WanImageToVideo", "WanImageToVideo", "model/conditioning/wan",
            listOf(positive, negative, vae, side("width", 832), side("height", 480), length(81), batch, link("clip_vision_output", "CLIP_VISION_OUTPUT", required = false), picture("start_image"), picture("ref_pad_image")), THREE,
            about = "Wan 2.2 14B: a clip that starts from start_image.",
        ) {
            if (imageOrNull("ref_pad_image") != null) fail("ref_pad_image", "no model here pads a clip with a reference picture", "start_image")
            listOf(cond("positive"), cond("negative"), empty(imageOrNull("start_image")))
        },
        NodeDef(
            "Wan22FunControlToVideo", "Wan22FunControlToVideo", "model/conditioning/wan/fun control",
            listOf(positive, negative, vae, side("width", 832), side("height", 480), length(81), batch, picture("ref_image"), link("control_video", "IMAGE", required = false, clips = true)), THREE,
            about = "Wan 2.2 Fun Control: ref_image moves like control_video. Give it the video as it is: the phone finds the pose in it by itself.",
        ) {
            val by = when (val v = any("control_video")) {
                null -> null
                is FramesV -> v.film
                else -> fail("control_video", "a picture is no video to follow", GIVEN)
            }
            listOf(cond("positive"), cond("negative"), empty(imageOrNull("ref_image"), by))
        },
        NodeDef(
            "MiniMaxH3ImageToVideo", "MiniMax H3 Image to Video", "model/conditioning/minimax",
            listOf(clip, vae, text("prompt", multiline = true), side("width", 1344, 32, 32), side("height", 768, 32, 32), int("length", 124, 5, 3600, 17, tip = "Frames, 24 a second."), picture("first_frame"), picture("last_frame")),
            listOf(out("CONDITIONING", "positive"), out("LATENT")),
            about = "MiniMax H3: a clip with sound from a text, or from first_frame. The phone turns a plain prompt into the layout H3 reads.",
        ) {
            if (imageOrNull("last_frame") != null) fail("last_frame", "no model here is given a clip's last frame", "first_frame")
            listOf(CondV(str("prompt"), clip()), VideoLatent(int("width"), int("height"), int("length"), def.cls, imageOrNull("first_frame")))
        },
        NodeDef(
            "MiniMaxH3ReferenceToVideo", "MiniMax H3 Reference to Video", "model/conditioning/minimax",
            listOf(clip, text("prompt", multiline = true), side("width", 1344, 32, 32), side("height", 768, 32, 32), int("length", 124, 5, 3600, 17, tip = "Frames, 24 a second."), pick("ref_image_size", "match", "max"),
                link("vae", "VAE", required = false), link("audio_vae", "VAE", required = false), In("ref_images", "IMAGE", required = false, grow = In.Grow("ref_image_", max = 9, optional = true)),
                In("ref_videos", "IMAGE", required = false, grow = In.Grow("ref_video_", max = 3, optional = true)), In("ref_video_audios", "AUDIO", required = false, grow = In.Grow("ref_video_audio_", max = 3, optional = true)),
                In("ref_audios", "AUDIO", required = false, grow = In.Grow("ref_audio_", max = 3, optional = true))),
            listOf(out("CONDITIONING", "positive"), out("LATENT")),
            about = "MiniMax H3 Reference: what is on a picture, in a new scene, with sound. One picture here, and no reference videos or sounds.",
        ) {
            for (n in listOf("ref_videos", "ref_video_audios", "ref_audios")) if (many(n).isNotEmpty()) fail(n, "the phone's MiniMax H3 is given pictures only", "ref_images.ref_image_0")
            val all = many("ref_images").filterIsInstance<ImageV>()
            if (all.sumOf { it.n } > 1) fail("ref_images", "${all.sumOf { it.n }} reference pictures: the phone's MiniMax H3 takes one", "one picture, with all that is needed on it (ImageStitch puts two side by side)")
            listOf(CondV(str("prompt"), clip()), VideoLatent(int("width"), int("height"), int("length"), def.cls, reference = all.firstOrNull()))
        },
        NodeDef(ComfyClips.SONG_LATENT, "Empty Ace Step 1.5 Latent Audio", "model/latent/ace", listOf(float("seconds", 120.0, 1.0, 1000.0, 0.01), batch), LATENT, about = "An empty song of so many seconds: 5 to 180 here.") { one(); listOf(SongLatent(float("seconds"))) },
        NodeDef(
            ComfyClips.SONG_PROMPT, ComfyClips.SONG_PROMPT, "model/conditioning/ace",
            listOf(clip, text("tags", multiline = true, tip = "The style: genre, instruments, mood, voice."), text("lyrics", multiline = true, tip = "The words, with [verse] and [chorus] between them. [Instrumental] for none."), seed("seed"), int("bpm", 120, 10, 300),
                float("duration", 120.0, 0.0, 2000.0, 0.1), pick("timesignature", "2", "3", "4", "6", default = "4"), pick("language", *LANGUAGES, default = "en"), pick("keyscale", *KEYS), bool("generate_audio_codes", true),
                float("cfg_scale", 2.0, 0.0, 100.0, 0.1), float("temperature", 0.85, 0.0, 2.0), float("top_p", 0.9, 0.0, 2000.0), int("top_k", 0, 0, 100), float("min_p", 0.0, 0.0, 1.0, 0.001)),
            listOf(out("CONDITIONING")),
            about = "ACE-Step 1.5: the style, the words, the tempo and the key. generate_audio_codes false leaves the planner out: faster, and less true to the words.",
        ) {
            if (str("timesignature") != "4") note("the engine plans the time signature itself: ${str("timesignature")} has no effect; say it in tags (\"waltz\", \"6/8\")", "timesignature")
            if (float("cfg_scale") != 2.0 || abs(float("temperature") - 0.85) > 1e-6 || abs(float("top_p") - 0.9) > 1e-6 || int("top_k") != 0 || float("min_p") != 0.0) note("the planner runs with its own settings: cfg_scale, temperature, top_p, top_k and min_p have no effect", "cfg_scale")
            val bpm = int("bpm")
            if (bpm < com.abrah.nightmare.music.MusicNode.BPM_MIN) note("bpm $bpm is brought to ${com.abrah.nightmare.music.MusicNode.BPM_MIN}, the slowest there is", "bpm")
            listOf(CondV(str("tags"), clip(), song = SongWords(str("lyrics"), maxOf(bpm, com.abrah.nightmare.music.MusicNode.BPM_MIN), MusicAudio.keyOf(str("keyscale")), str("language").takeIf { it != "unknown" }.orEmpty(), bool("generate_audio_codes"))))
        },
    )

    private val LANGUAGES get() = ("ar az bg bn ca cs da de el en es fa fi fr he hi hr ht hu id is it ja ko la lt ms ne nl no pa pl pt ro ru sa sk sr sv sw ta te th tl tr uk ur vi yue zh unknown").split(' ').toTypedArray()
    private val KEYS get() = listOf("major", "minor").flatMap { m -> "C C# Db D D# Eb E F F# Gb G G# Ab A A# Bb B".split(' ').map { "$it $m" } }.toTypedArray()

    private fun decode(cls: String, title: String, vararg more: In) = NodeDef(cls, title, "model/latent", listOf(samples, vae) + more, AUDIO, about = "The song of ACE-Step, or the sound MiniMax H3 makes with its clip.") {
        val l = latent("samples") as? SampledClip ?: fail("samples", "that latent holds no sound", "the LATENT of a KSampler with ACE-Step, or of a sampler with MiniMax H3")
        if (!l.film.song && (!l.film.sound || l.film.control != null)) fail("samples", "${l.label} makes no sound", if (l.film.control != null) "the audio of GetVideoComponents, from the driving video" else "CreateVideo without audio")
        l.parts(vae(), true)
        listOf(SoundV(l.film))
    }

    /** What an output node with a clip does on its turn: the canvas is shown it; else its file goes to [type] and [ui] names it. */
    private fun PlanNode.keeps(film: FilmV, type: String, prefix: String, ui: (JSONObject) -> JSONObject, ext: String, file: (Exec, ClipFile) -> File) = onRun { x ->
        val c = film.get(x)
        x.showClip?.let { it(id, c); return@onRun Saved(JSONObject()) }
        val files = x.files ?: error("no place to save to")
        Saved(ui(entry(files.save(type, prefix, ext, c.w, c.h, 0) { file(x, c).readBytes() })))
    }

    private fun PlanNode.sound(type: String, prefix: String, format: String): List<Any?> {
        val s = any("audio") as SoundV
        if (format == "mp3") s.film.mp3 = true
        keeps(s.film, type, prefix, { JSONObject().put("audio", JSONArray().put(it)) }, "m4a") { x, c -> x.phone.sound(File(c.path)) }
        return listOf(s)
    }

    private const val AS_M4A = "Saved as M4A (AAC). In the app the song is kept in Results, and as an MP3 in the phone's Music folder when mp3 is chosen."
    private val quality = arrayOf("V0", "128k", "320k")

    private val videos = listOf(
        decode("VAEDecodeAudio", "VAE Decode Audio"),
        decode("VAEDecodeAudioTiled", "VAE Decode Audio (Tiled)", int("tile_size", 512, 32, 8192, 8), int("overlap", 64, 0, 1024, 8)),
        NodeDef("LoadVideo", "Load Video", "video", listOf(In("file", "COMBO", shown = { f -> f.list("input").filter { it.substringAfterLast('.').lowercase() in FILMS } }, tip = "A name POST /upload/image answered for a video.")), listOf(out("VIDEO")),
            about = "A video of the phone's, or one sent with POST /upload/image.") {
            val name = str("file")
            val files = planner.files ?: error("no place to load from")
            val f = files.find(name) ?: fail("file", "Invalid video file: $name", "a name POST /upload/image (form field \"image\") answered for a video")
            listOf(VideoV(loaded(this, f, "file")))
        },
        NodeDef("GetVideoComponents", "Get Video Components", "video", listOf(link("video", "VIDEO")),
            listOf(out("IMAGE", "images"), out("AUDIO", "audio"), out("FLOAT", "fps"), out("COMBO", "bit_depth"), out("COMBO", "color_space")), about = "images go to Wan22FunControlToVideo or CreateVideo; a single frame cannot be taken out.") {
            val f = (any("video") as VideoV).film
            listOf(FramesV(f), if (f.sound) SoundV(f) else null, f.fps, "8", "sRGB")
        },
        NodeDef(
            "CreateVideo", "Create Video", "video",
            listOf(link("images", "IMAGE", clips = true), float("fps", 30.0, 1.0, 120.0, 1.0), link("audio", "AUDIO", required = false), pick("bit_depth", "auto", "8", "10", required = false), pick("color_space", "sRGB", "HDR", "HDR PQ", required = false), pick("codec", "none", "auto", "h264", "av1", required = false)),
            listOf(out("VIDEO")), about = "A clip out of a video model's frames, at the rate its model makes; with its own sound, or the driving video's.",
        ) {
            val f = (any("images") as? FramesV ?: fail("images", "a video is made of a clip's frames, not of pictures", "the IMAGE of a VAEDecode after a video model")).film
            if (abs(float("fps") - f.fps) > 0.01) note("the clip stays at ${ComfySample.num(f.fps)} frames a second, what it was made at", "fps")
            if (str("bit_depth") == "10" || str("color_space") != "sRGB") note("clips are 8-bit sRGB here", "color_space")
            if (str("codec") == "av1") note("clips are H.264 here", "codec")
            val a = (any("audio") as? SoundV)?.film
            when {
                a == null -> if (f.sound && f.control == null) note("the clip has a sound of its own, and keeps it", "audio")
                a === f -> Unit
                a === f.control -> f.keepsSound = true
                else -> fail("audio", "a clip keeps its own sound or its driving video's: no other can be laid under it here", "no audio, or the AUDIO that belongs to these images")
            }
            listOf(VideoV(f))
        },
        NodeDef(
            "SaveVideo", "Save Video", "video",
            listOf(link("video", "VIDEO"), text("filename_prefix", "video/ComfyUI"),
                In("format", "COMBO", default = "auto", options = { listOf("auto", "mp4") }, near = { _, _ -> "\"auto\" or \"mp4\": clips are MP4 here" }, dyn = mapOf("auto" to listOf(codec(true)), "mp4" to listOf(codec(true)))), codec(false)),
            listOf(out("VIDEO", "video")), output = true, about = "MP4, H.264.",
        ) {
            if (listOf("format.codec", "codec").any { str(it) == "av1" }) note("clips are H.264 here", "codec")
            val v = any("video") as VideoV
            if (v.film.song) fail("video", "a song is no video", "SaveAudioAdvanced")
            keeps(v.film, "output", str("filename_prefix"), { JSONObject().put("images", JSONArray().put(it)).put("animated", JSONArray().put(true)) }, "mp4") { _, c -> File(c.path) }
            listOf(v)
        },
        NodeDef(
            "SaveAudioAdvanced", "Save Audio (Advanced)", "audio",
            listOf(link("audio", "AUDIO"), text("filename_prefix", "audio/ComfyUI"),
                In("format", "COMBO", default = "flac", options = { listOf("flac", "mp3", "opus") }, dyn = mapOf("flac" to emptyList(), "mp3" to listOf(pick("quality", *quality)), "opus" to listOf(pick("quality", "64k", "96k", "128k", "192k", "320k", default = "128k"))))),
            listOf(out("AUDIO", "audio")), output = true, about = AS_M4A,
        ) { sound("output", str("filename_prefix"), str("format")) },
        NodeDef("SaveAudioMP3", "Save Audio (MP3) (DEPRECATED)", "audio", listOf(link("audio", "AUDIO"), text("filename_prefix", "audio/ComfyUI"), pick("quality", *quality)), listOf(out("AUDIO", "audio")), output = true, about = AS_M4A) { sound("output", str("filename_prefix"), "mp3") },
        NodeDef("SaveAudio", "Save Audio (FLAC) (DEPRECATED)", "audio", listOf(link("audio", "AUDIO"), text("filename_prefix", "audio/ComfyUI")), listOf(out("AUDIO", "audio")), output = true, about = AS_M4A) { sound("output", str("filename_prefix"), "flac") },
        NodeDef("PreviewAudio", "Preview Audio", "audio", listOf(link("audio", "AUDIO")), listOf(out("AUDIO", "audio")), output = true) { sound("temp", "ComfyUI_temp", "flac") },
    )

    private fun codec(required: Boolean) = pick("codec", "auto", "h264", "av1", required = required)

    /** The videos a phone reads. */
    val FILMS = setOf("mp4", "m4v", "mov", "webm", "mkv", "3gp")

    val ALL: List<NodeDef> = latents + videos
}
