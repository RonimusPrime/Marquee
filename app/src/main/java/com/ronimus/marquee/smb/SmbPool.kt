package com.ronimus.marquee.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileStandardInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import java.io.IOException
import java.util.EnumSet
import java.util.concurrent.TimeUnit

data class SmbCredentials(val username: String, val password: String, val domain: String) {
    companion object {
        val GUEST = SmbCredentials("", "", "")
    }
}

data class SmbEntry(val name: String, val isDirectory: Boolean, val size: Long, val modifiedMs: Long)

/** Thrown for errors the user can fix in Settings (bad password, wrong share name, NAS offline). */
open class SmbAccessException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The NAS answered but has no share by this name: usually it was renamed. */
class ShareMissingException(val host: String, val share: String, cause: Throwable? = null) : SmbAccessException(
    "The NAS at $host has no share named \"$share\" any more. If it was renamed, Marquee can switch to the new name and keep your progress.",
    cause,
)

/**
 * One SMB connection/session per host, one DiskShare per share, shared by the scanner, the
 * built-in player, the stream server and NAS sync. smbj sessions are safe for concurrent use;
 * a dropped connection is detected on next use and reopened.
 */
class SmbPool(private val credentialsFor: (host: String) -> SmbCredentials) {

    private fun newClient() = SMBClient(
        SmbConfig.builder()
            // Android's stripped BouncyCastle lacks MD4 (NTLM); use the bundled bcprov instead.
            .withSecurityProvider(BCSecurityProvider())
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(10, TimeUnit.MINUTES)
            .withMultiProtocolNegotiate(true)
            .build(),
    )

    private class HostState {
        var client: SMBClient? = null
        var connection: Connection? = null
        var session: Session? = null
        val shares = HashMap<String, DiskShare>()
    }

    // Each host gets its own client as well as its own lock, so connection setup/teardown on an
    // unreachable NAS does not hold the cache lock for a different, healthy NAS.
    private val hosts = HostSessions { HostState() }
    private data class ShareLease(val disk: DiskShare, val epoch: Long)
    internal data class ReadLease(val file: File, val host: String, val epoch: Long)

    /** Called with the host's slot locked. */
    private fun share(state: HostState, host: String, shareName: String): DiskShare {
        val key = shareName.lowercase()
        state.shares[key]?.takeIf { it.isConnected }?.let { return it }
        state.shares.remove(key)
        val session = session(state, host)
        val share = try {
            session.connectShare(shareName) as? DiskShare
                ?: throw SmbAccessException("\\\\$host\\$shareName is not a disk share")
        } catch (e: SmbAccessException) {
            throw e
        } catch (e: com.hierynomus.mssmb2.SMBApiException) {
            if (e.status == com.hierynomus.mserref.NtStatus.STATUS_BAD_NETWORK_NAME) throw ShareMissingException(host, shareName, e)
            throw SmbAccessException("Can't open share \"$shareName\" on $host: ${e.message}", e)
        } catch (e: Exception) {
            throw SmbAccessException("Can't open share \"$shareName\" on $host: ${e.message}", e)
        }
        state.shares[key] = share
        return share
    }

    private fun session(state: HostState, host: String): Session {
        state.session?.let { return it }
        val connection = state.connection ?: try {
            val client = state.client ?: newClient().also { state.client = it }
            client.connect(host).also { state.connection = it }
        } catch (e: Exception) {
            throw SmbAccessException("Can't reach $host on port 445. Is this device on the same Wi-Fi/LAN as the NAS (not mobile data, a guest network or a VPN)? (${e.message})", e)
        }
        val c = credentialsFor(host)
        val auth = if (c.username.isBlank()) AuthenticationContext.guest()
        else AuthenticationContext(c.username, c.password.toCharArray(), c.domain.ifBlank { null })
        return try {
            connection.authenticate(auth).also { state.session = it }
        } catch (e: Exception) {
            throw SmbAccessException("Sign-in to $host failed — check the username and password", e)
        }
    }

