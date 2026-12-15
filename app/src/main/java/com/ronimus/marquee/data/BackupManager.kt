package com.ronimus.marquee.data

import android.os.Build
import android.util.Log
import com.ronimus.marquee.smb.SmbPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Saves the whole configuration (folders, logins, TMDB key, GitHub token, player choices, manual
 * matches) to `.marquee/marquee-backup.json` on the first folder's share, and restores it. Set
 * a phone up once, then restore on the TV instead of typing keys with a remote.
 */
class BackupManager(
    private val pool: SmbPool,
    private val settings: SettingsStore,
    private val library: LibraryRepository,
    private val scope: CoroutineScope,
    private val playbackActive: StateFlow<Boolean>,
) {
    private val backupLock = Mutex()
    @OptIn(FlowPreview::class)
    fun startAutoBackup() {
        scope.launch {
            settings.settings.drop(1).distinctUntilChanged().debounce(10_000).collect { s ->
                if (!s.autoBackup || s.sources.isEmpty()) return@collect
                // Do not start automatic encryption and NAS writes during a movie.
                playbackActive.first { !it }
                if (!settings.current.autoBackup || settings.current.sources.none { it.type == com.ronimus.marquee.model.SourceType.SMB } || settings.backupPassphrase.isBlank()) return@collect
                try {
                    backupNow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "auto backup failed", e)
                }
            }
        }
    }

    suspend fun backupNow() = withContext(Dispatchers.IO) { backupLock.withLock {
        val s = settings.current
        val target = s.sources.firstOrNull { it.type == com.ronimus.marquee.model.SourceType.SMB } ?: throw IllegalStateException("Add a NAS folder first")
        val passphrase = settings.backupPassphrase
        require(passphrase.isNotBlank()) { "Set a backup passphrase before saving credentials to the NAS" }
        val snapshot = ConfigSnapshot(
            settings = s,
            secrets = settings.exportSecrets(),
            overrides = library.exportOverrides(),
            createdMs = System.currentTimeMillis(),
            fromDevice = Build.MODEL,
        )
        pool.writeAtomically(target.host, target.share, ConfigBackup.REMOTE_PATH, ConfigBackup.encode(snapshot, passphrase))
        settings.lastBackupMs = snapshot.createdMs
    } }

    /** Reads the backup from the first folder's share. Throws if none exists. */
    suspend fun readBackup(): ByteArray = withContext(Dispatchers.IO) {
        val target = settings.current.sources.firstOrNull { it.type == com.ronimus.marquee.model.SourceType.SMB }
            ?: throw IllegalStateException("Add one NAS folder (with its login) first, so Marquee can reach the backup")
        if (!pool.exists(target.host, target.share, ConfigBackup.REMOTE_PATH)) {
            throw IllegalStateException("No backup found in \\\\${target.host}\\${target.share}\\.marquee")
        }
        pool.readAll(target.host, target.share, ConfigBackup.REMOTE_PATH)
    }

    /** Applies a snapshot: secrets first (so logins work), then settings, then manual matches. */
    fun restore(snapshot: ConfigSnapshot, passphrase: String?) {
        settings.importSecrets(snapshot.secrets)
        settings.replace(snapshot.settings)
        if (!passphrase.isNullOrEmpty()) settings.backupPassphrase = passphrase
        library.importOverrides(snapshot.overrides)
        snapshot.settings.sources.map { it.host }.distinct().forEach { pool.invalidate(it) }
    }

    companion object {
        private const val TAG = "BackupManager"
    }
}
