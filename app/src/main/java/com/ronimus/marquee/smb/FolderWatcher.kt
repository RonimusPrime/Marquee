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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.Dispatchers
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
 * Watches use their own long-lived sessions. Every 10 minutes the request is renewed. The
 * blocking wait is interruptible so switching sources or leaving the app does not strand an
 * IO worker for the remaining watch interval.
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
            .withSoTimeout(12, TimeUnit.MINUTES)
            .withMultiProtocolNegotiate(true)
            .build(),
    )
    private val jobs = FolderWatchJobs { src ->
        scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) { loop(src) }
    }

    fun watch(sources: List<Source>) = jobs.watch(sources)
    fun refresh(host: String) = jobs.refresh(host)
    fun stopAll() = jobs.stopAll()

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
            connection.authenticate(auth).use { session ->
                (session.connectShare(src.share) as DiskShare).use { share ->
                    val path = SmbPool.toSmb(src.path.trim('/'))
                    while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                        share.openDirectory(
                            path, EnumSet.of(AccessMask.FILE_LIST_DIRECTORY, AccessMask.FILE_READ_ATTRIBUTES), null,
                            SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null,
                        ).use { dir ->
                            val pending = dir.watchAsync(FILTER, true)
                            val response = try {
                                runInterruptible { pending.get(RENEW_MINUTES, TimeUnit.MINUTES) }
                            } catch (_: TimeoutException) {
                                null // nothing happened: closing the folder ends this watch; a new one starts
                            }
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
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
