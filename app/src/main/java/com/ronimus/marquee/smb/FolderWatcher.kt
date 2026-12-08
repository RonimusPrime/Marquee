package com.ronimus.marquee.smb

import android.util.Log
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CompletionFilter
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.ronimus.marquee.model.Source
import com.ronimus.marquee.model.SourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Asks the NAS to say when files appear in, move within or leave the library's folders (SMB2
 * CHANGE_NOTIFY, whole folder trees), so new films show up without waiting for the 6-hourly rescan.
 *
 * It uses its own connection without a read timeout: a watch is a request the NAS only answers when
 * something changes, and the main pool's 60-second socket timeout would drop it. Every 10 minutes
 * the watch is renewed (closing and reopening the folder), which also keeps the connection alive.
 * Only video files and folders count, so Marquee's own .nfo writes don't trigger rescans.
 */
class FolderWatcher(
    private val scope: CoroutineScope,
    private val credentialsFor: (host: String) -> SmbCredentials,
    /** Called (from a background thread) when a watched folder changed in a way that matters. */
    private val onChange: (Source) -> Unit,
) {
    private val client = SMBClient(
        SmbConfig.builder()
            .withSecurityProvider(BCSecurityProvider())
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(0, TimeUnit.SECONDS)
            .withMultiProtocolNegotiate(true)
            .build(),
    )
    private val jobs = HashMap<String, Job>()

    /** Watches exactly [sources] (SMB only); stops watching any others. */
    @Synchronized
    fun watch(sources: List<Source>) {
        val wanted = sources.filter { it.type == SourceType.SMB }.associateBy { key(it) }
        (jobs.keys - wanted.keys).forEach { jobs.remove(it)?.cancel() }
        wanted.forEach { (k, src) -> if (jobs[k]?.isActive != true) jobs[k] = scope.launch(Dispatchers.IO) { loop(src) } }
    }

    @Synchronized
    fun stopAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
    }

    private fun key(s: Source) = "${s.host}|${s.share}|${s.path}".lowercase()

    private suspend fun loop(src: Source) {
        var failures = 0
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            try {
                watchOnce(src)
                failures = 0
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Off the network, NAS asleep, share renamed...: try again later, backing off to 10 minutes.
                failures++
                Log.w(TAG, "watching ${src.label} failed ($failures)", e)
                delay(minOf(10L, failures.toLong()) * 60_000)
            }
        }
    }

    /** One connection: watch, renew every 10 minutes, until something fails or the job is cancelled. */
    private suspend fun watchOnce(src: Source) {
        val c = credentialsFor(src.host)
        val auth = if (c.username.isBlank()) AuthenticationContext.guest()
        else AuthenticationContext(c.username, c.password.toCharArray(), c.domain.ifBlank { null })
        client.connect(src.host).use { connection ->
            // Stopping closes the connection, which ends a watch that's waiting on the NAS.
            kotlinx.coroutines.currentCoroutineContext()[Job]?.invokeOnCompletion { runCatching { connection.close() } }
            val session = connection.authenticate(auth)
            (session.connectShare(src.share) as DiskShare).use { share ->
                val path = SmbPool.toSmb(src.path.trim('/'))
                while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                    share.openDirectory(
                        path, EnumSet.of(AccessMask.FILE_LIST_DIRECTORY, AccessMask.FILE_READ_ATTRIBUTES), null,
                        SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null,
                    ).use { dir ->
                        val pending = dir.watchAsync(FILTER, true)
                        val response = try {
                            pending.get(RENEW_MINUTES, TimeUnit.MINUTES)
                        } catch (_: TimeoutException) {
                            null // nothing happened: closing the folder ends this watch; a new one starts
                        }
                        if (response != null) {
                            val status = response.header.statusCode
                            val names = response.fileNotifyInfoList.map { it.fileName }
                            // ENUM_DIR: too many changes to list; treat as "something changed".
                            if (status == NtStatus.STATUS_NOTIFY_ENUM_DIR.value || names.any(com.ronimus.marquee.data.NasChanges::matters)) {
                                Log.i(TAG, "${src.label} changed: ${names.take(5)}")
                                onChange(src)
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "FolderWatcher"
        private const val RENEW_MINUTES = 10L
        private val FILTER = EnumSet.of(
            SMB2CompletionFilter.FILE_NOTIFY_CHANGE_FILE_NAME,
            SMB2CompletionFilter.FILE_NOTIFY_CHANGE_DIR_NAME,
            SMB2CompletionFilter.FILE_NOTIFY_CHANGE_SIZE,
        )

    }
}