    private fun clear(state: HostState) {
        // Detach before closing, so resources cannot remain in the cache even if a close fails.
        val session = state.session
        val connection = state.connection
        val client = state.client
        state.shares.clear()
        state.session = null
        state.connection = null
        state.client = null
        runCatching { session?.close() }
        runCatching { connection?.close(true) }
        runCatching { client?.close() }
    }

    /** Explicit user/credentials reconnect: intentionally drops the currently cached generation. */
    fun invalidate(host: String) { hosts.slot(host).invalidate(close = ::clear) }

    /** Only retire the exact generation that produced the failure. */
    internal fun readFailed(lease: ReadLease, error: Throwable) {
        if (NasRetry.shouldReconnect(error)) hosts.slot(lease.host).invalidate(lease.epoch, ::clear)
    }

    /**
     * Retry once for a recoverable transport failure. Setup is serialized per host, but
     * the actual disk operations run outside the monitor and carry the acquired generation.
     */
    private fun <T> retrying(host: String, shareName: String, block: (DiskShare, Long) -> T): T {
        val slot = hosts.slot(host)
        var attempted: Long? = null
        fun attempt(): T {
            val lease = slot.locked { state ->
                if (state.connection?.isConnected == false) slot.invalidate(close = ::clear)
                val epoch = slot.epoch()
                attempted = epoch
                try {
                    ShareLease(share(state, host, shareName), epoch)
                } catch (e: Exception) {
                    // Setup failed while holding the slot. Retire its generation now, before
                    // a waiting caller can establish a healthy connection under the same epoch.
                    if (NasRetry.shouldReconnect(e)) slot.invalidate(epoch, ::clear)
                    throw e
                }
            }
            return block(lease.disk, lease.epoch)
        }
        return try {
            attempt()
        } catch (e: Exception) {
            if (!NasRetry.shouldReconnect(e)) throw e
            attempted?.let { slot.invalidate(it, ::clear) }
            attempt()
        }
    }

    fun list(host: String, share: String, path: String): List<SmbEntry> = retrying(host, share) { disk, _ ->
        disk.list(toSmb(path))
            .filter { it.fileName != "." && it.fileName != ".." }
            .map {
                SmbEntry(
                    name = it.fileName,
                    isDirectory = EnumWithValue.EnumUtils.isSet(it.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY),
                    size = it.endOfFile,
                    modifiedMs = it.lastWriteTime.toEpochMillis(),
                )
            }
    }

    internal fun openReadTracked(host: String, share: String, path: String): ReadLease = retrying(host, share) { disk, epoch ->
        ReadLease(disk.openFile(
            toSmb(path),
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
        ), host, epoch)
    }

    /** Existing handles must report failures with their own generation, not the host's latest one. */
    internal fun <T> useRead(lease: ReadLease, read: (File) -> T): T = try {
        read(lease.file)
    } catch (e: Exception) {
        runCatching { readFailed(lease, e) }
        throw e
    }

    internal fun <T> readFile(host: String, share: String, path: String, read: (File) -> T): T {
        val lease = openReadTracked(host, share, path)
        return useRead(lease) { file -> file.use(read) }
    }

    fun size(file: File): Long = file.getFileInformation(FileStandardInformation::class.java).endOfFile

    fun exists(host: String, share: String, path: String): Boolean = retrying(host, share) { disk, _ -> disk.fileExists(toSmb(path)) }

    fun readAll(host: String, share: String, path: String): ByteArray =
        readFile(host, share, path) { f -> f.inputStream.use { it.readBytes() } }

    internal fun readArtwork(host: String, share: String, path: String): ByteArray =
        readFile(host, share, path) { f ->
            if (size(f) > ArtworkLimits.MAX_BYTES) throw ArtworkTooLargeException(ArtworkLimits.MAX_BYTES)
            f.inputStream.use { ArtworkLimits.read(it) }
        }

    /**
     * A share that has just been used successfully. A NAS drops idle sessions while smbj may still
     * think they're up, so the first real request after a pause can time out; reconnect once if so.
     * For operations that mustn't be repeated (rename, delete), this is checked before the operation.
     */
    private fun liveShare(host: String, shareName: String): DiskShare = retrying(host, shareName) { disk, _ ->
        disk.also { it.folderExists("") }
    }

