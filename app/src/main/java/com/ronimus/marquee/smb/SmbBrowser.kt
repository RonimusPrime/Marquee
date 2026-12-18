package com.ronimus.marquee.smb

import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.protocol.commons.EnumWithValue
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import java.io.Closeable
import java.util.concurrent.TimeUnit

/**
 * Short-lived SMB session for the folder picker. Separate from [SmbPool] because the user is
 * still typing credentials that aren't saved yet. Blocking: call from Dispatchers.IO.
 */
class SmbBrowser(private val host: String, private val credentials: SmbCredentials) : Closeable {
    private val client = SMBClient(
        SmbConfig.builder()
            .withSecurityProvider(BCSecurityProvider())
            .withTimeout(15, TimeUnit.SECONDS)
            .withSoTimeout(30, TimeUnit.SECONDS)
            .withMultiProtocolNegotiate(true)
            .build(),
    )
    private var connection: Connection? = null
    private var session: Session? = null
    private val shares = HashMap<String, DiskShare>()

    @Synchronized
    private fun session(): Session {
        session?.let { return it }
        val conn = try {
            client.connect(host).also { connection = it }
        } catch (e: Exception) {
            throw SmbAccessException("Can't reach $host on port 445. Is this device on the same Wi-Fi/LAN as the NAS (not mobile data, a guest network or a VPN)? (${e.message})", e)
        }
        val auth = if (credentials.username.isBlank()) AuthenticationContext.guest()
        else AuthenticationContext(credentials.username, credentials.password.toCharArray(), credentials.domain.ifBlank { null })
        return try {
            conn.authenticate(auth).also { session = it }
        } catch (e: Exception) {
            throw SmbAccessException("Sign-in to $host failed — check the username and password", e)
        }
    }

    fun testAuthentication() { session() }

    /**
     * Visible disk shares via the SRVSVC NetShareEnum RPC. Hidden/admin shares (ending in $) are
     * skipped. Some servers refuse share enumeration to guests; the caller falls back to typing.
     */
    fun listShares(): List<String> {
        val transport = SMBTransportFactories.SRVSVC.getTransport(session())
        return ServerService(transport).shares0
            .map { it.netName }
            .filter { !it.endsWith("$") }
            .sortedBy { it.lowercase() }
    }

    fun listFolders(share: String, path: String): List<String> {
        val disk = synchronized(this) {
            shares.getOrPut(share.lowercase()) {
                session().connectShare(share) as? DiskShare ?: throw SmbAccessException("\\\\$host\\$share is not a disk share")
            }
        }
        return disk.list(SmbPool.toSmb(path))
            .filter { it.fileName != "." && it.fileName != ".." && !it.fileName.startsWith('.') && !it.fileName.startsWith('@') && !it.fileName.startsWith('#') }
            .filter { EnumWithValue.EnumUtils.isSet(it.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY) }
            .map { it.fileName }
            .sortedBy { it.lowercase() }
    }

    override fun close() {
        runCatching { shares.values.forEach { it.close() } }
        runCatching { session?.close() }
        runCatching { connection?.close(true) }
        runCatching { client.close() }
    }
}
