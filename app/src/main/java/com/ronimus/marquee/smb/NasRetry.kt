package com.ronimus.marquee.smb

import com.hierynomus.mssmb2.SMBApiException
import java.io.EOFException
import java.io.FileNotFoundException
import java.util.concurrent.CancellationException

/** The media file ended earlier than its advertised size; this is not a failed SMB session. */
internal class MediaTruncatedException : EOFException("SMB source ended before the expected length")

/** Never drop every open share merely because a server rejected one file operation. */
internal object NasRetry {
    private val connectionStatuses = setOf(
        "STATUS_NETWORK_NAME_DELETED", "STATUS_USER_SESSION_DELETED", "STATUS_NETWORK_SESSION_EXPIRED",
        "STATUS_CONNECTION_DISCONNECTED", "STATUS_CONNECTION_RESET", "STATUS_CONNECTION_ABORTED",
        "STATUS_IO_TIMEOUT", "STATUS_LINK_FAILED", "STATUS_NETWORK_UNREACHABLE", "STATUS_HOST_UNREACHABLE",
        "STATUS_UNEXPECTED_NETWORK_ERROR", "STATUS_NETWORK_BUSY", "STATUS_REMOTE_NOT_LISTENING",
    )

    fun reconnectForStatus(status: String?) = status in connectionStatuses

    fun shouldReconnect(error: Throwable): Boolean {
        val causes = generateSequence(error) { it.cause }.take(16).toList()
        if (causes.any { it is CancellationException || it is InterruptedException || it is ShareMissingException ||
                it is FileNotFoundException || it is ArtworkTooLargeException || it is MediaTruncatedException || it is SecurityException ||
                (it is SmbAccessException && it.message?.startsWith("Sign-in") == true) }) return false
        // A server response is not a transport failure merely because the requested file is missing,
        // denied, locked or invalid. Retrying such operations would also interrupt unrelated playback.
        val smb = causes.filterIsInstance<SMBApiException>().firstOrNull()
        if (smb != null) return reconnectForStatus(smb.status?.name)
        // Preserve the existing one-retry recovery for transport failures that have no SMB status.
        return true
    }
}