    /**
     * Writes via a temp file and rename so a reader never sees a half-written file. Safe to repeat
     * (the rename replaces), so it retries once on a fresh connection. Each writer has its own temp.
     */
    fun writeAtomically(host: String, share: String, path: String, bytes: ByteArray) = retrying(host, share) { disk, _ ->
        writeOnShare(disk, path, bytes)
    }

    /**
     * Cross-device read/modify/write for small shared records. An exclusive SMB open is released
     * by the server when the connection closes, unlike a lock based on a file's existence.
     * The lock file intentionally remains. Never reconnect/retry a write under a lost lock.
     * Older app versions do not participate in this protocol.
     */
    fun updateRecord(host: String, shareName: String, path: String, transform: (ByteArray?) -> ByteArray?) {
        val disk = liveShare(host, shareName)
        val target = toSmb(path)
        ensureParent(disk, target)
        val lockPath = "$target.lock"
        for (attempt in 0..5) {
            val handle = try {
                disk.openFile(
                    lockPath,
                    EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    EnumSet.noneOf(SMB2ShareAccess::class.java),
                    SMB2CreateDisposition.FILE_OPEN_IF,
                    EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                )
            } catch (e: com.hierynomus.mssmb2.SMBApiException) {
                if (e.status != com.hierynomus.mserref.NtStatus.STATUS_SHARING_VIOLATION) throw e
                if (attempt == 5) throw IOException("NAS state is busy on another device; retry later", e)
                Thread.sleep(150L * (attempt + 1))
                continue
            }
            handle.use {
                val before = if (disk.fileExists(target)) disk.openFile(
                    target, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                ).use { file -> file.inputStream.use { input -> input.readBytes() } } else null
                transform(before)?.let { bytes -> writeOnShare(disk, path, bytes) }
            }
            return
        }
    }

    private fun ensureParent(disk: DiskShare, target: String) {
        val dir = target.substringBeforeLast('\\', "")
        if (dir.isNotEmpty() && !disk.folderExists(dir)) {
            try { disk.mkdir(dir) } catch (e: Exception) { if (!disk.folderExists(dir)) throw e }
        }
    }

    private fun writeOnShare(disk: DiskShare, path: String, bytes: ByteArray) {
        val target = toSmb(path)
        ensureParent(disk, target)
        val tmp = "$target.${java.util.UUID.randomUUID()}.tmp"
        try {
            disk.openFile(
            tmp,
            EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE),
            EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OVERWRITE_IF,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
        ).use { f ->
            f.write(bytes, 0L)
            f.flush()
            f.rename(target, true)
        }
        } finally {
            // Only clean our own temp file, never a concurrent writer's file.
            runCatching { if (disk.fileExists(tmp)) disk.rm(tmp) }
        }
    }

    fun folderExists(host: String, share: String, path: String): Boolean = retrying(host, share) { disk, _ -> disk.folderExists(toSmb(path)) }

    fun mkdir(host: String, share: String, path: String) = retrying(host, share) { disk, _ ->
        // A retry after a dropped connection may find the first attempt's folder already there.
        if (!disk.folderExists(toSmb(path))) disk.mkdir(toSmb(path))
    }

    /** Deletes one file. Only ever called with paths the user confirmed on screen. */
    fun deleteFile(host: String, share: String, path: String) = liveShare(host, share).rm(toSmb(path))

    /** Removes an empty folder (non-recursive, so it can never delete media). */
    fun rmdir(host: String, share: String, path: String) = liveShare(host, share).rmdir(toSmb(path), false)

    /**
     * Renames or moves a file or folder within one share. Never overwrites: fails if [to] exists,
     * so a bad plan can't destroy another file.
     */
    fun rename(host: String, share: String, from: String, to: String) {
        val disk = liveShare(host, share)
        disk.open(
            toSmb(from),
            EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            null,
        ).use { it.rename(toSmb(to), false) }
    }

    companion object {
        fun toSmb(path: String): String = path.trim('/').replace('/', '\\')
    }
}
