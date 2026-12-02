package com.reniyas.justonemore

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal object RealtimeWire {
    private val rng = SecureRandom()

    fun buildJoinMessage(ref: String, accessToken: String): String {
        val changes = JSONArray().apply {
            put(JSONObject().put("event", "*").put("schema", "public").put("table", "group_members"))
            put(JSONObject().put("event", "*").put("schema", "public").put("table", "daily_stats"))
        }
        val config = JSONObject()
            .put("broadcast", JSONObject().put("self", false))
            .put("presence", JSONObject().put("key", ""))
            .put("postgres_changes", changes)
        val payload = JSONObject()
            .put("config", config)
            .put("access_token", accessToken)
        return JSONObject()
            .put("topic", "realtime:groups-live")
            .put("event", "phx_join")
            .put("payload", payload)
            .put("ref", ref)
            .toString()
    }

    fun buildHeartbeatMessage(ref: String): String =
        JSONObject()
            .put("topic", "phoenix")
            .put("event", "heartbeat")
            .put("payload", JSONObject())
            .put("ref", ref)
            .toString()

    fun isDataChangeEvent(rawJson: String): Boolean {
        return try {
            val obj = JSONObject(rawJson)
            val event = obj.optString("event")
            if (event == "postgres_changes") return true
            if (event == "system") return false
            val type = obj.optJSONObject("payload")?.optJSONObject("data")?.optString("type").orEmpty()
            type == "INSERT" || type == "UPDATE" || type == "DELETE"
        } catch (_: JSONException) {
            false
        }
    }

    fun encodeClientFrame(opcode: Int, payload: ByteArray, maskKey: ByteArray? = null): ByteArray {
        val key = maskKey ?: ByteArray(4).also(rng::nextBytes)
        val out = ByteArrayOutputStream(payload.size + 14)
        out.write(0x80 or (opcode and 0x0F))
        val len = payload.size
        when {
            len <= 125 -> out.write(0x80 or len)
            len <= 65535 -> {
                out.write(0x80 or 126)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x80 or 127)
                val longLen = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    out.write(((longLen ushr shift) and 0xFFL).toInt())
                }
            }
        }
        out.write(key)
        for (i in payload.indices) {
            out.write((payload[i].toInt() xor key[i and 3].toInt()) and 0xFF)
        }
        return out.toByteArray()
    }

    fun readFrame(input: InputStream): Triple<Boolean, Int, ByteArray>? {
        val b0 = input.read()
        if (b0 < 0) return null
        val b1 = input.read()
        if (b1 < 0) throw EOFException("Truncated WebSocket frame")
        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var length = (b1 and 0x7F).toLong()
        if (length == 126L) {
            val hi = input.read()
            val lo = input.read()
            if (hi < 0 || lo < 0) throw EOFException("Truncated 16-bit frame length")
            length = ((hi shl 8) or lo).toLong()
        } else if (length == 127L) {
            var acc = 0L
            repeat(8) {
                val next = input.read()
                if (next < 0) throw EOFException("Truncated 64-bit frame length")
                acc = (acc shl 8) or next.toLong()
            }
            length = acc
        }
        if (length < 0L || length > 2_000_000L) throw IOException("Oversized frame: $length")
        val mask = if (masked) readExact(input, 4) else null
        val payload = readExact(input, length.toInt())
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
            }
        }
        return Triple(fin, opcode, payload)
    }

    private fun readExact(input: InputStream, size: Int): ByteArray {
        val buf = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = input.read(buf, offset, size - offset)
            if (count < 0) throw EOFException("Unexpected end of stream")
            offset += count
        }
        return buf
    }
}

/**
 * Lightweight Supabase Realtime WebSocket listener for instant leaderboard and join updates.
 * Automatically reconnects while active and delivers events on the main thread.
 */
