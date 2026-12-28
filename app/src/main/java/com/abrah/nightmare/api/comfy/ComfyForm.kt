package com.abrah.nightmare.api.comfy

/** ⭐ A `multipart/form-data` body, as an upload comes. ⚠ Pure. */
internal class ComfyForm(val fields: Map<String, String>, val files: Map<String, File>) {
    class File(val name: String, val bytes: ByteArray)

    companion object {
        fun parse(contentType: String?, body: ByteArray): ComfyForm? {
            val boundary = Regex("""boundary=(?:"([^"]+)"|([^;\s]+))""", RegexOption.IGNORE_CASE).find(contentType.orEmpty())
                ?.takeIf { contentType!!.startsWith("multipart/form-data", ignoreCase = true) }
                ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } } ?: return null
            val mark = "--$boundary".toByteArray(Charsets.UTF_8)
            val fields = LinkedHashMap<String, String>()
            val files = LinkedHashMap<String, File>()
            var at = find(body, mark, 0)
            while (at >= 0) {
                var from = at + mark.size
                if (from + 1 < body.size && body[from] == '-'.code.toByte() && body[from + 1] == '-'.code.toByte()) break
                from = (find(body, CRLF, from).takeIf { it >= 0 } ?: break) + 2
                val head = find(body, CRLF + CRLF, from).takeIf { it >= 0 } ?: break
                val next = find(body, CRLF + mark, head + 2).takeIf { it >= 0 } ?: break
                val headers = String(body, from, head - from, Charsets.UTF_8)
                val say = headers.lines().firstOrNull { it.startsWith("Content-Disposition", ignoreCase = true) }.orEmpty()
                fun value(key: String) = Regex("""[;\s]$key="((?:[^"\\]|\\.)*)"""", RegexOption.IGNORE_CASE).find(say)?.groupValues?.get(1)?.replace("\\\"", "\"")
                    ?: Regex("""[;\s]$key=([^;"\s]+)""", RegexOption.IGNORE_CASE).find(say)?.groupValues?.get(1)
                val name = value("name")
                val file = Regex("""filename\*=UTF-8''([^;\s]+)""", RegexOption.IGNORE_CASE).find(say)?.groupValues?.get(1)?.let { runCatching { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrNull() } ?: value("filename")
                val data = body.copyOfRange(minOf(head + 4, next), next)
                if (name != null) { if (file != null) files[name] = File(file, data) else fields[name] = String(data, Charsets.UTF_8) }
                at = next + 2
            }
            return ComfyForm(fields, files)
        }

        private val CRLF = byteArrayOf(13, 10)

        private fun find(a: ByteArray, what: ByteArray, from: Int): Int {
            var i = from
            while (i <= a.size - what.size) {
                var k = 0
                while (k < what.size && a[i + k] == what[k]) k++
                if (k == what.size) return i
                i++
            }
            return -1
        }
    }
}
