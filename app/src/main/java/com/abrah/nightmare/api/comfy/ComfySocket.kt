package com.abrah.nightmare.api.comfy

import org.json.JSONObject
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * ⭐ ComfyUI's `/ws`: every event of a run as it happens. Our own RFC 6455 server, as much of it as this needs: text and binary out,
 * ping, pong and close in, no extensions.
 *
 * ⚠ The token is asked for before the upgrade, as for any call ([com.abrah.nightmare.api.NightmareApi.authorized]). ⚠ A slow or dead
 * client never holds up a render: each has its own line of frames and its own thread, and one that does not keep up is let go.
 */
class ComfySockets(private val status: () -> JSONObject) {

    private inner class Client(val id: String, private val sock: Socket, private val out: OutputStream) {
        private val line = ArrayBlockingQueue<Pair<Int, ByteArray>>(LINE)
        @Volatile private var open = true

        fun send(opcode: Int, data: ByteArray) { if (open && !line.offer(opcode to data)) close() }

        fun writer() {
            try {
                while (open) {
                    val (op, data) = line.poll(PING_S, TimeUnit.SECONDS) ?: (PING to ByteArray(0))
                    out.write(frame(op, data))
                    out.flush()
                    if (op == CLOSE) break
                }
            } catch (e: Exception) {
                // It went away.
            } finally {
                close()
            }
        }

        fun close() { open = false; clients.remove(this); runCatching { sock.close() } }
    }

    private val clients = CopyOnWriteArrayList<Client>()
    val count: Int get() = clients.size

    /** The headers that accept [key], or null when this is no WebSocket request. */
    fun accept(headers: Map<String, String>): Map<String, String>? {
        val key = headers["sec-websocket-key"] ?: return null
        if (headers["upgrade"]?.contains("websocket", ignoreCase = true) != true) return null
        val hash = MessageDigest.getInstance("SHA-1").digest((key.trim() + GUID).toByteArray(Charsets.US_ASCII))
        return linkedMapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to Base64.getEncoder().encodeToString(hash))
    }

    /** Accepted, but not among [clients] yet: its thread is starting. */
    private val opening = AtomicInteger()

    /** A place for one more connection, which [serve] then fills; false when there is none. */
    fun reserve(): Boolean { if (clients.size + opening.incrementAndGet() <= MAX) return true; opening.decrementAndGet(); return false }

    /** The place goes back: the connection ended before [serve] had it. */
    fun release() { opening.decrementAndGet() }

    /** Serves one connection until it ends, in the place [reserve]d for it. [current]: what a client that was away missed, asked once it can be told the rest. */
    fun serve(input: InputStream, out: OutputStream, sock: Socket, clientId: String?, current: (String) -> JSONObject?) {
        val id = clientId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString().replace("-", "")
        // ⭐ The same client again: the old connection is a dead one.
        clients.filter { it.id == id }.forEach { it.close() }
        val c = Client(id, sock, out)
        clients += c
        opening.decrementAndGet()
        try {
            sock.soTimeout = 0
            sock.tcpNoDelay = true
            Thread(c::writer, "nm-comfy-ws").apply { isDaemon = true }.start()
            c.send(TEXT, message("status", JSONObject().put("status", status()).put("sid", id)))
            current(id)?.let { c.send(TEXT, message("executing", it)) }
            while (true) {
                val (op, data) = read(input)
                when (op) {
                    PING -> c.send(PONG, data)
                    CLOSE -> { c.send(CLOSE, data.copyOf(minOf(2, data.size))); return }
                    TEXT -> if (runCatching { JSONObject(String(data, Charsets.UTF_8)).optString("type") }.getOrNull() == "feature_flags") {
                        c.send(TEXT, message("feature_flags", FEATURES))
                    }
                }
            }
        } catch (e: Exception) {
            // It went away, or said something that is no frame.
        } finally {
            // The writer sends what is left (the close) and ends.
            Thread.sleep(50)
            c.close()
        }
    }

    /** ⭐ [event] to the client [to], or to every one when it is null. */
    fun send(event: String, data: JSONObject, to: String?) {
        if (clients.isEmpty()) return
        val m = message(event, data)
        for (c in clients) if (to == null || c.id == to) c.send(TEXT, m)
    }

    /** A finished PNG as ComfyUI sends one: event 1 (a picture), format 2 (PNG), then the file. */
    fun picture(png: ByteArray, to: String?) {
        val m = byteArrayOf(0, 0, 0, 1, 0, 0, 0, 2) + png
        for (c in clients) if (to == null || c.id == to) c.send(BINARY, m)
    }

    fun close() = clients.forEach { it.close() }

    private fun message(type: String, data: JSONObject) = JSONObject().put("type", type).put("data", data).toString().toByteArray(Charsets.UTF_8)

    companion object {
        private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val TEXT = 1
        private const val BINARY = 2
        private const val CLOSE = 8
        private const val PING = 9
        private const val PONG = 10
        const val MAX = 8
        private const val LINE = 256
        private const val PING_S = 25L
        /** ⚠ A client has nothing long to say here. */
        private const val READ_MAX = 1 shl 20

        val FEATURES: JSONObject get() = JSONObject().put("supports_preview_metadata", false).put("max_upload_size", com.abrah.nightmare.api.MiniHttp.MAX_BODY)

        /** ⚠ Pure: one whole frame, unmasked, as a server sends it. */
        fun frame(opcode: Int, data: ByteArray): ByteArray {
            val n = data.size
            val head = when {
                n < 126 -> byteArrayOf(0, n.toByte())
                n < 65536 -> byteArrayOf(0, 126, (n shr 8).toByte(), n.toByte())
                else -> byteArrayOf(0, 127, 0, 0, 0, 0, (n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
            }
            head[0] = (0x80 or opcode).toByte()
            return head + data
        }

        /** One whole message: its parts put together, a control frame between them given at once. */
        internal fun read(input: InputStream): Pair<Int, ByteArray> {
            fun byte(): Int = input.read().also { if (it < 0) throw EOFException() }
            fun bytes(n: Int): ByteArray { val b = ByteArray(n); var got = 0; while (got < n) { val k = input.read(b, got, n - got); if (k < 0) throw EOFException(); got += k }; return b }
            var op = 0
            val whole = java.io.ByteArrayOutputStream()
            while (true) {
                val a = byte()
                val b = byte()
                var n = (b and 0x7F).toLong()
                if (n == 126L) n = (byte().toLong() shl 8) or byte().toLong()
                else if (n == 127L) { n = 0; repeat(8) { n = (n shl 8) or byte().toLong() } }
                if (n < 0 || whole.size() + n > READ_MAX) throw EOFException("frame too long")
                val mask = if (b and 0x80 != 0) bytes(4) else null
                val data = bytes(n.toInt())
                if (mask != null) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                val code = a and 0x0F
                if (code >= 8) return code to data
                if (code != 0) op = code
                whole.write(data)
                if (a and 0x80 != 0) return op to whole.toByteArray()
            }
        }
    }
}
