package com.abrah.nightmare.canvas

import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.ComfyNodes
import com.abrah.nightmare.api.comfy.FakePhone
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** ⭐⭐ Workflows as ComfyUI's page saves them, on the canvas ([ComfyWebForm], [ComfyImport]). */
@RunWith(RobolectricTestRunner::class)
class ComfyImportTest {
    private companion object {
        val SWITCHED = setOf("image_fibo2_edit_turbo_pe.15.switch", "image_krea2_turbo_t2i.30:21.switch", "image_moss_image_t2i.18:16.switch")
    }

    private fun res(name: String) = JSONObject(javaClass.getResource("/comfy-templates/$name.json")!!.readText())

    private fun same(a: Any?, b: Any?): Boolean = when {
        a is JSONArray && b is JSONArray -> a.length() == b.length() && (0 until a.length()).all { same(a.get(it), b.get(it)) }
        a is Number && b is Number -> a.toDouble() == b.toDouble()
        else -> "$a" == "$b"
    }

    /** Eleven official templates, each in both formats: every node, wire and value comes to the same. */
    @Test fun theOfficialTemplatesComeToTheirApiFormat() {
        val wrong = ArrayList<String>()
        for (name in listOf(
            "flux_dev_checkpoint_example", "flux_dev_full_text_to_image", "flux_fill_outpaint_example", "image_fibo2_edit_turbo_pe", "image_flux2_klein_image_edit_4b_distilled",
            "audio_ace_music_flash", "image_krea2_turbo_t2i", "image_moss_image_t2i", "image_qwen_image_2_1_image_edit", "image_sdxl_simple", "image_z_image_turbo",
        )) {
            val want = res(name)
            val got = ComfyWebForm.read(res("web/$name")).nodes
            for (id in want.keys()) {
                val w = want.getJSONObject(id)
                val g = got.optJSONObject(id) ?: run { wrong += "$name #$id ${w.optString("class_type")} is not there"; null } ?: continue
                if (g.getString("class_type") != w.getString("class_type")) wrong += "$name #$id is ${g.getString("class_type")}"
                val wi = w.getJSONObject("inputs")
                val gi = g.getJSONObject("inputs")
                // ⚠ The switch of a prompt enhancer was turned off by hand in three of the API files, and a node there is none of here names no settings.
                for (k in wi.keys()) if (ComfyImport.typeOf(w.getString("class_type")) != null && "$name.$id.$k" !in SWITCHED && !same(wi.get(k), gi.opt(k))) wrong += "$name #$id ${w.getString("class_type")}.$k: ${"${wi.opt(k)}".take(60)} came as ${"${gi.opt(k)}".take(60)}"
            }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // ---- small ones, written by hand ---------------------------------------------------------------------------------------

    private fun node(id: Int, type: String, ins: String = "", outs: String = "", values: String = "[]", more: String = ""): String {
        fun ports(s: String, link: Boolean) = s.split(' ').filter { it.isNotEmpty() }.joinToString(",") { p ->
            val (name, kind, at) = (p.split('/') + "").let { Triple(it[0], it[1], it.getOrElse(2) { "" }) }
            """{"name":"$name","type":"$kind"${if (link) ""","link":${at.ifEmpty { "null" }}""" else ""}}"""
        }
        return """{"id":$id,"type":"$type","mode":0,"inputs":[${ports(ins, true)}],"outputs":[${ports(outs, false)}],"widgets_values":$values$more}"""
    }

    /** [links]: "id from output to input". */
    private fun web(links: String, vararg nodes: String) = JSONObject(
        """{"last_node_id":99,"version":0.4,"nodes":[${nodes.joinToString(",")}],"links":[${links.split(';').filter { it.isNotBlank() }.joinToString(",") { l -> l.trim().split(' ').let { "[${it.joinToString(",")},\"X\"]" } }}]}""",
    )

    private val off = ""","mode":4"""
    private fun loaders(unet: String = "z_image_turbo_bf16.safetensors") = arrayOf(
        node(1, "UNETLoader", "", "MODEL/MODEL", """["$unet","default"]"""), node(2, "CLIPLoader", "", "CLIP/CLIP", """["qwen_3_4b.safetensors","lumina2","default"]"""),
        node(3, "VAELoader", "", "VAE/VAE", """["ae.safetensors"]"""),
    )
    private val end = arrayOf(
        node(8, "VAEDecode", "samples/LATENT/80 vae/VAE/81", "IMAGE/IMAGE"), node(9, "SaveImage", "images/IMAGE/90", "", """["fox"]"""),
    )
    private fun sampler(values: String = """[12,"fixed",9,1,"euler","simple",1]""") =
        node(7, "KSampler", "model/MODEL/70 positive/CONDITIONING/71 negative/CONDITIONING/72 latent_image/LATENT/73", "LATENT/LATENT", values)
    private fun read(o: JSONObject, phone: FakePhone = FakePhone.full()) = ComfyImport.read(o, phone)
    /** No node lies on another. */
    private fun apart(what: String, r: ComfyImport.Read) {
        val b = layout(r.workflow, NODE_TYPES).sortedBy { it.topLeft.x }
        for (i in b.indices) for (j in i + 1 until b.size) {
            val (p, q) = b[i] to b[j]
            if (q.topLeft.x >= p.topLeft.x + p.width) break
            assertTrue("$what: ${p.id} and ${q.id}", p.topLeft.y + p.height <= q.topLeft.y || q.topLeft.y + q.height <= p.topLeft.y)
        }
    }

    private fun ComfyImport.Read.at(type: String) = workflow.graph.nodes.first { it.type == ComfyCanvas.PREFIX + type }

    /** Reroute, Primitive, Set / Get, a bypassed LoRA and a muted branch: all of it is wires, and none of it a node here. */
    @Test fun whatOnlyThePageKnowsIsWorkedOut() {
        val r = read(web(
            "10 1 0 20 0; 11 20 0 21 0; 12 21 0 22 0; 70 22 0 7 0; 20 2 0 4 0; 21 2 0 5 0; 71 4 0 7 1; 72 5 0 7 2; 73 6 0 7 3; 80 7 0 8 0; 30 3 0 23 0; 81 24 0 8 1; 90 8 0 9 0; 40 25 0 7 4; 91 8 0 26 0",
            *loaders(), node(4, "CLIPTextEncode", "clip/CLIP/20", "CONDITIONING/CONDITIONING", """["a red fox"]"""), node(5, "CLIPTextEncode", "clip/CLIP/21", "CONDITIONING/CONDITIONING", """[""]"""),
            node(6, "EmptySD3LatentImage", "", "LATENT/LATENT", "[768,512,1]"),
            node(20, "Reroute", "/*/10", "/*"), node(21, "LoraLoaderModelOnly", "model/MODEL/11", "MODEL/MODEL", """["x.safetensors",1]""", off).replaceFirst(""""mode":0,""", ""), node(22, "Reroute", "/*/12", "/*"),
            node(23, "SetNode", "VAE/VAE/30", "*/*", """["vae"]"""), node(24, "GetNode", "", "VAE/VAE", """["vae"]"""), node(25, "PrimitiveNode", "", "INT/INT", """[4,"fixed"]"""),
            node(26, "PreviewImage", "images/IMAGE/91", "", "[]", ""","mode":2""").replaceFirst(""""mode":0,""", ""), node(27, "Note", "", "", """["read me"]"""),
            node(7, "KSampler", "model/MODEL/70 positive/CONDITIONING/71 negative/CONDITIONING/72 latent_image/LATENT/73 steps/INT/40", "LATENT/LATENT", """[12,"fixed",9,1,"euler","simple",1]"""), *end,
        ))
        assertEquals(9, r.workflow.graph.nodes.size)
        val k = r.at("KSampler")
        assertEquals("Load Diffusion Model:MODEL", k.inputs["model"].toString())
        assertEquals(listOf("4", "12", "fixed", "1", "simple"), listOf("steps", "seed", "control_after_generate", "cfg", "scheduler").map { k.params[it] })
        assertEquals("Load VAE:VAE", r.at("VAEDecode").inputs["vae"].toString())
        assertEquals("a red fox", r.workflow.graph.byId["Positive"]!!.params["text"])
        assertEquals("z_image_turbo", r.at("UNETLoader").params["unet_name"])
        assertEquals(ComfyImport.Report(off = listOf("LoraLoaderModelOnly", "PreviewImage"), notes = 1), r.report)
    }

    /** ⭐ As in ComfyUI: a node there is none of stays on the canvas with its wires, a missing file keeps its name, and both are listed. */
    @Test fun whatIsNotHereStaysAndIsListed() {
        val o = web(
            "10 1 0 20 0; 70 20 1 7 0; 71 21 0 7 1; 73 6 0 7 3; 80 7 0 8 0; 81 3 0 8 1; 90 8 0 9 0; 92 30 0 31 0",
            *loaders("somebodys_mix.safetensors"), node(20, "IPAdapterAdvanced", "model/MODEL/10 weight/FLOAT", "tokens/X MODEL/MODEL", "[1]"), node(21, "Magic: Prompt", "", "out/CONDITIONING"),
            node(6, "EmptyLatentImage", "", "LATENT/LATENT", "[512,512,1]"), sampler("""[12,"fixed",9,1,"dpm_2","simple",1]"""), node(30, "LoadImage", "", "IMAGE/IMAGE MASK/MASK", """["cat.png","image"]"""),
            node(31, "PreviewImage", "images/IMAGE/92"), node(32, "LoadImage", "", "IMAGE/IMAGE MASK/MASK", """["nobody_looks.png","image"]"""), *end,
        )
        val r = read(o)
        assertEquals(listOf("IPAdapterAdvanced", "Magic: Prompt"), r.report.nodes)
        assertEquals(listOf("somebodys_mix.safetensors"), r.report.files)
        assertEquals(listOf(ComfyImport.At("KSampler", "comfy.KSampler", "sampler_name", "dpm_2")), r.report.settings)
        assertEquals(listOf("Load Image"), r.report.pictures.map { it.node })
        assertEquals("somebodys_mix.safetensors", r.at("UNETLoader").params["unet_name"])
        apart("the flow", r)
        val lost = r.at("IPAdapterAdvanced")
        assertEquals("Load Diffusion Model:MODEL", lost.inputs["model"].toString())
        assertEquals("IPAdapterAdvanced:MODEL", r.at("KSampler").inputs["model"].toString())
        val box = layout(r.workflow, NODE_TYPES).first { it.id == lost.id }
        assertEquals(listOf("model") to listOf("MODEL"), box.inputs.map { it.name } to box.outputs.map { it.name })
        assertEquals(r.workflow.graph, workflowFromJson(r.workflow.toJson(NODE_TYPES)).workflow.graph)
        // The person picks a model that is here: the text encoder and VAE of the other computer make way for its own.
        val phone = FakePhone("krea2_turbo")
        val alone = read(o, phone)
        assertEquals(setOf("Load CLIP", "Load VAE"), ComfyLists.followed(phone, alone.workflow.graph.nodes, "somebodys_mix.safetensors", "krea2_turbo").keys)
    }

    /** ⭐ The API format too, and the loaders of the GGUF pack, which are ComfyUI's own by another name. */
    @Test fun theApiFormatOpensAndGgufLoadersAreTheUsualOnes() {
        val o = JSONObject(
            """{"prompt":{"1":{"class_type":"UnetLoaderGGUF","inputs":{"unet_name":"z_image_turbo-Q8_0.gguf"}},"2":{"class_type":"CLIPTextEncode","inputs":{"text":"a lake","clip":["3",0]},"_meta":{"title":"What to draw"}},
            "3":{"class_type":"CLIPLoaderGGUF","inputs":{"clip_name":"Qwen3-4B-Q8_0.gguf","type":"lumina2"}}}}""",
        )
        assertTrue(ComfyImport.isComfy(o))
        val r = read(o)
        assertEquals(listOf("comfy.UNETLoader", "comfy.CLIPTextEncode", "comfy.CLIPLoader"), r.workflow.graph.nodes.map { it.type })
        assertEquals("z_image_turbo", r.at("UNETLoader").params["unet_name"])
        assertEquals("What to draw", r.at("CLIPTextEncode").id)
        assertTrue(r.report.endless && r.report.nodes.isEmpty())
        assertTrue(!ComfyImport.isComfy(JSONObject(comfyPartsWorkflow().toJson(NODE_TYPES))))
    }

    /** ⭐ Through the page's own import: a file, and a picture ComfyUI saved. */
    @Test fun aFileAndAPictureAreImported() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val flow = res("web/image_z_image_turbo").toString()
        val blank = com.abrah.nightmare.api.comfy.Png.write(com.abrah.nightmare.api.comfy.Pix(8, 8, IntArray(64), false))
        val png = com.abrah.nightmare.api.comfy.PngText.add(blank, mapOf("workflow" to flow, "prompt" to "{}"))
        for ((name, bytes) in listOf("lake.json" to flow.toByteArray(), "ComfyUI_00001_.png" to png)) {
            val uri = android.net.Uri.parse("content://picked/$name")
            org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { bytes.inputStream() }
            val vm = com.abrah.nightmare.HarnessViewModel(app)
            try {
                vm.importWorkflow(uri)
                val until = System.nanoTime() + 20_000_000_000
                while (vm.currentWorkflowName == null && vm.workflowError == null && System.nanoTime() < until) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }
                assertEquals(null, vm.workflowError)
                val g = vm.canvas.workflow.graph
                assertTrue("$name: ${g.nodes.map { it.type }}", g.nodes.any { it.type == "comfy.KSampler" } && g.nodes.any { it.type == "comfy.SaveImage" })
                // Nothing is installed here: the three files are what there is to say.
                assertEquals(listOf("qwen_3_4b.safetensors", "ae.safetensors", "z_image_turbo_bf16.safetensors").sorted(), vm.importReport!!.files.sorted())
            } finally { vm.viewModelScope.cancel() }
        }
    }

