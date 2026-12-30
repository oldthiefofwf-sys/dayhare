package com.abrah.nightmare.api.comfy

import android.content.Context
import com.abrah.nightmare.ContextKey
import com.abrah.nightmare.Graph
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.LoadImageNode
import com.abrah.nightmare.NeedsDownload
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.NodeRun
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.OthersFailed
import com.abrah.nightmare.Outcome
import com.abrah.nightmare.Port
import com.abrah.nightmare.R
import com.abrah.nightmare.SelectedModel
import com.abrah.nightmare.Value
import com.abrah.nightmare.Widget
import com.abrah.nightmare.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * ⭐⭐⭐ **ComfyUI's nodes on the app's own canvas**: one node type for each [NodeDef], with ComfyUI's titles, ports, inputs and defaults.
 *
 * What flows between them on the phone is not a model or a latent (the engine keeps those to itself) but the workflow so far
 * ([Value.Comfy]). A node that ends one (Save Image, Preview Image…), or a node of the app that reads a picture from one, runs it whole:
 * the same [Planner] as `POST /prompt`, so a flow here and the same workflow over the API are checked and rendered the same way.
 */
object ComfyCanvas {
    const val PREFIX = "comfy."

    /** The nodes that open a picture: here it is picked from the phone, not from an input folder. */
    val LOADS: Set<String> = setOf("LoadImage", "LoadImageMask", "LoadImageOutput").mapTo(LinkedHashSet()) { PREFIX + it }

    /** …and the one that opens a video. */
    val FILMS: Set<String> = setOf(PREFIX + "LoadVideo")

    /** The nodes a clip or a song ends in. */
    val CLIP_SAVES: Set<String> = setOf("SaveVideo", "SaveAudioAdvanced", "SaveAudioMP3", "SaveAudioOpus", "SaveAudio").mapTo(LinkedHashSet()) { PREFIX + it }

    /** What a Run keeps in Results by itself. */
    val SAVES: Set<String> = setOf("SaveImage", "SaveImageAdvanced").mapTo(LinkedHashSet()) { PREFIX + it } + CLIP_SAVES

    /** The nodes that show the picture a flow ends with. */
    val SINKS: Set<String> = SAVES + setOf("PreviewImage", "MaskPreview", "ImageCompare", "PreviewAudio").map { PREFIX + it }

    /** The nodes whose picture forms while they run. */
    val SAMPLERS: Set<String> = setOf("KSampler", "KSamplerAdvanced", "SamplerCustom", "SamplerCustomAdvanced").mapTo(LinkedHashSet()) { PREFIX + it }

    /** Only for a program on the other end of the WebSocket. */
    private val API_ONLY = setOf("SaveImageWebsocket")

    /** ⭐ ComfyUI's own knob beside a seed: what becomes of it after a Run ([after]). */
    const val CONTROL = "control_after_generate"
    val CONTROLS = listOf("fixed", "increment", "decrement", "randomize")

    /** ⭐ The settings shown as ports, so a value can be wired in: ComfyUI's "convert widget to input". Their names, by commas. */
    const val AS_PORTS = "_ports"

    /** The picked picture and the drawing over it, by the names `core.image` gives them. */
    const val URI = "uri"

    /** ⭐ The mask painted on that picture ([com.abrah.nightmare.MaskState], encoded): it becomes the picture's transparent part, as ComfyUI's mask editor writes it. */
    const val MASK = "painted_mask"

    /** ⭐ What was painted on the picture [node] opens, or null when nothing was. ⚠ No growing and no blur: GrowMask and FeatherMask do that. */
    fun painted(node: Node): com.abrah.nightmare.MaskState? =
        node.params[MASK]?.ifBlank { null }?.let { com.abrah.nightmare.MaskState.decode(it).copy(growFrac = 0f, featherFrac = 0f) }?.takeIf { it.ops.isNotEmpty() }

    fun has(type: String?): Boolean = type != null && type.startsWith(PREFIX) && type != TiledRedraw.name

    /** ⚠ Lazy: other top-level lists of node types read this object while they are being made themselves. */
    val TYPES: List<ComfyCanvasNode> by lazy { ComfyNodes.ALL.values.filter { it.cls !in API_ONLY }.map { ComfyCanvasNode(it) } }

    private val byName by lazy { TYPES.associateBy { it.name } }
    fun of(type: String?): ComfyCanvasNode? = byName[type]

    // ---- the phone behind the lists --------------------------------------------------------------------------------------

    /** ⚠ A test stands in for the phone with this. */
    internal var standIn: ((NodeCtx) -> CanvasPhone)? = null
    /** ⚠ …and for its lists with this. */
    internal var standInLists: ComfyPhone? = null
    private var lists: Pair<Context, PhoneFiles>? = null

    /** What an opened workflow's names are looked up in. ⚠ Reads the disk: never on the main thread. */
    internal fun shelf(context: Context): ComfyPhone = standInLists ?: files(context)

    /** ⭐ What is installed, for the lists of the loaders. ⚠ Reads the disk: never on the main thread. */
    @Synchronized
    fun files(context: Context): PhoneFiles {
        val app = context.applicationContext ?: context
        lists?.takeIf { it.first === app }?.let { return it.second }
        return Listing(app).also { lists = app to it }
    }

    private class Listing(app: Context) : PhoneFiles(app, ImageStore()) {
        override fun made(on: RenderEvents, make: ((String, Pix) -> String) -> Graph): Made = error("this one only lists")
        override fun stop() {}
        override fun free() {}
    }

    /** ⭐ What [i] offers on this phone now. Empty for a setting that is no list. */
    fun choices(phone: ComfyPhone, i: In): List<String> = i.options?.let { f -> runCatching { f(phone) }.getOrNull() } ?: fixed(i).orEmpty()

    private val NO_MODELS = setOf("models", "videoModels", "songModels")

    /** A phone with no models that knows nothing else: a list that can do without one has the same start on every phone. */
    private val nobody = java.lang.reflect.Proxy.newProxyInstance(ComfyPhone::class.java.classLoader, arrayOf(ComfyPhone::class.java)) { _, m, _ ->
        if (m.name in NO_MODELS) emptyList<Any>() else throw UnsupportedOperationException(m.name)
    } as ComfyPhone