internal class SupabaseRealtime(
    private val context: Context,
    private val onStateChange: (connected: Boolean) -> Unit,
    private val onChange: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val active = AtomicBoolean(false)
    private val refs = AtomicInteger(1)
    private var scheduler: ScheduledExecutorService? = null
    private var heartbeatTask: ScheduledFuture<*>? = null
    private var worker: Thread? = null
    @Volatile
    private var socket: SSLSocket? = null
    @Volatile
    private var output: OutputStream? = null

    fun start() {
        if (!active.compareAndSet(false, true)) return
        if (!GroupSync.isConfigured(context)) {
            active.set(false)
            return
        }
        scheduler = Executors.newSingleThreadScheduledExecutor()
        worker = Thread(::runLoop, "supabase-realtime").apply { start() }
    }

    fun stop() {
        if (!active.compareAndSet(true, false)) return
        heartbeatTask?.cancel(true)
        heartbeatTask = null
        scheduler?.shutdownNow()
        scheduler = null
        val out = output
        if (out != null) {
            Thread {
                try {
                    synchronized(out) {
                        out.write(RealtimeWire.encodeClientFrame(0x8, ByteArray(0)))
                        out.flush()
                    }
                } catch (_: IOException) {
                } finally {
                    closeSocket()
                }
            }.start()
        } else {
            closeSocket()
        }
        worker?.interrupt()
        worker = null
    }

    private fun runLoop() {
        var backoffMs = 1_500L
        while (active.get()) {
            try {
                connectAndListen()
                backoffMs = 1_500L
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
                notifyState(false)
            } finally {
                heartbeatTask?.cancel(false)
                heartbeatTask = null
                closeSocket()
            }
            if (!active.get()) break
            try {
                Thread.sleep(backoffMs + (0L..450L).random())
            } catch (_: InterruptedException) {
                break
            }
            backoffMs = (backoffMs * 2L).coerceAtMost(20_000L)
        }
        notifyState(false)
    }

    private fun connectAndListen() {
        val baseUrl = GroupSync.supabaseUrl(context)
        val apiKey = GroupSync.supabaseAnonKey(context)
        val token = GroupSync.validAccessToken(context) ?: return
        val parsedUrl = URL(baseUrl)
        val host = parsedUrl.host
        val port = if (parsedUrl.port > 0) parsedUrl.port else 443

        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val ssl = (factory.createSocket(host, port) as SSLSocket).apply {
            soTimeout = 70_000
            startHandshake()
        }
        socket = ssl

        val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
        val path = "/realtime/v1/websocket?apikey=$apiKey&vsn=1.0.0"
        val out = ssl.outputStream
        output = out
        val headers = buildString {
            append("GET ").append(path).append(" HTTP/1.1\r\n")
            append("Host: ").append(host).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("Origin: https://").append(host).append("\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.US_ASCII))
        out.flush()

        val input = BufferedInputStream(ssl.inputStream)
        val statusLine = readHttpHeader(input)
        if (!statusLine.contains("101")) {
            throw IOException("Realtime upgrade rejected: $statusLine")
        }

        val joinMsg = RealtimeWire.buildJoinMessage(refs.getAndIncrement().toString(), token)
        sendText(out, joinMsg)
        notifyState(true)

        heartbeatTask?.cancel(false)
        heartbeatTask = scheduler?.scheduleWithFixedDelay({
            val currentOut = output ?: return@scheduleWithFixedDelay
            try {
                sendText(currentOut, RealtimeWire.buildHeartbeatMessage(refs.getAndIncrement().toString()))
            } catch (_: IOException) {
                closeSocket()
            }
        }, 25L, 25L, TimeUnit.SECONDS)

        val textBuffer = ByteArrayOutputStream()
        while (active.get()) {
            val frame = RealtimeWire.readFrame(input) ?: break
            val fin = frame.first
            val opcode = frame.second
            val data = frame.third
            when (opcode) {
                0x8 -> break // Close
                0x9 -> synchronized(out) {
                    out.write(RealtimeWire.encodeClientFrame(0xA, data))
                    out.flush()
                }
                0x1, 0x0 -> {
                    textBuffer.write(data)
                    if (fin) {
                        val msg = textBuffer.toString(Charsets.UTF_8.name())
                        textBuffer.reset()
                        if (RealtimeWire.isDataChangeEvent(msg)) {
                            main.post { if (active.get()) onChange() }
                        }
                    }
                }
            }
        }
    }

    private fun readHttpHeader(input: InputStream): String {
        val header = ByteArrayOutputStream()
        var state = 0
        while (header.size() < 8192) {
            val ch = input.read()
            if (ch < 0) break
            header.write(ch)
            state = when {
                state == 0 && ch == '\r'.code -> 1
                state == 1 && ch == '\n'.code -> 2
                state == 2 && ch == '\r'.code -> 3
                state == 3 && ch == '\n'.code -> return header.toString(Charsets.US_ASCII.name())
                ch == '\r'.code -> 1
                else -> 0
            }
        }
        throw IOException("Invalid WebSocket handshake")
    }

    private fun sendText(out: OutputStream, text: String) {
        synchronized(out) {
            out.write(RealtimeWire.encodeClientFrame(0x1, text.toByteArray(Charsets.UTF_8)))
            out.flush()
        }
    }

    private fun notifyState(connected: Boolean) {
        main.post { onStateChange(connected) }
    }

    private fun closeSocket() {
        output = null
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        socket = null
    }
}
