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
class SmbAccessException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * One SMB connection/session per host, one DiskShare per share, shared by the scanner, the
 * built-in player, the stream server and NAS sync. smbj sessions are safe for concurrent use;
 * a dropped connection is detected on next use and reopened.
 */
class SmbPool(private val credentialsFor: (host: String) -> SmbCredentials) {

    private val client = SMBClient(
        SmbConfig.builder()
            // Android's stripped BouncyCastle lacks MD4 (NTLM); use the bundled bcprov instead.
            .withSecurityProvider(BCSecurityProvider())
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(60, TimeUnit.SECONDS)
            .withMultiProtocolNegotiate(true)
            .build(),
    )

    private val lock = Any()
    private val connections = HashMap<String, Connection>()
    private val sessions = HashMap<String, Session>()
    private val shares = HashMap<String, DiskShare>()

    fun share(host: String, shareName: String): DiskShare = synchronized(lock) {
        val key = "${host.lowercase()}/${shareName.lowercase()}"
        shares[key]?.takeIf { it.isConnected }?.let { return it }
        shares.remove(key)
        val session = session(host)
        val share = try {
            session.connectShare(shareName) as? DiskShare
                ?: throw SmbAccessException("\\\\$host\\$shareName is not a disk share")
        } catch (e: SmbAccessException) {
            throw e
        } catch (e: Exception) {
            throw SmbAccessException("Can't open share \"$shareName\" on $host: ${e.message}", e)
        }
        shares[key] = share
        share
    }

    private fun session(host: String): Session {
        val key = host.lowercase()
        val conn = connections[key]?.takeIf { it.isConnected }
        sessions[key]?.takeIf { conn != null }?.let { return it }
        sessions.remove(key)
        val connection = conn ?: try {
            client.connect(host).also { connections[key] = it }
        } catch (e: Exception) {
            throw SmbAccessException("Can't reach $host: ${e.message}", e)
        }
        val c = credentialsFor(host)
        val auth = if (c.username.isBlank()) AuthenticationContext.guest()
        else AuthenticationContext(c.username, c.password.toCharArray(), c.domain.ifBlank { null })
        return try {
            connection.authenticate(auth).also { sessions[key] = it }
        } catch (e: Exception) {
            throw SmbAccessException("Sign-in to $host failed — check the username and password", e)
        }
    }

    /** Drop cached sessions for [host], e.g. after its credentials change. */
    fun invalidate(host: String) = synchronized(lock) {
        val key = host.lowercase()
        shares.keys.filter { it.startsWith("$key/") }.forEach { shares.remove(it) }
        runCatching { sessions.remove(key)?.close() }
        runCatching { connections.remove(key)?.close(true) }
    }

    fun list(host: String, share: String, path: String): List<SmbEntry> =
        share(host, share).list(toSmb(path))
            .filter { it.fileName != "." && it.fileName != ".." }
            .map {
                SmbEntry(
                    name = it.fileName,
                    isDirectory = EnumWithValue.EnumUtils.isSet(it.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY),
                    size = it.endOfFile,
                    modifiedMs = it.lastWriteTime.toEpochMillis(),
                )
            }

    fun openRead(host: String, share: String, path: String): File =
        share(host, share).openFile(
            toSmb(path),
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
        )

    fun size(file: File): Long = file.getFileInformation(FileStandardInformation::class.java).endOfFile

    fun exists(host: String, share: String, path: String): Boolean = share(host, share).fileExists(toSmb(path))

    fun readAll(host: String, share: String, path: String): ByteArray =
        openRead(host, share, path).use { f -> f.inputStream.use { it.readBytes() } }

    /** Writes via a temp file and rename so a reader never sees a half-written file. */
    fun writeAtomically(host: String, share: String, path: String, bytes: ByteArray) {
        val disk = share(host, share)
        val target = toSmb(path)
        val dir = target.substringBeforeLast('\\', "")
        if (dir.isNotEmpty() && !disk.folderExists(dir)) disk.mkdir(dir)
        val tmp = "$target.tmp"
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
    }

    companion object {
        val GUEST = SmbCredentials("", "", "")
    }
}

data class SmbEntry(val name: String, val isDirectory: Boolean, val size: Long, val modifiedMs: Long)