    /** ⭐ The choices of a list that does not depend on the phone (schedulers, kinds), and "euler" of the samplers; null for one that does. */
    internal fun fixed(i: In): List<String>? = i.options?.let { f -> runCatching { f(nobody) }.getOrNull() }?.ifEmpty { null }

    /**
     * The choice a list starts on, as ComfyUI starts on its first; for a model, the one the app has selected. ⭐ For a text encoder and a
     * VAE, what [model] itself reads (the selected one, if it is not said): the first of the list seldom fits it.
     */
    internal fun first(phone: ComfyPhone, i: In, model: String? = null): String? {
        i.default?.let { return it.toString() }
        val all = choices(phone, i)
        if (i.name in MODEL_LISTS) return selected()?.id?.takeIf { it in all } ?: all.firstOrNull()
        // ⭐ A LoRA made for the model, where there is one: the first of the folder may be another network's, and would do nothing.
        if (i.name == "lora_name") return runCatching {
            val base = if (model?.let { ComfyNames.song(phone, it) } != null) com.abrah.nightmare.LoraLibrary.Base.ACE
                else (model?.let { ComfyNames.anyModel(phone, it)?.value } ?: selected())?.let { com.abrah.nightmare.LoraLibrary.Base.of(it) }
            all.firstOrNull { phone.loraBase(it) == base }
        }.getOrNull() ?: all.firstOrNull()
        return (model ?: selected()?.id)?.let { ownPart(phone, i, it) }?.takeIf { it in all } ?: all.firstOrNull()
    }

    /** ⭐ The entry of the list [i], text encoders or VAEs, that [model] itself reads; null for another list. */
    internal fun ownPart(phone: ComfyPhone, i: In, model: String): String? {
        // ⭐ Load CLIP (Dual) reads two of one model's: FLUX.1's CLIP-L and T5, or ACE-Step's text encoder and planner.
        val (kind, at) = when (i.name) {
            "clip_name" -> PartKind.CLIP to null; "clip_name1" -> PartKind.CLIP to 0; "clip_name2" -> PartKind.CLIP to 1
            "vae_name" -> PartKind.VAE to null
            else -> return null
        }
        val spec = ComfyNames.anyModel(phone, model)?.value
        val mine = runCatching { if (spec != null) phone.partsOf(spec, kind) else if (ComfyNames.song(phone, model) != null) phone.songParts(kind) else null }.getOrNull()
        return own(phone, if (at == null) mine else mine?.files?.getOrNull(at)?.let { mine.copy(name = it.slot, files = listOf(it)) })
    }

    private fun selected() = runCatching { SelectedModel.spec }.getOrNull()

    /** The list's entry for the file [mine] is: models that hold the same file share one. */
    private fun own(phone: ComfyPhone, mine: ComfyPart?): String? = runCatching {
        if (mine == null) return null
        val all = phone.parts(mine.kind).filter { it.unusable == null }
        fun sames(it: ComfyPart) = it.files.isNotEmpty() && it.files.all { f -> mine.files.any { m -> m.sign == f.sign && (m.path == f.path || phone.same(m.path, f.path)) } }
        (all.firstOrNull { it.name == mine.name } ?: all.firstOrNull(::sames) ?: all.firstOrNull { p -> p.files.any { f -> mine.files.any { it.sign == f.sign } } })?.name
    }.getOrNull()

    /** The model [nodes] load, as it is written there; null while nothing is chosen. */
    internal fun modelOf(nodes: Collection<Map<String, String>>): String? =
        nodes.firstNotNullOfOrNull { n -> MODEL_LISTS.firstNotNullOfOrNull { n[it]?.ifBlank { null } } }

    private val MODEL_LISTS = setOf("ckpt_name", "unet_name")

    // ---- after a run -------------------------------------------------------------------------------------------------------

    /** ⚠ As far as the engine tells seeds apart ([ComfySample.seed]), so the number on the node is the one that made the picture. */
    private const val SEED_TOP = Int.MAX_VALUE.toLong()

    /** ⭐ The seeds a finished Run leaves for the next one ([CONTROL]): node id -> what to write. ⚠ Pure but for [roll]. */
    fun after(graph: Graph, roll: () -> Long = { 1 + (Math.random() * (SEED_TOP - 1)).toLong() }): Map<String, Map<String, String>> =
        graph.nodes.mapNotNull { n ->
            val t = of(n.type) ?: return@mapNotNull null
            val seed = t.seedInput ?: return@mapNotNull null
            // ⚠ A seed that is wired in is not this node's to change.
            if (seed in n.inputs) return@mapNotNull null
            val now = n.params[seed]?.toLongOrNull() ?: 0L
            val next = when (n.params[CONTROL] ?: t.widgets.first { it.name == CONTROL }.default) {
                "increment" -> now + 1
                "decrement" -> maxOf(0L, now - 1)
                "randomize" -> roll()
                else -> return@mapNotNull null
            }
            n.id to mapOf(seed to next.toString())
        }.toMap()

    /** What a picture is filed with: its sampler's seed, the model that made it and its prompt. */
    class Facts(val seed: String?, val model: String?, val prompt: String?)

    /** ⭐ [Facts] of what node [from] shows, read off the nodes behind it, the nearest first; null when no ComfyUI sampler is. */
    fun facts(graph: Graph, from: String?): Facts? {
        fun back(id: String?, want: (Node) -> Boolean): Node? {
            val seen = HashSet<String>()
            val queue = ArrayDeque(listOfNotNull(id))
            while (queue.isNotEmpty()) {
                val n = graph.byId[queue.removeFirst()]?.takeIf { seen.add(it.id) } ?: continue
                if (want(n)) return n
                queue += n.inputs.values.map { it.node }
            }
            return null
        }
        val sampler = back(from) { it.type in SAMPLERS } ?: return null
        val loader = back(sampler.id) { n -> MODEL_LISTS.any { !n.params[it].isNullOrBlank() } }
        val name = MODEL_LISTS.firstNotNullOfOrNull { loader?.params?.get(it)?.ifBlank { null } }
        val seed = back(sampler.id) { of(it.type)?.seedInput != null }
        val text = back((sampler.inputs["positive"] ?: sampler.inputs["guider"])?.node ?: sampler.id) { n -> TEXTS.any { !n.params[it].isNullOrBlank() } }
        return Facts(
            seed?.let { it.params[of(it.type)?.seedInput] }, name?.let { com.abrah.nightmare.ModelCatalog.byId(it)?.label ?: it },
            TEXTS.firstNotNullOfOrNull { text?.params?.get(it)?.ifBlank { null } },
        )
    }

