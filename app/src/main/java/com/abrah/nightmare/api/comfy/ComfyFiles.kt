package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.api.ApiError
import java.io.File
import java.util.Locale

/**
 * ⭐ ComfyUI's three folders, in the app's own storage: `input` (what is uploaded), `output` (what SaveImage keeps) and `temp` (previews,
 * emptied at each start). ⚠ A name comes from the caller: [safe] lets none of them out of its folder.
 */
class ComfyFiles(private val root: File) {
    data class Entry(val filename: String, val subfolder: String, val type: String)

    init { File(root, "temp").deleteRecursively() }

    fun dir(type: String): File = File(root, type.takeIf { it in TYPES } ?: throw ApiError(400, "type is input, output or temp, not \"$type\"")).apply { mkdirs() }

    /** ⚠ [path] inside [base], or a refusal: no `..`, no absolute path, no link out. */
    private fun safe(base: File, path: String): File {
        val clean = path.replace('\\', '/')
        if (clean.startsWith("/") || clean.split('/').any { it == ".." || it.any { c -> c.code < 32 } }) throw ApiError(400, "bad file name: $path")
        val f = File(base, clean)
        if (!(f.canonicalPath + File.separator).startsWith(base.canonicalPath + File.separator)) throw ApiError(403, "bad file name: $path")
        return f
    }

    fun file(name: String, subfolder: String, type: String): File = safe(dir(type), if (subfolder.isBlank()) name else "$subfolder/$name")

    /** A name as LoadImage writes it: `a.png`, `folder/a.png`, `a.png [output]`. Null when there is no such file. */
    fun find(name: String, type: String = "input"): File? {
        val m = Regex("""^(.*?)\s*\[(input|output|temp)]$""").find(name.trim())
        val f = runCatching { safe(dir(m?.groupValues?.get(2) ?: type), m?.groupValues?.get(1) ?: name.trim()) }.getOrNull()
        return f?.takeIf { it.isFile }
    }

    fun list(type: String): List<String> {
        val base = dir(type)
        return base.walkTopDown().maxDepth(4).filter { it.isFile }.map { it.relativeTo(base).path.replace(File.separatorChar, '/') }.sorted().toList()
    }

    /** ⭐ An upload: the same bytes under the same name are one file, others get ` (1)`, unless [overwrite]. */
    fun upload(bytes: ByteArray, name: String, subfolder: String, type: String, overwrite: Boolean): Entry {
        val plain = name.replace('\\', '/').substringAfterLast('/').trim().ifEmpty { throw ApiError(400, "the picture has no file name") }
        var f = file(plain, subfolder, type)
        if (!overwrite) {
            var i = 1
            while (f.exists() && !(f.length() == bytes.size.toLong() && f.readBytes().contentEquals(bytes))) {
                f = file("${plain.substringBeforeLast('.')} (${i++})" + (if ('.' in plain) "." + plain.substringAfterLast('.') else ""), subfolder, type)
            }
        }
        f.parentFile!!.mkdirs()
        if (overwrite || !f.exists()) f.writeBytes(bytes) else f.setLastModified(System.currentTimeMillis())
        prune(type, KEEP_INPUT)
        return Entry(f.name, subfolder.replace('\\', '/').trim('/'), type)
    }

    /**
     * ⭐ The next free name for [prefix], as ComfyUI counts them: `ComfyUI_00001_.png`, one more than the highest there is. The prefix may
     * name a folder and hold `%width%`, `%height%`, `%year%`, `%month%`, `%day%`, `%hour%`, `%minute%`, `%second%`, `%batch_num%`.
     */
    @Synchronized
    fun save(type: String, prefix: String, ext: String, w: Int, h: Int, batch: Int, now: java.util.Calendar = java.util.Calendar.getInstance(), bytes: () -> ByteArray): Entry {
        fun two(field: Int, add: Int = 0) = String.format(Locale.ROOT, "%02d", now.get(field) + add)
        val said = prefix.replace("%width%", "$w").replace("%height%", "$h").replace("%batch_num%", "$batch")
            .replace("%year%", now.get(java.util.Calendar.YEAR).toString()).replace("%month%", two(java.util.Calendar.MONTH, 1)).replace("%day%", two(java.util.Calendar.DAY_OF_MONTH))
            .replace("%hour%", two(java.util.Calendar.HOUR_OF_DAY)).replace("%minute%", two(java.util.Calendar.MINUTE)).replace("%second%", two(java.util.Calendar.SECOND))
            .replace('\\', '/').trim('/').replace(Regex("[\\x00-\\x1f:*?\"<>|]"), "_").ifEmpty { "ComfyUI" }
        val sub = said.substringBeforeLast('/', "")
        val stem = said.substringAfterLast('/')
        val base = safe(dir(type), sub.ifEmpty { "." }).apply { mkdirs() }
        val count = base.list().orEmpty().mapNotNull { n -> n.takeIf { it.startsWith(stem + "_") }?.substring(stem.length + 1)?.substringBefore('_')?.substringBefore('.')?.toIntOrNull() }.maxOrNull() ?: 0
        val f = File(base, "${stem}_${String.format(Locale.ROOT, "%05d", count + 1)}_.$ext")
        f.writeBytes(bytes())
        prune(type, if (type == "temp") KEEP_TEMP else KEEP_OUTPUT)
        return Entry(f.name, sub, type)
    }

    /** ⚠ The phone's storage is not a server's: past [keep] files the oldest go. */
    private fun prune(type: String, keep: Int) {
        val all = dir(type).walkTopDown().filter { it.isFile }.toList()
        if (all.size > keep) all.sortedByDescending { it.lastModified() }.drop(keep).forEach { it.delete() }
    }

    companion object {
        val TYPES = setOf("input", "output", "temp")
        const val KEEP_INPUT = 200
        const val KEEP_OUTPUT = 500
        const val KEEP_TEMP = 100
    }
}