    /** ⚠ For a look over the whole package of templates: `COMFY_FLOWS=<folder>`. */
    @Test fun aFolderOfWorkflowsOpens() {
        val dir = System.getenv("COMFY_FLOWS")
        assumeTrue(dir != null)
        val phone = FakePhone.full()
        val failed = ArrayList<String>()
        val say = StringBuilder()
        val settings = HashMap<String, Int>()
        val order = HashMap<String, Int>()
        val outs = HashMap<String, Int>()
        val unread = HashMap<String, Int>()
        var whole = 0
        var spare = 0
        var turned = 0
        for (f in File(dir!!).listFiles()!!.filter { it.extension == "json" }.sorted()) {
            val o = JSONObject(f.readText())
            val r = try { ComfyImport.read(o, phone) } catch (e: Throwable) { failed += "${f.name}: $e ${e.stackTrace.filter { "abrah" in it.className }.take(4)}"; continue }
            assertTrue(f.name, ComfyImport.isComfy(o))
            apart(f.name, r)
            val back = workflowFromJson(r.workflow.toJson(NODE_TYPES)).workflow
            assertEquals(f.name, r.workflow.graph, back.graph)
            if (r.report.nodes.isEmpty()) { whole++; if (r.report.spare.isNotEmpty()) spare++ } else if (r.report.around != null) turned++
            r.report.settings.forEach { s -> settings.merge("${s.type}.${s.key}: ${s.value}".take(90), 1, Int::plus) }
            // The order of a node's settings here against the files that say what each value is.
            val sheets = listOf(o) + (o.optJSONObject("definitions")?.optJSONArray("subgraphs")?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty())
            for (s in sheets) for (k in 0 until s.getJSONArray("nodes").length()) {
                val n = s.getJSONArray("nodes").getJSONObject(k)
                val t = ComfyCanvas.of(ComfyCanvas.PREFIX + n.optString("type")) ?: continue
                val ins = n.optJSONArray("inputs")?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty()
                ins.forEach { i ->
                    val name = i.getString("name")
                    if (t.slots.none { it.key == name } && name != t.opened) unread.merge("${t.def.cls}.$name" + (if (i.isNull("link")) "" else " WIRED"), 1, Int::plus)
                }
                n.optJSONArray("outputs")?.let { a -> List(a.length()) { a.getJSONObject(it).optString("type") } }?.let { have ->
                    if (have != t.def.outputs.map { it.first }) outs.merge("${t.def.cls}: $have, here ${t.def.outputs.map { it.first }}", 1, Int::plus)
                }
                val v = n.optJSONArray("widgets_values") ?: continue
                val names = ins.filter { it.has("widget") }.map { it.getString("name") }
                val seeds = names.count { it == "seed" || it == "noise_seed" }
                if (names.isEmpty() || names.size + seeds != v.length()) continue
                val mine = t.settings(com.abrah.nightmare.Node("x", t.name, names.zip(List(v.length()) { v.get(it).toString() }).toMap())).map { it.key } + listOfNotNull(t.opened)
                if (names.filter { it in mine } != (listOfNotNull(t.opened) + mine).distinct().filter { it in names } || mine.any { it !in names }) order.merge("${t.def.cls}: file $names, here $mine", 1, Int::plus)
            }
        }
        fun top(m: Map<String, Int>) = m.entries.sortedByDescending { it.value }.take(60).joinToString("\n") { "  ${it.value}  ${it.key}" }
        say.append("whole: $whole, $spare of them with a node they do not use; with one switch turned: $turned more\nfailed: ${failed.size}\n${failed.joinToString("\n")}\nsettings:\n${top(settings)}\norder:\n${top(order)}\noutputs:\n${top(outs)}\nunread:\n${top(unread)}\n")
        File(dir, "report.txt").writeText(say.toString())
        assertEquals(emptyList<String>(), failed)
    }
}