    private val TEXTS = listOf("text", "prompt", "tags", "text_g", "clip_l", "t5xxl")

    /** Whether a Run of [graph] would end nowhere: ComfyUI nodes, and none that shows or saves anything. */
    fun endsNowhere(graph: Graph, types: Map<String, NodeType>): Boolean {
        val mine = graph.nodes.filter { has(it.type) }
        if (mine.isEmpty() || mine.any { of(it.type)?.def?.output == true }) return false
        val ids = mine.mapTo(HashSet()) { it.id }
        return graph.nodes.none { n -> !has(n.type) && types[n.type] != null && n.inputs.values.any { it.node in ids } }
    }

    /** Where it is written down which way switch [n] goes: on itself, or in the one Boolean node it reads. */
    private fun lever(graph: Graph, n: Node): Pair<Node, String>? {
        if (n.type != PREFIX + "ComfySwitchNode") return null
        val s = n.inputs["switch"] ?: return n to "switch"
        return graph.byId[s.node]?.takeIf { it.type == PREFIX + "PrimitiveBoolean" && it.inputs.isEmpty() }?.let { it to "value" }
    }

    private fun goes(graph: Graph, n: Node): String? =
        lever(graph, n)?.let { (at, key) -> at.params[key]?.toBooleanStrictOrNull() }?.let { if (it) "on_true" else "on_false" }

    /** ⭐ The one switch that, put the other way, lets [graph] run without the nodes that are not here, and which way that is. */
    fun wayAround(graph: Graph): Pair<Node, Boolean>? = graph.nodes.firstNotNullOfOrNull { n ->
        val (at, key) = lever(graph, n) ?: return@firstNotNullOfOrNull null
        val now = at.params[key]?.toBooleanStrictOrNull() ?: return@firstNotNullOfOrNull null
        val other = graph.copy(nodes = graph.nodes.map { if (it.id == at.id) it.copy(params = it.params + (key to "${!now}")) else it })
        (at to !now).takeIf { missing(other).first.isEmpty() }
    }

    /**
     * ⭐ The nodes of [graph] that there are none of here and a Run cannot do without, and what to run when there are none of those: ComfyUI's
     * own templates keep a prompt writer behind a switch that is off, and make their picture without it. What hangs on such a node is
     * left out with it.
     */
    fun missing(graph: Graph): Pair<List<Node>, Graph> {
        val gone = graph.nodes.filter { has(it.type) && of(it.type) == null }
        if (gone.isEmpty()) return gone to graph
        val need = used(graph)
        val out = gone.mapTo(HashSet()) { it.id }
        do { val more = graph.nodes.filter { it.id !in out && it.id !in need && it.inputs.values.any { s -> s.node in out } } } while (out.addAll(more.map { it.id }))
        val left = graph.nodes.filter { it.id !in out }.map { n -> n.copy(inputs = n.inputs.filterValues { it.node !in out }) }
        return gone.filter { it.id in need } to graph.copy(nodes = left)
    }

    /** The nodes whose work ends up in something [graph] shows or saves, as its switches stand. */
    fun used(graph: Graph): Set<String> {
        val need = LinkedHashSet<String>()
        val todo = ArrayDeque(graph.nodes.filter { !has(it.type) || of(it.type)?.def?.output == true }.map { it.id })
        while (todo.isNotEmpty()) {
            val n = graph.byId[todo.removeLast()] ?: continue
            if (!need.add(n.id)) continue
            val way = goes(graph, n)
            n.inputs.forEach { (port, s) -> if (way == null || port == "switch" || port == way) todo += s.node }
        }
        return need
    }

    /** ⭐ The models a Run of [graph] draws with, by the names its loaders have, in the order of the nodes. */
    fun models(graph: Graph): List<String> {
        val need = used(graph)
        return graph.nodes.filter { has(it.type) && it.id in need }.mapNotNull { n -> MODEL_LISTS.firstNotNullOfOrNull { n.params[it]?.ifBlank { null } } }.distinct()
    }

    // ---- running one ---------------------------------------------------------------------------------------------------------

    /** A picture of the canvas read by a ComfyUI node: known to the canvas's plans alone. */
    internal const val PICTURE = "CanvasPicture"

    private val DEFS: Map<String, NodeDef> by lazy {
        ComfyNodes.ALL + (PICTURE to NodeDef(PICTURE, "Picture", "image", listOf(In("ids", "STRING")), listOf("IMAGE" to "IMAGE")) {
            val phone = planner.phone as CanvasPhone
            val all = str("ids").split(' ').map { phone.picture(it) ?: fail("ids", "the picture is no longer in memory", "run it again") }
            listOf(ImageV(id, all.size, all[0].w, all[0].h, all.all { it.alpha }) { all })
        }) + listOf(
            // ⭐ Here a video is a file the person picked, or a clip the flow has made, and not a name in ComfyUI's input folder.
            film("LoadVideo", "VIDEO", ::VideoV), film(FILM, "VIDEO", ::VideoV), film(FILM_SOUND, "AUDIO", ::SoundV),
        ).associateBy { it.cls }
    }

    /** A clip of the canvas read by a ComfyUI node, and its sound. */
    internal const val FILM = "CanvasFilm"
    internal const val FILM_SOUND = "CanvasFilmSound"

    private fun film(cls: String, type: String, look: (FilmV) -> Any) = NodeDef(cls, "Video", "video", listOf(In("file", "STRING")), listOf(type to type)) {
        listOf(look(ComfyClipNodes.loaded(this, File(str("file")), "file")))
    }

    class Played(val pictures: List<Pix>, val text: String?, val clip: ClipFile? = null)

    private var store: ComfyFiles? = null

    /** Where picked pictures wait for their run, by content. */
    @Synchronized
    internal fun inputs(context: Context): ComfyFiles = store ?: ComfyFiles(File(context.cacheDir, "comfy-canvas")).also { store = it }

