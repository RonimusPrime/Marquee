package com.ronimus.marquee.data

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Marquee talking to Marquee on the home network: the tablet finds the TV, pairs once with a code
 * shown on the TV, then starts titles there and works as a remote.
 *
 * The TV runs a tiny HTTP server (LAN only, advertised over mDNS as `_marquee._tcp`). Every request
 * except pairing must carry a token the TV handed out after the code was typed in, so other devices
 * on the Wi-Fi can't drive it. Requests use plain sockets: the app's network policy keeps HTTP
 * (cleartext) libraries to loopback only, and this traffic never leaves the LAN.
 */
class RemoteLink(
    private val context: Context,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    @Serializable data class Info(val id: String, val name: String)
    @Serializable data class PairRequest(val from: String)
    @Serializable data class PairAnswer(val code: String)
    @Serializable data class Token(val token: String)
    @Serializable data class Play(val titleId: String, val episodeKey: String? = null, val fromStart: Boolean = false)
    /** action: "play", "pause", "toggle", "seekBy" (ms), "seekTo" (ms), "stop". */
    /** [text]: for "search", what to search for on the TV. */
    @Serializable data class Control(val action: String, val ms: Long = 0, val text: String = "")
    @Serializable data class NowPlaying(
        val active: Boolean = false, val titleId: String = "", val label: String = "",
        val positionMs: Long = 0, val durationMs: Long = 0, val playing: Boolean = false,
        /** The file playing (for shows: which episode), so a tablet can carry on from the same spot. */
        val fileKey: String = "", val isEpisode: Boolean = false,
    )
    @Serializable private data class Reply(val ok: Boolean, val message: String = "")

    /** A Marquee found on the network. */
    data class Device(val name: String, val host: String, val port: Int)

    /** A code to show on the TV while a tablet pairs. */
    data class PairPrompt(val code: String, val from: String, val expiresMs: Long)

    sealed interface Command {
        data class Start(val play: Play) : Command
        data class Remote(val control: Control) : Command
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    // --- TV side

    private val _commands = MutableSharedFlow<Command>(extraBufferCapacity = 16)
    /** Start/control requests from a paired device, for the app's screen and player to act on. */
    val commands: SharedFlow<Command> = _commands.asSharedFlow()
    private val _pairPrompt = MutableStateFlow<PairPrompt?>(null)
    val pairPrompt: StateFlow<PairPrompt?> = _pairPrompt.asStateFlow()
    private var pairAttempts = 0
    private var pairingPeer: String? = null
    private var lastPairRequestMs = -30_000L
    /** What the player is doing, reported to the remote. Set by the player. */
    val nowPlaying = MutableStateFlow(NowPlaying())
    /** True while Marquee is on screen; Android won't let it start playback from the background. */
    @Volatile var visible = false
    private val pairingAllowed get() = settings.current.lanRemoteEnabled && visible && !settings.current.currentProfile.kids

    @Synchronized
    fun cancelPairing() { _pairPrompt.value = null; pairingPeer = null }

    /** This TV's address on the home network ("192.168.50.20:47800"), for typing into a tablet; null if unknown. */
    fun address(): String? {
        if (!settings.current.lanRemoteEnabled) return null
        val port = listeningPort.value ?: return null
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return null
        val ip = cm.getLinkProperties(cm.activeNetwork)?.linkAddresses
            ?.map { it.address }?.firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }?.hostAddress ?: return null
        return "$ip:$port"
    }

    private var server: RemoteSocketSession? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var settingsObserver: Job? = null
    private val _listeningPort = MutableStateFlow<Int?>(null)
    val listeningPort: StateFlow<Int?> = _listeningPort.asStateFlow()
    private val random = SecureRandom()

    /** Called by the TV. Observe the opt-in for the process lifetime, not just activity creation. */
    @Synchronized
    fun startServer() {
        if (settingsObserver?.isActive == true) return
        settingsObserver = scope.launch(Dispatchers.IO) {
            try {
                settings.settings.map { it.lanRemoteEnabled }.distinctUntilChanged().collect { enabled ->
                    if (enabled) openServer() else stopServer()
                }
            } finally {
                stopServer()
            }
        }
    }

    @Synchronized
    private fun openServer() {
        if (!settings.current.lanRemoteEnabled || server != null) return
        // Keep the manual-entry port when possible; fall back to an available one.
        val listener = runCatching { ServerSocket(PORT) }.recoverCatching { ServerSocket(0) }
            .getOrElse { Log.w(TAG, "no server socket", it); return }
        val session = RemoteSocketSession(listener)
        server = session
        _listeningPort.value = listener.localPort
        advertise(listener.localPort)
        scope.launch(Dispatchers.IO) {
            try {
                while (!session.isClosed) {
                    val socket = listener.accept()
                    if (!session.admit(socket)) continue
                    launch {
                        try {
                            handle(session, socket)
                        } catch (e: Exception) {
                            if (!session.isClosed) Log.w(TAG, "request failed", e)
                        }
                    }.invokeOnCompletion { session.release(socket) }
                }
            } catch (e: IOException) {
                if (!session.isClosed) Log.w(TAG, "remote listener failed", e)
            } finally {
                // An old listener must not tear down a newly enabled listener.
                synchronized(this@RemoteLink) {
                    if (server === session) stopServer() else session.close()
                }
            }
        }
    }

    @Synchronized
    private fun stopServer() {
        val previous = server
        server = null
        _listeningPort.value = null
        previous?.close()
        cancelPairing()
        val oldRegistration = registration
        registration = null
        if (oldRegistration != null) unregister(oldRegistration)
    }

    private fun unregister(listener: NsdManager.RegistrationListener) {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return
        runCatching { nsd.unregisterService(listener) }
            .onFailure { Log.d(TAG, "remote advertisement already stopped or unavailable", it) }
    }

    private fun advertise(port: Int) {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "Marquee on ${deviceName()}"
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {
                synchronized(this@RemoteLink) {
                    // Registration is asynchronous; disabling may have won the race.
                    if (registration !== this) unregister(this)
                    else Log.i(TAG, "advertised as ${i.serviceName} on $port")
                }
            }
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {
                synchronized(this@RemoteLink) {
                    if (registration === this) registration = null
                }
                Log.w(TAG, "advertise failed $code")
            }
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {
                Log.w(TAG, "stop advertising failed $code")
            }
        }
        registration = l
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure {
            registration = null
            Log.w(TAG, "advertise failed", it)
        }
    }

    private fun handle(session: RemoteSocketSession, socket: Socket) {
        if (!settings.current.lanRemoteEnabled || session.isClosed) return
        val peer = socket.inetAddress
        if (!peer.isSiteLocalAddress && !peer.isLinkLocalAddress && !peer.isLoopbackAddress) return
        socket.soTimeout = 5_000
        val input = BufferedInputStream(socket.getInputStream())
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val (method, path) = parts[0] to parts[1]
        val headers = HashMap<String, String>()
        var headerCount = 0
        while (true) {
            if (++headerCount > 32) return
            val line = readLine(input) ?: return
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i <= 0) return
            val name = line.substring(0, i).trim().lowercase()
            if (headers.put(name, line.substring(i + 1).trim()) != null) return
        }
        val length = headers["content-length"]?.let { it.toIntOrNull() ?: return } ?: 0
        if (length !in 0..65536 || headers.containsKey("transfer-encoding")) return
        val bytesIn = ByteArray(length)
        var got = 0
        while (got < length) { val n = input.read(bytesIn, got, length - got); if (n < 0) return; got += n }
        val body = bytesIn.decodeToString()
        val token = headers["x-marquee-token"]

        val (code, out) = route(session, method, path, body, token, peer.hostAddress.orEmpty())
        val bytes = out.encodeToByteArray()
        socket.getOutputStream().apply {
            write("HTTP/1.1 $code ${statusText(code)}\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".encodeToByteArray())
            write(bytes)
            flush()
        }
    }

    @Synchronized
    private fun route(session: RemoteSocketSession, method: String, path: String, body: String, token: String?, peer: String): Pair<Int, String> {
        fun reply(ok: Boolean, msg: String = "") = json.encodeToString(Reply.serializer(), Reply(ok, msg))
        if (server !== session || !settings.current.lanRemoteEnabled) return 403 to reply(false, "LAN remote is disabled in TV Settings")
        return when ("$method $path") {
            "GET /info" -> 200 to json.encodeToString(Info.serializer(), Info(deviceId(), deviceName()))
            "POST /pair-request" -> {
                if (!pairingAllowed) return 409 to reply(false, "Open an adult profile on the TV to pair")
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastPairRequestMs < 30_000 || _pairPrompt.value != null) return 409 to reply(false, "Pairing already pending or cooling down")
                lastPairRequestMs = now
                pairingPeer = peer
                val from = runCatching { json.decodeFromString(PairRequest.serializer(), body).from }.getOrDefault("a device").take(40)
                val code = (0 until 4).joinToString("") { random.nextInt(10).toString() }
                pairAttempts = 0
                val prompt = PairPrompt(code, from, System.currentTimeMillis() + PAIR_WINDOW_MS)
                _pairPrompt.value = prompt
                // Take the code off the screen when it expires.
                scope.launch { kotlinx.coroutines.delay(PAIR_WINDOW_MS); _pairPrompt.compareAndSet(prompt, null) }
                200 to reply(true)
            }
            "POST /pair" -> {
                if (!pairingAllowed || pairingPeer != peer) return 403 to reply(false, "Request pairing from this device first")
                val prompt = _pairPrompt.value
                val given = runCatching { json.decodeFromString(PairAnswer.serializer(), body).code }.getOrNull()
                when {
                    prompt == null || System.currentTimeMillis() > prompt.expiresMs -> { _pairPrompt.value = null; 410 to reply(false, "The code expired. Try again.") }
                    given != prompt.code -> {
                        // A few tries only, then a new code must be asked for.
                        if (++pairAttempts >= 5) _pairPrompt.value = null
                        403 to reply(false, "Wrong code")
                    }
                    else -> {
                        val t = ByteArray(24).also(random::nextBytes).joinToString("") { "%02x".format(it) }
                        settings.update { it.copy(remoteTokenHashes = (it.remoteTokenHashes + hash(t)).takeLast(10)) }
                        _pairPrompt.value = null
                        200 to json.encodeToString(Token.serializer(), Token(t))
                    }
                }
            }
            else -> {
                if (token == null || token.length != 48 || !token.all { it in '0'..'9' || it in 'a'..'f' } || hash(token) !in settings.current.remoteTokenHashes) return 401 to reply(false, "Not paired")
                if (!visible || settings.current.currentProfile.kids) return 403 to reply(false, "Remote control requires a visible adult profile")
                when ("$method $path") {
                    "GET /status" -> 200 to json.encodeToString(NowPlaying.serializer(), nowPlaying.value)
                    "POST /play" -> {
                        if (!visible) return 409 to reply(false, "Open Marquee on the TV first, then try again.")
                        val p = runCatching { json.decodeFromString(Play.serializer(), body) }.getOrNull() ?: return 400 to reply(false, "Bad request")
                        if (p.titleId.isBlank() || p.titleId.length > 1024 || (p.episodeKey?.length ?: 0) > 4096) return 400 to reply(false, "Invalid title")
                        if (_commands.subscriptionCount.value == 0 || !_commands.tryEmit(Command.Start(p))) return 409 to reply(false, "TV busy; retry")
                        200 to reply(true)
                    }
                    "POST /control" -> {
                        val c = runCatching { json.decodeFromString(Control.serializer(), body) }.getOrNull() ?: return 400 to reply(false, "Bad request")
                        // A search needs the TV's screen up to land anywhere; say so instead of dropping it.
                        if (!RemotePolicy.allowedAction(c.action, c.ms, c.text)) return 400 to reply(false, "Invalid remote control request")
                        if (_commands.subscriptionCount.value == 0 || !_commands.tryEmit(Command.Remote(c))) return 409 to reply(false, "TV busy; retry")
                        200 to reply(true)
                    }
                    else -> 404 to reply(false, "Unknown request")
                }
            }
        }
    }

    // --- phone/tablet side

    /** Marquees advertising on the network, kept up to date while collected. */
    @Suppress("DEPRECATION") // resolveService: its replacement needs Android 14; this works everywhere
    fun discover(): Flow<List<Device>> = callbackFlow {
        val nsd = context.getSystemService(NsdManager::class.java)
        if (nsd == null) { trySend(emptyList()); awaitClose { }; return@callbackFlow }
        val found = LinkedHashMap<String, Device>()
        val me = "Marquee on ${deviceName()}"
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, code: Int) { Log.w(TAG, "discovery failed $code") }
            override fun onStopDiscoveryFailed(t: String, code: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceName == me) return
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, code: Int) { Log.w(TAG, "resolve failed $code for ${i.serviceName}") }
                    override fun onServiceResolved(i: NsdServiceInfo) {
                        val host = i.host?.hostAddress ?: return
                        synchronized(found) { found[i.serviceName] = Device(i.serviceName.removePrefix("Marquee on "), host, i.port) }
                        trySend(synchronized(found) { found.values.toList() })
                    }
                })
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                synchronized(found) { found.remove(info.serviceName) }
                trySend(synchronized(found) { found.values.toList() })
            }
        }
        trySend(emptyList())
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { Log.w(TAG, "discovery failed", it) }
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    /** The TV's own id (pairings are kept per id, so a new IP address doesn't matter). */
    suspend fun info(d: Device): Info = json.decodeFromString(Info.serializer(), call(d, "GET", "/info").second)

    /** Asks the TV to show a pairing code. */
    suspend fun requestPair(d: Device) { check(d, call(d, "POST", "/pair-request", json.encodeToString(PairRequest.serializer(), PairRequest(deviceName())))) }

    /** Sends the code typed in; on success the token is kept for this TV. */
    suspend fun pair(d: Device, code: String) {
        val (status, body) = call(d, "POST", "/pair", json.encodeToString(PairAnswer.serializer(), PairAnswer(code)))
        if (status != 200) throw RemoteException(message(body) ?: "Pairing failed ($status)", status)
        val token = json.decodeFromString(Token.serializer(), body).token
        val id = info(d).id
        settings.update { it.copy(remotePairings = it.remotePairings + (id to token)) }
    }

    /** The token for this TV, or null if it hasn't been paired from here. */
    suspend fun tokenFor(d: Device): String? = settings.current.remotePairings[info(d).id]

    suspend fun play(d: Device, token: String, p: Play) = check(d, call(d, "POST", "/play", json.encodeToString(Play.serializer(), p), token))
    suspend fun control(d: Device, token: String, c: Control) = check(d, call(d, "POST", "/control", json.encodeToString(Control.serializer(), c), token))
    suspend fun status(d: Device, token: String): NowPlaying {
        val r = call(d, "GET", "/status", null, token)
        check(d, r)
        return json.decodeFromString(NowPlaying.serializer(), r.second)
    }

    class RemoteException(message: String, val status: Int) : Exception(message)

    private fun check(d: Device, r: Pair<Int, String>) {
        if (r.first == 401) {
            // The TV forgot this device (or was reset): pair again.
            throw RemoteException("${d.name} needs pairing again", 401)
        }
        if (r.first != 200) throw RemoteException(message(r.second) ?: "${d.name} answered ${r.first}", r.first)
    }

    private fun message(body: String): String? = runCatching { json.decodeFromString(Reply.serializer(), body).message }.getOrNull()?.ifBlank { null }

    /** One HTTP request over a plain socket; returns (status, body). */
    private suspend fun call(d: Device, method: String, path: String, body: String? = null, token: String? = null): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            Socket().use { s ->
                s.connect(InetSocketAddress(d.host, d.port), 4_000)
                s.soTimeout = 8_000
                val bytes = body?.encodeToByteArray() ?: ByteArray(0)
                val head = buildString {
                    append("$method $path HTTP/1.1\r\nHost: ${d.host}\r\nConnection: close\r\n")
                    if (token != null) append("X-Marquee-Token: $token\r\n")
                    if (body != null) append("Content-Type: application/json\r\n")
                    append("Content-Length: ${bytes.size}\r\n\r\n")
                }
                s.getOutputStream().apply { write(head.encodeToByteArray()); write(bytes); flush() }
                val input = BufferedInputStream(s.getInputStream())
                val status = readLine(input)?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: throw RemoteException("No answer from ${d.name}", 0)
                var length = -1
                var headerCount = 0
                while (true) {
                    if (++headerCount > 32) throw RemoteException("Too many response headers", 0)
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("content-length:", true)) length = line.substringAfter(':').trim().toIntOrNull() ?: -1
                }
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                if (length !in 0..65536) throw RemoteException("Invalid response length", 0)
                var left = length
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(buf.size, left))
                    if (n < 0) throw RemoteException("Incomplete response", 0)
                    out.write(buf, 0, n); left -= n
                }
                status to out.toString(Charsets.UTF_8.name())
            }
        }

    // --- shared

    /** Stable id for this device, made once. */
    fun deviceId(): String {
        settings.current.deviceId.takeIf { it.isNotEmpty() }?.let { return it }
        val id = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        settings.update { it.copy(deviceId = id) }
        return id
    }

    fun deviceName(): String =
        runCatching { android.provider.Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    companion object {
        private const val TAG = "RemoteLink"
        private const val SERVICE_TYPE = "_marquee._tcp."
        private const val PAIR_WINDOW_MS = 120_000L
        const val PORT = 47800

        fun hash(token: String): String =
            MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun statusText(code: Int) = when (code) {
            200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"; 409 -> "Conflict"; 410 -> "Gone"; else -> "Error"
        }

        /** A CRLF- or LF-ended line, or null at end of stream (max 8 KB). */
        private fun readLine(input: InputStream): String? {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return if (out.size() == 0) null else out.toString(Charsets.UTF_8.name())
                if (b == '\n'.code) return out.toString(Charsets.UTF_8.name()).trimEnd('\r')
                out.write(b)
                if (out.size() > 8192) return null
            }
        }
    }
}
