package com.ronimus.marquee.stream

import android.net.Uri
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicLong

/**
 * Serves SMB files to external players as http://127.0.0.1:<port>/<token>/<name>.
 *
 * Why not hand players an smb:// link: only VLC understands it, and the link would carry the NAS
 * password to another app. Through this server any player works (MX, Just Player, Kodi, mpv) and
 * credentials never leave Marquee. Bound to loopback only; each file gets an unguessable token.
 */
class LocalStreamServer(private val fs: com.ronimus.marquee.smb.MediaFs) {

    private data class Entry(val host: String, val share: String, val path: String)

    private val entries = ConcurrentHashMap<String, Entry>()
    private val random = SecureRandom()
    private val permits = Semaphore(MAX_CONNECTIONS)
    private val workers = Executors.newFixedThreadPool(MAX_CONNECTIONS) { r -> Thread(r, "marquee-stream").apply { isDaemon = true } }
    @Volatile private var server: ServerSocket? = null
    val lastActivityMs = AtomicLong(System.currentTimeMillis())
    private val activeConnections = AtomicLong(0)
    val isServing: Boolean get() = activeConnections.get() > 0

    @Synchronized
    fun start(): Int {
        server?.takeIf { !it.isClosed }?.let { return it.localPort }
        val s = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        server = s
        Thread({ acceptLoop(s) }, "marquee-stream-accept").apply { isDaemon = true }.start()
        return s.localPort
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
        entries.clear()
    }

    /** Registers a file and returns the URL an external player should open. */
    fun urlFor(host: String, share: String, path: String): Uri {
        val port = start()
        val token = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        entries[token] = Entry(host, share, path)
        val name = path.substringAfterLast('/')
        return Uri.parse("http://127.0.0.1:$port/$token/${Uri.encode(name)}")
    }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val socket = try { s.accept() } catch (_: IOException) { break }
            if (!permits.tryAcquire()) {
                runCatching { socket.close() }
                continue
            }
            try {
                workers.execute {
                    try { handle(socket) } finally { permits.release() }
                }
            } catch (e: RejectedExecutionException) {
                permits.release()
                runCatching { socket.close() }
            }
        }
    }

    private fun handle(socket: Socket) {
        activeConnections.incrementAndGet()
        lastActivityMs.set(System.currentTimeMillis())
        try {
            socket.use { sock ->
                sock.soTimeout = 120_000
                val input = BufferedInputStream(sock.getInputStream())
                val out = BufferedOutputStream(sock.getOutputStream(), 256 * 1024)
                val requestLine = readLine(input) ?: return
                val headers = HashMap<String, String>()
                val budget = HeaderBudget()
                while (true) {
                    val line = readLine(input) ?: return
                    if (line.isEmpty()) break
                    if (!budget.accept(line.length)) return respondStatus(out, 431, "Request Header Fields Too Large")
                    val i = line.indexOf(':')
                    if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
                }
                val parts = requestLine.split(' ')
                if (parts.size < 2) return respondStatus(out, 400, "Bad Request")
                val method = parts[0]
                if (method != "GET" && method != "HEAD") return respondStatus(out, 405, "Method Not Allowed")
                val token = parts[1].trimStart('/').substringBefore('/').substringBefore('?')
                val entry = entries[token] ?: return respondStatus(out, 404, "Not Found")
                serve(entry, method == "HEAD", headers["range"], out)
            }
        } catch (_: SocketException) {
            // Players drop connections constantly when seeking; that's normal.
        } catch (e: Exception) {
            Log.w(TAG, "stream request failed", e)
        } finally {
            activeConnections.decrementAndGet()
            lastActivityMs.set(System.currentTimeMillis())
        }
    }

    private fun serve(entry: Entry, headOnly: Boolean, rangeHeader: String?, out: OutputStream) {
        val file = try {
            fs.open(entry.host, entry.share, entry.path)
        } catch (e: Exception) {
            Log.w(TAG, "open failed: ${entry.path}", e)
            return respondStatus(out, 502, "Bad Gateway")
        }
        file.use { f ->
            val size = f.size
            val mime = HttpRange.mimeType(entry.path)
            val (status, range) = when (val r = HttpRange.parse(rangeHeader, size)) {
                RangeResult.Full -> "200 OK" to ByteRange(0, size - 1)
                is RangeResult.Partial -> "206 Partial Content" to r.range
                RangeResult.Unsatisfiable -> {
                    write(out, "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$size\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                    return
                }
            }
            val header = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: ").append(mime).append("\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: ").append(if (size == 0L) 0 else range.length).append("\r\n")
                if (status.startsWith("206")) append("Content-Range: bytes ${range.start}-${range.endInclusive}/$size\r\n")
                append("Connection: close\r\n\r\n")
            }
            write(out, header)
            if (headOnly || size == 0L) return out.flush()

            val buf = ByteArray(CHUNK)
            var pos = range.start
            var remaining = range.length
            while (remaining > 0) {
                val want = minOf(CHUNK.toLong(), remaining).toInt()
                var got = 0
                while (got < want) {
                    val n = f.read(buf, pos + got, got, want - got)
                    if (n <= 0) break
                    got += n
                }
                if (got != want) throw java.io.EOFException("Media source ended before declared HTTP response length")
                out.write(buf, 0, got)
                pos += got
                remaining -= got
                lastActivityMs.set(System.currentTimeMillis())
            }
            out.flush()
        }
    }

    private fun respondStatus(out: OutputStream, code: Int, text: String) {
        write(out, "HTTP/1.1 $code $text\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
        out.flush()
    }

    private fun write(out: OutputStream, s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))

    /** Reads one CRLF/LF-terminated header line; caps length so a bad client can't exhaust memory. */
    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) throw IOException("header line too long")
            sb.append(c.toChar())
        }
    }

    companion object {
        private const val TAG = "LocalStreamServer"
        private const val CHUNK = 1 shl 20
        private const val MAX_CONNECTIONS = 12
    }
}