    /** Lists in which nothing was chosen start as ComfyUI's do; with nothing to start on, the plan says what is missing. */
    private fun choose(phone: ComfyPhone, prompt: JSONObject) {
        val all = prompt.keys().asSequence().toList().map { id -> prompt.getJSONObject(id).let { Triple(id, of(PREFIX + it.getString("class_type")), it.getJSONObject("inputs")) } }
        var model = modelOf(all.map { (_, _, said) -> MODEL_LISTS.associateWith { said.opt(it) as? String ?: "" } })
        // ⚠ The models first: a text encoder's and a VAE's start hangs on them.
        for (models in listOf(true, false)) for ((id, type, said) in all) {
            for (key in said.keys().asSequence().toList()) {
                val i = type?.input(key) { k -> said.opt(k) as? String }?.takeIf { it.type == "COMBO" && said.opt(key) == "" && (it.name in MODEL_LISTS) == models } ?: continue
                val start = first(phone, i, if (models) model else served(prompt, id) ?: model)
                if (start == null) said.remove(key) else said.put(key, start)
                if (models && model == null) model = start
            }
        }
    }

    /** ⭐ The model that the text encoder or VAE loaded by [id] works for, in a workflow with two: the one of the sampler its text goes to, or of the one whose latent it decodes. */
    private fun served(prompt: JSONObject, id: String): String? {
        val wires = prompt.keys().asSequence().associateWith { n ->
            val said = prompt.getJSONObject(n).getJSONObject("inputs")
            said.keys().asSequence().mapNotNull { k -> (said.opt(k) as? JSONArray)?.let { k to it.optString(0) } }.toMap()
        }
        fun model(from: String): String? {
            var at = from
            repeat(HOPS) {
                at = wires[at]?.let { it["model"] ?: it["guider"] } ?: return prompt.optJSONObject(at)?.getJSONObject("inputs")?.let { o -> MODEL_LISTS.firstNotNullOfOrNull { o.optString(it).ifBlank { null } } }
            }
            return null
        }
        fun samples(n: String) = "model" in wires[n].orEmpty() || "guider" in wires[n].orEmpty()
        val seen = hashSetOf(id)
        val next = ArrayDeque(listOf(id))
        while (next.isNotEmpty()) {
            val at = next.removeFirst()
            for ((n, into) in wires) if (at in into.values && seen.add(n)) {
                if (samples(n)) model(n)?.let { return it }
                var made = into["samples"]
                repeat(HOPS) { made?.let { m -> if (samples(m)) model(m)?.let { return it }; made = wires[m]?.let { it["samples"] ?: it["latent_image"] } } }
                next += n
            }
        }
        return null
    }
    private const val HOPS = 32

    /**
     * ⭐⭐ Runs [nodes] to the end of [last], as [ComfyQueue] does: all of it checked first, then each node in its turn, which the canvas
     * is told ([NodeCtx.others]). Throws [OthersFailed] with every node that has something wrong.
     */
    internal suspend fun play(ctx: NodeCtx, phone: CanvasPhone, nodes: Map<String, String>, last: String): Played {
        val prompt = JSONObject().apply { nodes.forEach { (id, json) -> put(id, JSONObject(json)) } }
        choose(phone, prompt)
        val plan = try {
            Planner(phone, DEFS, prompt).also { p -> ctx.android?.let { p.files = inputs(it) } }.plan()
        } catch (e: Refused) {
            val why = LinkedHashMap<String, String>()
            for (p in e.problems) (p.node?.takeIf { it in nodes } ?: last).let { id -> why[id] = listOfNotNull(why[id], said(ctx, p)).joinToString("\n") }
            throw OthersFailed(why.ifEmpty { mapOf(last to e.message.orEmpty()) }, e.problems.firstNotNullOfOrNull { p ->
                when (p.type) { ComfySample.NEEDS_SNAPREF, ComfySample.NEEDS_CONTROL -> p.extra["download"] as? String
                    // ⭐ No remover at all on the phone: the quick one is offered.
                    else -> NeedsDownload.CUTOUT.takeIf { p.input == "bg_removal_name" && phone.removers().isEmpty() } }
            })
        }
        for (n in plan.notes) if (n.node in nodes) ctx.others.say(n.node, n.text)

        val pictures = LinkedHashMap<String, MutableList<List<Pix>>>()
        val clips = HashMap<String, ClipFile>()
        val job = currentCoroutineContext()[Job]
        var at = last
        val on = object : RenderEvents {
            override val stopped get() = job?.isActive == false
            override fun progress(step: Int, total: Int) = ctx.others.progress(at, step, total)
            override fun phase(name: String?) = ctx.others.phase(at, name)
            override fun preview(bytes: ByteArray) = ctx.others.preview(at, bytes)
            override fun say(text: String) = ctx.others.say(at, text)
            override fun warn(text: String) = ctx.others.warn(at, text)
        }
        val x = Exec(phone, on, plan.let { ctx.android?.let(::inputs) }, show = { id, p -> pictures.getOrPut(id) { ArrayList() } += p }, showClip = { id, c -> clips[id] = c })
        var text: String? = null
        for (n in plan.nodes) {
            if (on.stopped) throw CancellationException("stopped")
            at = n.id
            // ⚠ A Load Image has had its turn already: it is what put the picture there.
            val real = !n.id.startsWith(PICTURE) && (PREFIX + n.cls).let { it !in LOADS && it !in FILMS }
            if (real) ctx.others.start(n.id)
            val t0 = com.abrah.nightmare.wallNanos()
            val saved = try {
                n.run?.invoke(x)
            } catch (e: Throwable) {
                val failed = e as? NodeFailed
                val cause = generateSequence<Throwable>(e) { it.cause }.last()
                if (cause is ComfyStopped || cause is CancellationException || on.stopped) throw CancellationException("stopped")
                if (cause is VirtualMachineError && cause !is OutOfMemoryError) throw cause
                val id = (failed?.node ?: n.id).takeIf { it in nodes } ?: n.id
                throw OthersFailed(mapOf(id to (cause.message ?: cause.javaClass.simpleName)), (cause as? NeedsDownload)?.tool, cause)
            }
            if (n.id == last) text = saved?.ui?.optJSONArray("text")?.optString(0)
            // ⚠ The last one is the caller's own: the executor says how it ended.
            if (real && n.id != last) ctx.others.done(NodeRun(n.id, PREFIX + n.cls, Outcome.RAN, (com.abrah.nightmare.wallNanos() - t0) / 1_000_000, brief(n)))
        }
        val shown = pictures[last].orEmpty()
        return Played(if (plan.nodes.last().cls == "ImageCompare" && shown.size == 2) listOf(beside(shown[0].first(), shown[1].first())) else shown.flatten(), text, clips[last])
    }