/** Thrown for errors the user can fix in Settings (bad password, wrong share name, NAS offline). */
class SmbAccessException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * One SMB connection/session per host, one DiskShare per share, shared by the scanner, the
 * built-in player, the stream server and NAS sync. smbj sessions are safe for concurrent use;
 * a dropped connection is detected on next use and reopened.
 */
class SmbPool(private val credentialsFor: (host: String) -> SmbCredentials) {

    private val client = SMBClient(
        SmbConfig.builder()
            // Android's stripped BouncyCastle lacks MD4 (NTLM); use the bundled bcprov instead.
            .withSecurityProvider(BCSecurityProvider())
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(60, TimeUnit.SECONDS)
            .withMultiProtocolNegotiate(true)
            .build(),
    )

    private val lock = Any()
    private val connections = HashMap<String, Connection>()
    private val sessions = HashMap<String, Session>()
    private val shares = HashMap<String, DiskShare>()

    fun share(host: String, shareName: String): DiskShare = synchronized(lock) {
        val key = "${host.lowercase()}/${shareName.lowercase()}"
        shares[key]?.takeIf { it.isConnected }?.let { return it }
        shares.remove(key)
        val session = session(host)
        val share = try {
            session.connectShare(shareName) as? DiskShare
                ?: throw SmbAccessException("\\\\$host\\$shareName is not a disk share")
        } catch (e: SmbAccessException) {
            throw e
        } catch (e: Exception) {
            throw SmbAccessException("Can't open share \"$shareName\" on $host: ${e.message}", e)
        }
        shares[key] = share
        share
    }

    private fun session(host: String): Session {
        val key = host.lowercase()
        val conn = connections[key]?.takeIf { it.isConnected }
        sessions[key]?.takeIf { conn != null }?.let { return it }
        sessions.remove(key)
        val connection = conn ?: try {
            client.connect(host).also { connections[key] = it }
        } catch (e: Exception) {
            throw SmbAccessException("Can't reach $host: ${e.message}", e)
        }
        val c = credentialsFor(host)
        val auth = if (c.username.isBlank()) AuthenticationContext.guest()
        else AuthenticationContext(c.username, c.password.toCharArray(), c.domain.ifBlank { null })
        return try {
            connection.authenticate(auth).also { sessions[key] = it }
        } catch (e: Exception) {
            throw SmbAccessException("Sign-in to $host failed — check the username and password", e)
        }
    }

    /** Drop cached sessions for [host], e.g. after its credentials change. */
    fun invalidate(host: String) = synchronized(lock) {
        val key = host.lowercase()
        shares.keys.filter { it.startsWith("$key/") }.forEach { shares.remove(it) }
        runCatching { sessions.remove(key)?.close() }
        runCatching { connections.remove(key)?.close(true) }
    }

    fun list(host: String, share: String, path: String): List<SmbEntry> =
        share(host, share).list(toSmb(path))
            .filter { it.fileName != "." && it.fileName != ".." }
            .map {
                SmbEntry(
                    name = it.fileName,
                    isDirectory = EnumWithValue.EnumUtils.isSet(it.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY),
                    size = it.endOfFile,
                    modifiedMs = it.lastWriteTime.toEpochMillis(),
                )
            }

    fun openRead(host: String, share: String, path: String): File =
        share(host, share).openFile(
            toSmb(path),
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
        )

    fun size(file: File): Long = file.getFileInformation(FileStandardInformation::class.java).endOfFile

    fun exists(host: String, share: String, path: String): Boolean = share(host, share).fileExists(toSmb(path))

    fun readAll(host: String, share: String, path: String): ByteArray =
        openRead(host, share, path).use { f -> f.inputStream.use { it.readBytes() } }

    /** Writes via a temp file and rename so a reader never sees a half-written file. */
    fun writeAtomically(host: String, share: String, path: String, bytes: ByteArray) {
        val disk = share(host, share)
        val target = toSmb(path)
        val dir = target.substringBeforeLast('\\', "")
        if (dir.isNotEmpty() && !disk.folderExists(dir)) disk.mkdir(dir)
        val tmp = "$target.tmp"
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
    }

    /** Largest READ the server accepts; smbj rejects bigger requests rather than splitting them. */
    fun maxReadSize(host: String): Int = synchronized(lock) {
        val conn = connections[host.lowercase()] ?: return 1 shl 16
        conn.connectionContext.maxReadSize.coerceIn(1 shl 16, 8 shl 20)
    }

    companion object {
        fun toSmb(path: String): String = path.trim('/').replace('/', '\\')
    }
}