    /** What a node came to, in a few words for the run log. */
    private fun brief(n: Planned): String = n.outs.filterNotNull().joinToString(", ") { v ->
        when (v) {
            is ImageV -> "${v.w}x${v.h}" + (if (v.n > 1) " x${v.n}" else "")
            is SampledClip -> if (v.film.song) v.label else "${v.w}x${v.h}, ${v.film.frames} frames"
            is SongLatent -> "${ComfySample.num(v.seconds)} s"
            is VideoLatent -> "${v.w}x${v.h}, ${v.frames} frames"
            is LatentV -> "${v.w}x${v.h}" + (if (v.n > 1) " x${v.n}" else "")
            is ModelV -> v.spec.label
            is SongModelV -> v.song.label
            is CondV -> v.text.lineSequence().firstOrNull().orEmpty().let { if (it.length > 24) it.take(24).trimEnd() + "…" else it }
            is String -> v.take(24)
            is ScoreV -> "ABC"
            is Number, is Boolean -> v.toString()
            else -> typeOf(v)
        }
    }

    /** ⭐ A problem for a person: the two everybody meets in their language, the rest in the planner's own words. */
    private fun said(ctx: NodeCtx, p: Problem): String {
        val i = p.input
        val called = i?.let { ctx.android?.let { a -> com.abrah.nightmare.canvas.ComfyWords.word(a, it) } ?: it }.orEmpty()
        val def = p.cls?.let { DEFS[it] }
        return when {
            p.type == "required_input_missing" && i != null && def?.inputs?.firstOrNull { it.name == i }?.literal == false ->
                ctx.text(R.string.comfy_not_wired, "\"%s\" is not connected", called)
            p.type == "value_not_in_list" && known(p.extra["received_value"]) != null ->
                ctx.text(R.string.comfy_model_missing, "%s is not on the phone yet. Download it under Models", known(p.extra["received_value"])!!)
            p.type == "required_input_missing" && i != null -> ctx.text(R.string.comfy_not_set, "\"%s\" is not set: nothing of this kind is on the phone", called)
            else -> p.message + (p.instead?.let { " → $it" } ?: "")
        }
    }

    /** What the app calls the model or upscaler [name] of its own list, on the phone or not. */
    private fun known(name: Any?): String? = (name as? String)?.let { n ->
        com.abrah.nightmare.ModelCatalog.byId(n)?.label ?: com.abrah.nightmare.UpscalerCatalog.byId(n)?.label
            ?: com.abrah.nightmare.music.MusicModel.LABEL.takeIf { n == com.abrah.nightmare.music.MusicModel.ID }
            ?: com.abrah.nightmare.music.MusicModel.FLASH_LABEL.takeIf { n == com.abrah.nightmare.music.MusicModel.FLASH_ID }
            // ⭐ A part that comes with a video model: that is what to download.
            ?: com.abrah.nightmare.ModelCatalog.video.firstOrNull { s -> (s.files + s.builds.flatMap { it.files }).any { it.url.substringAfterLast('/') == n } }?.label
    }

    /** Two pictures as one, side by side at the first one's height. */
    private fun beside(a: Pix, b: Pix): Pix {
        val r = if (b.h == a.h) b else Pixels.resize(b, maxOf(1, Math.round(b.w.toFloat() * a.h / b.h)), a.h, Scale.BILINEAR)
        val w = a.w + r.w
        val px = IntArray(w * a.h)
        for (y in 0 until a.h) {
            System.arraycopy(a.argb, y * a.w, px, y * w, a.w)
            System.arraycopy(r.argb, y * r.w, px, y * w + a.w, r.w)
        }
        return Pix(w, a.h, px, a.alpha || r.alpha)
    }

    /** ⭐ The picture [v] stands for, made now: for a node of the app that is wired to a ComfyUI one. */
    suspend fun picture(ctx: NodeCtx, v: Value.Comfy): Value.Image {
        v.seen?.let { if (v.type != "MASK" && it.id in ctx.images) return it }
        // ⚠ Only a picture can be made of one; no port of the app takes a model or a latent of ComfyUI's, a plugin's may.
        require(v.type == "IMAGE" || v.type == "MASK" || v.type == "*") { "${v.node} gives ${v.type}, which only ComfyUI's nodes can read" }
        val id = "$PICTURE out"
        val phone = phone(ctx)
        val end = JSONObject().put("class_type", if (v.type == "MASK") "MaskPreview" else "PreviewImage")
            .put("inputs", JSONObject().put(if (v.type == "MASK") "mask" else "images", JSONArray().put(v.node).put(v.slot)))
        val made = play(ctx, phone, v.nodes + (id to end.toString()), id)
        return phone.keep(made.pictures.firstOrNull() ?: throw IllegalStateException("no picture came of it"))
    }

    internal suspend fun phone(ctx: NodeCtx): CanvasPhone = standIn?.invoke(ctx) ?: RunPhone(ctx, currentCoroutineContext()[Job])
}

/** ⭐ A [ComfyPhone] that also knows the canvas's own pictures. */
interface CanvasPhone : ComfyPhone {
    fun picture(id: String): Pix?
    fun keep(p: Pix): Value.Image
    /** ⭐ [c] as the canvas shows, plays and keeps a clip. */
    fun shown(c: ClipFile): Value.Video = throw UnsupportedOperationException("no clips here")
}

/** ⭐ The phone under a Run of the canvas, which has the engine already: its renders are flows run inside that Run ([NodeCtx.flow]). */
private class RunPhone(private val node: NodeCtx, private val job: Job?) :
    PhoneFiles(node.android ?: error("this needs a platform context"), node.images), CanvasPhone {
    private val lists = ComfyCanvas.files(ctx)
    override fun models() = lists.models()
    override fun videoModels() = lists.videoModels()
    override fun songModels() = lists.songModels()

    override fun picture(id: String): Pix? = node.images.get(id)?.let(::pix)
    override fun keep(p: Pix): Value.Image = Value.Image(node.images.put(bitmap(p)), p.w, p.h)

    override fun shown(c: ClipFile): Value.Video {
        val poster = c.poster?.takeIf { it in node.images } ?: android.media.MediaMetadataRetriever().let { r ->
            try {
                r.setDataSource(c.path)
                node.images.put(r.getFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: throw IllegalStateException("${File(c.path).name} has no picture to show"))
            } finally {
                runCatching { r.release() }
            }
        }
        return Value.Video(c.path, c.frames, c.w, c.h, poster)
    }

    override fun made(on: RenderEvents, make: ((String, Pix) -> String) -> Graph): Made {
        val flow = node.flow ?: throw IllegalStateException("this runner cannot render inside a node")
        val dir = File(File(ctx.cacheDir, "comfy-render"), System.nanoTime().toString(36)).apply { mkdirs() }
        try {
            val graph = make { id, p -> File(dir, "$id.png").apply { writeBytes(encode(p, "png")) }.absolutePath }
            // ⚠ A child of the Run's own job, on this thread: Cancel reaches the render, and no other thread waits for it.
            val made = runBlocking(job ?: kotlin.coroutines.EmptyCoroutineContext) { flow(graph, on) }
            return when (made) {
                is Value.Video -> Made(clip = film(made, made.posterId))
                is Value.Image -> Made(node.images.get(made.id)?.let(::pix) ?: throw IllegalStateException("the picture is no longer in the store"))
                else -> Made()
            }
        } catch (e: CancellationException) {
            throw if (on.stopped) ComfyStopped() else IllegalStateException(e.message ?: "timed out", e)
        } finally {
            dir.deleteRecursively()
        }
    }

    override fun stop() {}
    override fun free() {}
}

/** ⭐⭐ One of ComfyUI's nodes as a node of the canvas: [def] says all there is to it. */
class ComfyCanvasNode(val def: NodeDef) : NodeType {
    override val name = ComfyCanvas.PREFIX + def.cls
    override val version = "1"
    override val category = CATEGORY + def.category
    override val paletteName = def.title
    override val about = def.about
    /** ⚠ An id names files and ports, so without the characters those keep for themselves. */
    override val defaultId = def.title.replace('/', '-').replace(':', ' ')
    override fun titleFor(node: Node) = def.title

    val opensPicture = name in ComfyCanvas.LOADS
    val opensVideo = name in ComfyCanvas.FILMS
    /** What it opens is picked from the phone ([ComfyCanvas.URI]); the input that names it in ComfyUI. */
    val opens = opensPicture || opensVideo
    val opened: String? = if (opensPicture) "image" else if (opensVideo) "file" else null
    private val shows = name in ComfyCanvas.SINKS

    /** ⚠ Only the picked picture is made on the app's side: nothing else may run because a sheet was opened. */
    override val appSide = opens
    override val quiet = !def.output && !opens
    override fun contextKey(node: Node): ContextKey? = null
    /** ⚠ A file behind a picked picture can change; what the others stand for is in what they hand on. */
    override val cacheable = def.output

    // ---- inputs ---------------------------------------------------------------------------------------------------------

    /** An input and the name a wire or a value has for it: `images.image0`, `format.bit_depth`. */
    class Slot(val key: String, val input: In, /** The list and the choice it comes with. */ val under: Pair<String, String>? = null, val grown: In? = null)

    private fun grown(i: In): List<Slot> {
        val g = i.grow!!
        val names = g.names ?: List(minOf(g.max, GROW_MAX)) { "${g.prefix}$it" }
        return names.map { Slot("${i.name}.$it", In("${i.name}.$it", i.type, required = false), grown = i) }
    }

    /** Every input there can be. ⚠ The picture of a Load Image is its picker's ([ComfyCanvas.URI]). */
    val slots: List<Slot> = def.inputs.filterNot { it.name == opened }.flatMap { i ->
        if (i.grow != null) grown(i)
        else listOf(Slot(i.name, i)) + i.dyn.orEmpty().flatMap { (choice, more) ->
            more.map { Slot("${i.name}.${it.name}", it, under = i.name to choice) }
        }
    }

    /** The input called [key]. ⚠ One name can have another list with another choice (the quality of an mp3 and of an opus): [said] tells what is chosen. */
    fun input(key: String, said: (String) -> String? = { null }): In? =
        slots.filter { it.key == key }.let { all -> if (all.size < 2) all.firstOrNull() else all.firstOrNull { chosen(it, said) } ?: all.first() }?.input

    private fun chosen(s: Slot, said: (String) -> String?): Boolean =
        s.under == null || (said(s.under.first)?.ifBlank { null } ?: input(s.under.first)?.default?.toString()) == s.under.second

    private fun chosen(s: Slot, params: Map<String, String>): Boolean = chosen(s, params::get)

    /** ⭐ What [s] stands on. A value that is left of another choice's list (`V0` of an mp3, now it is an opus) starts afresh, as in ComfyUI. */
    fun valueOf(s: Slot, params: Map<String, String>): String {
        val now = params[s.key]?.ifEmpty { null } ?: return startsOn(s.input)
        val left = s.under != null && ComfyCanvas.fixed(s.input)?.contains(now) == false &&
            slots.any { it !== s && it.key == s.key && ComfyCanvas.fixed(it.input)?.contains(now) == true }
        return if (left) startsOn(s.input) else now
    }

    /** ⭐ The settings [node] has with its choices as they are, in ComfyUI's order: what the panel lists. */
    fun settings(node: Node): List<Slot> = slots.filter { it.input.literal && chosen(it, node.params) && (!it.input.idle || told(node, it)) }.distinctBy { it.key }

    /** Whether [s] was wired or set to something else than it starts on: one the engine does not read ([In.idle]) is seen only then. */
    private fun told(node: Node, s: Slot): Boolean = s.key in node.inputs || node.params[s.key]?.ifBlank { null }?.let { v ->
        val first = startsOn(s.input)
        v != first && (v.toDoubleOrNull() == null || v.toDoubleOrNull() != first.toDoubleOrNull())
    } == true

    /** ⭐ The lists [node] has nothing chosen in yet. */
    fun empties(node: Node): List<Slot> = settings(node).filter { it.input.type == "COMBO" && node.params[it.key].isNullOrBlank() && !isPort(node, it.key) }

    private fun asPorts(node: Node): Set<String> = node.params[ComfyCanvas.AS_PORTS].orEmpty().split(',').filterTo(HashSet()) { it.isNotBlank() }
    fun isPort(node: Node, key: String): Boolean = key in node.inputs || key in asPorts(node)

    /** [key] shown as a port, or back as a setting. */
    fun withPort(node: Node, key: String, on: Boolean): String = (asPorts(node).let { if (on) it + key else it - key }).sorted().joinToString(",")

    override val inputs: List<Port> = slots.distinctBy { it.key }.map { Port(it.key, it.input.type) }

    override fun inputsFor(node: Node): List<Port> {
        val out = ArrayList<Port>()
        for ((group, all) in slots.filter { chosen(it, node.params) }.distinctBy { it.key }.groupBy { it.grown?.name ?: it.key }) {
            val g = all.first().grown?.grow
            if (g == null) {
                val s = all.first()
                if (!s.input.literal || s.input.port || isPort(node, group)) out += Port(s.key, s.input.type)
            } else {
                // ⭐ One free port after the last that is wired, as ComfyUI grows them.
                val last = all.indexOfLast { it.key in node.inputs }
                all.take(maxOf(g.min, last + 2)).forEach { out += Port(it.key, it.input.type) }
            }
        }
        return out
    }

    override val outputs: List<Port> = def.outputs.let { o ->
        // ⚠ A wire names its port: two outputs of one name would be one.
        o.mapIndexed { k, (type, name) -> Port(if (o.take(k).any { it.second == name }) "$name ${k + 1}" else name, type) }
    }

    // ---- settings ----------------------------------------------------------------------------------------------------------

    val seedInput: String? = def.inputs.firstOrNull { it.name == "seed" || it.name == "noise_seed" }?.name

    override val widgets: List<Widget> = buildList {
        if (opensVideo) add(Widget(ComfyCanvas.URI, "string", ""))
        if (opensPicture) { add(Widget(ComfyCanvas.URI, "string", "")); add(Widget(LoadImageNode.DRAWING, "string", "")); add(Widget(ComfyCanvas.MASK, "string", "")) }
        for (s in slots.filter { it.input.literal }.distinctBy { it.key }) {
            val i = s.input
            add(Widget(s.key, when (i.type) { "INT" -> "int"; "FLOAT" -> "float"; "BOOLEAN" -> "bool"; else -> "string" }, startsOn(i), i.min, i.max, hint = i.tip))
            if (s.key == seedInput) add(Widget(ComfyCanvas.CONTROL, "string", "randomize", options = ComfyCanvas.CONTROLS))
        }
        add(Widget(ComfyCanvas.AS_PORTS, "string", ""))
    }

    /** ComfyUI's default; for a list without one its first, where that is known without a phone. */
    private fun startsOn(i: In): String = written(i.default ?: if (i.type == "COMBO") ComfyCanvas.fixed(i)?.first() else null)

    /** ⚠ To the last digit: a default cut to two is another value, and looks like one somebody set. */
    private fun written(v: Any?): String = when (v) { null -> ""; is Double -> v.toBigDecimal().stripTrailingZeros().toPlainString(); else -> v.toString() }

    /** The long texts, shown in the node as they are written. */
    override val prose: List<String> = slots.filter { it.input.multiline && !it.input.idle }.map { it.key } + (if (def.cls == "PreviewAny") listOf(TEXT) else emptyList())

    /** ⭐ The other settings, a line each, as a node of ComfyUI shows them, by the names they are set with. */
    override fun rows(node: Node): List<Pair<String, String>> = settings(node)
        .filter { !it.input.multiline && !isPort(node, it.key) }
        .flatMap { s ->
            val row = s.key to valueOf(s, node.params).ifBlank { startsOn(s.input) }.ifBlank { "-" }.substringAfterLast('/')
            if (s.key == seedInput) listOf(row, ComfyCanvas.CONTROL to (node.params[ComfyCanvas.CONTROL] ?: "randomize")) else listOf(row)
        }

    override val defaultWidth: Float = when {
        slots.any { it.input.multiline } -> 260f
        // ⭐ Nothing but ports, a VAE Decode: narrow, as in ComfyUI, and the flow is drawn that much larger.
        !shows && !opens && prose.isEmpty() && slots.none { it.input.literal } && def.title.length <= 14 -> 180f
        else -> 240f
    }

    // ---- running ---------------------------------------------------------------------------------------------------------------

    /** This node in the API format. A list nothing was chosen in stays "" ([ComfyCanvas.choose]); [picture] is a Load Image's file. */
    private fun json(node: Node, params: Map<String, String>, picture: String?, link: (String) -> JSONArray?): JSONObject {
        val said = JSONObject()
        picture?.let { said.put(opened!!, it) }
        for (s in slots.filter { chosen(it, params) }) {
            val wire = if (s.key in node.inputs) link(s.key) else null
            if (wire != null) { said.put(s.key, wire); continue }
            if (!s.input.literal) continue
            val v = if (params[s.key].isNullOrEmpty()) "" else valueOf(s, params)
            if (v.isNotEmpty() || s.input.type == "STRING" || s.input.type == "COMBO") said.put(s.key, v)
        }
        return JSONObject().put("class_type", def.cls).put("inputs", said).put("_meta", JSONObject().put("title", node.id))
    }

    /** ⭐ [node] of [graph] as ComfyUI's API format writes it, to be read ([com.abrah.nightmare.canvas.ComfyApiForm]): numbers are numbers, a wire is `["node", output]`. */
    internal fun apiForm(node: Node, graph: Graph): JSONObject {
        val picture = if (!opens) null else node.params[ComfyCanvas.URI].orEmpty()
        val out = json(node, com.abrah.nightmare.applyDefaults(widgets, node), picture) { key ->
            node.inputs[key]?.let { s ->
                val slot = graph.byId[s.node]?.let { com.abrah.nightmare.NODE_TYPES[it.type] }?.outputs.orEmpty().indexOfFirst { it.name == s.port }
                JSONArray().put(s.node).put(maxOf(0, slot))
            }
        }
        val said = out.getJSONObject("inputs")
        for (s in slots) (said.opt(s.key) as? String)?.let { v ->
            when (s.input.type) {
                "INT" -> v.toBigIntegerOrNull()?.let { said.put(s.key, if (it.bitLength() < 64) it.toLong() else it) }
                "FLOAT" -> v.toDoubleOrNull()?.let { said.put(s.key, it) }
                "BOOLEAN" -> said.put(s.key, v == "true")
            }
        }
        if (opensPicture && !node.params[ComfyCanvas.MASK].isNullOrBlank()) out.getJSONObject("_meta").put("mask", "painted by the person")
        return out
    }

    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value = runPorts(ctx, node, inputs).values.first()

    override suspend fun runPorts(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Map<String, Value> {
        val nodes = LinkedHashMap<String, String>()
        val wires = inputs.mapValues { (port, v) ->
            when (v) {
                is Value.Comfy -> { nodes += v.nodes; JSONArray().put(v.node).put(v.slot) }
                is Value.Image -> {
                    val id = "${ComfyCanvas.PICTURE} ${v.id}"
                    nodes[id] = JSONObject().put("class_type", ComfyCanvas.PICTURE).put("inputs", JSONObject().put("ids", v.id)).toString()
                    JSONArray().put(id).put(0)
                }
                is Value.Video -> {
                    val cls = if (this.inputs.firstOrNull { it.name == port }?.type == "AUDIO") ComfyCanvas.FILM_SOUND else ComfyCanvas.FILM
                    val id = "${ComfyCanvas.PICTURE} $cls ${v.address()}"
                    nodes[id] = JSONObject().put("class_type", cls).put("inputs", JSONObject().put("file", v.path)).toString()
                    JSONArray().put(id).put(0)
                }
                else -> throw IllegalArgumentException("node \"${node.id}\": \"$port\" cannot take ${v.describe()}")
            }
        }
        val opened = if (opensPicture) open(ctx, node) else if (opensVideo) film(ctx, node) else null
        nodes[node.id] = json(node, node.params, opened?.first) { wires[it] }.toString()

        var seen: Value.Image? = opened?.second
        var also = emptyList<Value.Image>()
        var text: String? = null
        if (def.output) {
            val hand = ComfyCanvas.phone(ctx)
            val end = ComfyCanvas.play(ctx, hand, nodes, node.id)
            text = end.text
            // ⭐ A clip is the canvas's own kind of value from here on: it plays, and is kept, as every other.
            end.clip?.let { return mapOf(outputs.firstOrNull()?.name.orEmpty() to hand.shown(it)) }
            end.pictures.map(hand::keep).let { seen = it.firstOrNull(); also = it.drop(1) }
        }
        val shown = opened?.takeIf { opensPicture }?.let { ComfyCanvas.painted(node) }?.let { m -> overlaid(ctx, seen!!, m) }
        fun value(slot: Int, type: String) = Value.Comfy(nodes, node.id, slot, type, seen, also, text, shown)
        return if (outputs.isEmpty()) mapOf("" to value(0, "*")) else outputs.withIndex().associate { (k, p) -> p.name to value(k, p.type) }
    }

    /** The picked video, where it lies, and its first picture. */
    private suspend fun film(ctx: NodeCtx, node: Node): Pair<String, Value.Image> {
        if (node.params[ComfyCanvas.URI].isNullOrBlank()) throw IllegalArgumentException(ctx.text(R.string.comfy_no_video, "no video chosen: tap the node and pick one"))
        val v = com.abrah.nightmare.npu.LoadVideoNode.run(ctx, node, emptyMap()) as Value.Video
        return v.path to Value.Image(v.posterId, v.w, v.h)
    }

    /** The picked picture, put where the plan finds it, and as the canvas draws it. */
    private fun open(ctx: NodeCtx, node: Node): Pair<String, Value.Image> {
        val uri = node.params[ComfyCanvas.URI].orEmpty()
        if (uri.isBlank()) throw IllegalArgumentException(ctx.text(R.string.comfy_no_image, "no image chosen: tap the node and pick one"))
        val android = ctx.android ?: throw IllegalStateException("node \"${node.id}\": loading an image needs a platform context")
        var bytes = LoadImageNode.bytesOf(android, node.id, uri)
        val drawing = node.params[LoadImageNode.DRAWING].orEmpty()
        val picture = ctx.images.decode(bytes, LoadImageNode.MAX_EDGE) ?: throw IllegalArgumentException("node \"${node.id}\": not an image this device can decode")
        val drawn = LoadImageNode.withDrawing(picture, drawing)
        val mask = ComfyCanvas.painted(node)
        if (mask != null) bytes = erased(drawn, mask) else if (drawn !== picture) bytes = ImageStore.encodePng(drawn)
        val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(32)
        val dir = ComfyCanvas.inputs(android).dir("input")
        val file = File(dir, "$sum.img")
        if (file.isFile) file.setLastModified(System.currentTimeMillis())
        else {
            val half = File(dir, "$sum.part").apply { writeBytes(bytes) }
            if (!half.renameTo(file)) throw java.io.IOException("could not write ${file.name}")
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP)?.forEach { it.delete() }
        }
        return file.name to Value.Image(ctx.images.put(drawn), drawn.width, drawn.height)
    }

    /** ⭐ [picture] as its node draws it: the painted places in red, as the mask editor shows them. */
    private fun overlaid(ctx: NodeCtx, picture: Value.Image, mask: com.abrah.nightmare.MaskState): Value.Image? {
        val b = ctx.images.get(picture.id) ?: return null
        val k = minOf(1f, SHOWN / maxOf(b.width, b.height).toFloat())
        val small = android.graphics.Bitmap.createScaledBitmap(b, maxOf(1, Math.round(b.width * k)), maxOf(1, Math.round(b.height * k)), true)
        val out = small.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        val red = com.abrah.nightmare.MaskRaster.overlay(mask, out.width, out.height, com.abrah.nightmare.MaskRaster.OVERLAY_RGB)
        android.graphics.Canvas(out).drawBitmap(red, 0f, 0f, android.graphics.Paint().apply { alpha = com.abrah.nightmare.MaskRaster.OVERLAY_ALPHA })
        return Value.Image(ctx.images.put(out), out.width, out.height)
    }

    /** ⭐ [b] as a PNG with what [mask] marks transparent, and its colours under it still there. */
    private fun erased(b: android.graphics.Bitmap, mask: com.abrah.nightmare.MaskState): ByteArray {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        val m = com.abrah.nightmare.MaskRaster.rasterise(mask, w, h)
        val row = IntArray(w)
        for (y in 0 until h) {
            m.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) px[y * w + x].let { c -> px[y * w + x] = (c and 0xFFFFFF) or (minOf(c ushr 24, 255 - (row[x] and 0xFF)) shl 24) }
        }
        return Png.write(Pix(w, h, px, true))
    }

    companion object {
        const val CATEGORY = "comfy/"
        /** Where Preview as Text writes what it was given. */
        const val TEXT = "text"
        private const val GROW_MAX = 16
        private const val SHOWN = 1024
        private const val KEEP = 24
    }
}
