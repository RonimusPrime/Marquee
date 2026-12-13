package com.ronimus.marquee.data

import android.util.Log
import com.ronimus.marquee.model.Favorite
import com.ronimus.marquee.model.CustomCollection
import com.ronimus.marquee.model.IntroMark
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.smb.SmbPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Watch progress and My List. Saved locally on every change and, when enabled, merged with
 * `.marquee/state.json` on the first source's share so every device in the house shares it.
 * No account, no cloud: the NAS is the sync point.
 */
class UserStateStore(
    dir: File,
    private val pool: SmbPool,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    private val dir = dir
    /** The profile whose state this is; see [switchTo]. */
    @Volatile var profileId: String = settings.current.activeProfile
        private set
    @Volatile private var local = localFile(profileId)
    private val _state = MutableStateFlow(local.read() ?: UserState())

    private fun localFile(id: String) = JsonFile(File(dir, if (id == Profile.MAIN) "state.json" else "state-$id.json"), UserState.serializer())
    private fun remotePath(id: String) = if (id == Profile.MAIN) REMOTE_PATH else ".marquee/state-$id.json"

    /**
     * Changes whose progress and My List this is. The old profile is saved and synced first; the new
     * one is loaded from this device, then merged with the NAS copy in the background.
     */
    suspend fun switchTo(id: String) {
        if (id == profileId) return
        pendingSync?.cancel()
        syncNow()
        withContext(Dispatchers.IO) {
            syncLock.withLock {
                localWriteLock.withLock {
                    local.write(_state.value)
                    profileId = id
                    local = localFile(id)
                    _state.value = local.read() ?: UserState()
                }
            }
        }
        scope.launch(Dispatchers.IO) { syncNow() }
    }
    val state: StateFlow<UserState> = _state.asStateFlow()

    private val syncLock = Mutex()
    private val localWriteLock = Mutex()
    private var pendingSync: Job? = null
    private val _lastSyncError = MutableStateFlow<String?>(null)
    val lastSyncError: StateFlow<String?> = _lastSyncError.asStateFlow()

    fun recordProgress(key: String, positionMs: Long, durationMs: Long, forceWatched: Boolean = false) {
        if (durationMs <= 0 && !forceWatched) return
        val watched = forceWatched || Rows.isWatched(positionMs, durationMs)
        val now = System.currentTimeMillis()
        val p = Progress(if (watched) 0 else positionMs, durationMs, now, watched)
        // Playing to the end also goes in the watch history (once per viewing).
        mutate { s -> History.afterProgress(s.copy(progress = s.progress + (key to p)), key, s.progress[key], p, now) }
    }

    fun setWatched(keys: List<String>, watched: Boolean) {
        val now = System.currentTimeMillis()
        mutate { s ->
            s.copy(progress = s.progress + keys.associateWith { k ->
                Progress(0, s.progress[k]?.durationMs ?: 0, now, watched)
            })
        }
    }

    fun removeFromHistory(id: String) = mutate { s -> History.remove(s, id, System.currentTimeMillis()) }

    fun setHidden(titleId: String, hidden: Boolean) = mutate { s ->
        s.copy(hidden = s.hidden + (titleId to Favorite(hidden, System.currentTimeMillis())))
    }

    fun unhideAll() = mutate { s ->
        val now = System.currentTimeMillis()
        s.copy(hidden = s.hidden.mapValues { Favorite(false, now) })
    }

    fun setIntro(key: String, startMs: Long?, endMs: Long?) = mutate { s ->
        val cur = s.intros[key]
        val start = startMs ?: cur?.startMs ?: 0L
        val end = endMs ?: cur?.endMs ?: 0L
        s.copy(intros = s.intros + (key to IntroMark(start, end, System.currentTimeMillis())))
    }

    fun clearIntro(key: String) = mutate { s -> s.copy(intros = s.intros - key) }

    fun dismissFromContinue(titleId: String) = mutate { s ->
        s.copy(dismissed = s.dismissed + (titleId to Favorite(true, System.currentTimeMillis())))
    }

    fun restoreToContinue(titleId: String) = mutate { s ->
        val previous = s.dismissed[titleId]?.updatedMs ?: 0L
        s.copy(dismissed = s.dismissed + (titleId to Favorite(false, maxOf(System.currentTimeMillis(), previous + 1))))
    }

    fun createCollection(name: String, firstTitleId: String?): String {
        val id = "user:" + java.util.UUID.randomUUID().toString().take(8)
        mutate { s -> s.copy(collections = s.collections + (id to CustomCollection(name.trim(), listOfNotNull(firstTitleId), System.currentTimeMillis()))) }
        return id
    }

    fun toggleInCollection(collectionId: String, titleId: String, name: String = "") = mutate { s ->
        // A TMDB collection gets its "added by you" entry the first time something is added to it.
        val c = s.collections[collectionId]?.takeIf { !it.deleted || collectionId.startsWith("tmdb:") }
            ?: if (collectionId.startsWith("tmdb:")) CustomCollection(name, emptyList(), 0) else return@mutate s
        val cc = c.copy(deleted = false)
        val ids = if (titleId in cc.titleIds) cc.titleIds - titleId else cc.titleIds + titleId
        s.copy(collections = s.collections + (collectionId to cc.copy(titleIds = ids, updatedMs = System.currentTimeMillis())))
    }

    fun renameCollection(collectionId: String, name: String) = mutate { s ->
        val c = s.collections[collectionId] ?: return@mutate s
        s.copy(collections = s.collections + (collectionId to c.copy(name = name.trim(), updatedMs = System.currentTimeMillis())))
    }

    /** Sets or clears ([poster]/[backdrop] = null) chosen artwork; a TMDB collection gets an entry for it if needed. */
    fun setCollectionArt(collectionId: String, name: String, poster: String?, backdrop: String?) = mutate { s ->
        val c = s.collections[collectionId]
            ?: if (collectionId.startsWith("tmdb:")) CustomCollection(name, emptyList(), 0) else return@mutate s
        s.copy(collections = s.collections + (collectionId to c.copy(poster = poster, backdrop = backdrop, updatedMs = System.currentTimeMillis())))
    }

    fun setCollectionOnHome(collectionId: String, onHome: Boolean) = mutate { s ->
        val c = s.collections[collectionId]?.takeIf { !it.deleted } ?: return@mutate s
        s.copy(collections = s.collections + (collectionId to c.copy(onHome = onHome, updatedMs = System.currentTimeMillis())))
    }

    fun deleteCollection(collectionId: String) = mutate { s ->
        val c = s.collections[collectionId] ?: return@mutate s
        s.copy(collections = s.collections + (collectionId to c.copy(deleted = true, titleIds = emptyList(), updatedMs = System.currentTimeMillis())))
    }

    fun toggleWanted(item: com.ronimus.marquee.model.Wanted) = mutate { s -> WantedList.toggle(s, item, System.currentTimeMillis()) }

    fun markArrived(items: List<com.ronimus.marquee.model.Wanted>) = mutate { s -> WantedList.markArrived(s, items, System.currentTimeMillis()) }

    fun toggleFavorite(titleId: String) = mutate { s ->
        s.copy(favorites = s.favorites + (titleId to Favorite(!s.isFavorite(titleId), System.currentTimeMillis())))
    }

    /** After a rename: move progress to the new file key and My List to the new title id. */
    fun migrate(oldKey: String, newKey: String, oldId: String, newId: String) {
        if (oldKey == newKey && oldId == newId) return
        migrateAll { s ->
            val progress = s.progress[oldKey]?.let { s.progress - oldKey + (newKey to it.copy(updatedMs = System.currentTimeMillis())) } ?: s.progress
            val fav = s.favorites[oldId]?.let { f ->
                val now = System.currentTimeMillis()
                s.favorites + (oldId to Favorite(false, now)) + (newId to f.copy(updatedMs = now))
            } ?: s.favorites
            History.rekey(s.copy(progress = progress, favorites = fav), System.currentTimeMillis()) { if (it == oldKey) newKey else null }
        }
    }

    /** A NAS share was renamed ("Movies" → "Media"): every file key under it moves to the new name. */
    fun migrateShare(oldShare: String, newShare: String) {
        val from = oldShare.lowercase() + "/"
        val to = newShare.lowercase() + "/"
        if (from == to) return
        migrateAll { s ->
            val now = System.currentTimeMillis()
            History.rekey(s.copy(progress = s.progress.entries.associate { (k, v) ->
                if (k.startsWith(from)) (to + k.removePrefix(from)) to v.copy(updatedMs = maxOf(v.updatedMs, now)) else k to v
            }), now) { k -> if (k.startsWith(from)) to + k.removePrefix(from) else null }
        }
    }

    /** Show rename: many episode keys change at once; the show id may change too. */
    fun migrateMany(keyMap: Map<String, String>, oldId: String, newId: String) {
        if (keyMap.isEmpty() && oldId == newId) return
        migrateAll { s ->
            val now = System.currentTimeMillis()
            val progress = s.progress.toMutableMap()
            keyMap.forEach { (old, new) -> progress.remove(old)?.let { progress[new] = it.copy(updatedMs = now) } }
            val fav = if (oldId != newId) s.favorites[oldId]?.let { f -> s.favorites + (oldId to Favorite(false, now)) + (newId to f.copy(updatedMs = now)) } ?: s.favorites else s.favorites
            History.rekey(s.copy(progress = progress, favorites = fav), now) { keyMap[it] }
        }
    }

    /**
     * A rename moves files, so every profile's progress must follow, not just this one's: the current
     * profile live, the others in their saved copy on this device and on the NAS.
     */
    private fun migrateAll(f: (UserState) -> UserState) {
        mutate(f)
        val others = settings.current.allProfiles.map { it.id }.filter { it != profileId }
        if (others.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            syncLock.withLock {
                val s = settings.current
                val target = s.sources.firstOrNull { it.type == com.ronimus.marquee.model.SourceType.SMB }
                for (id in others) {
                    runCatching {
                        val path = remotePath(id)
                        localWriteLock.withLock {
                            if (id == profileId) {
                                _state.update(f)
                                local.write(_state.value)
                            } else {
                                val file = localFile(id)
                                file.read()?.let { file.write(f(it)) }
                            }
                        }
                        if (s.syncViaNas && target != null) {
                            pool.updateRecord(target.host, target.share, path) { bytes ->
                                bytes?.let {
                                    val remote = JsonFile.JSON.decodeFromString(UserState.serializer(), it.decodeToString())
                                    JsonFile.JSON.encodeToString(UserState.serializer(), f(remote)).encodeToByteArray()
                                }
                            }
                        }
                    }.onFailure { Log.w(TAG, "couldn't move progress for profile $id", it) }
                }
            }
        }
    }

    private fun mutate(f: (UserState) -> UserState) {
        _state.update(f)
        val file = local
        // Write the latest state, but never into a profile we've since switched away from.
        scope.launch(Dispatchers.IO) {
            localWriteLock.withLock {
                if (local === file) file.write(_state.value)
            }
        }
        scheduleSync()
    }

    /** Debounced so scrubbing through a film doesn't hammer the NAS. */
    private fun scheduleSync() {
        pendingSync?.cancel()
        pendingSync = scope.launch(Dispatchers.IO) {
            delay(15_000)
            syncNow()
        }
    }

    suspend fun syncNow() = withContext(Dispatchers.IO) { syncLock.withLock {
        val s = settings.current
        val remotePath = remotePath(profileId)
        val target = s.sources.firstOrNull { it.type == com.ronimus.marquee.model.SourceType.SMB }
        if (!s.syncViaNas || target == null) return@withLock
        try {
            pool.updateRecord(target.host, target.share, remotePath) { bytes ->
                // Never replace a remote document we cannot decode.
                val remote = bytes?.let { JsonFile.JSON.decodeFromString(UserState.serializer(), it.decodeToString()) }
                if (remote != null) _state.update { StateMerge.merge(it, remote) }
                val snapshot = _state.value
                if (snapshot == remote) null
                else JsonFile.JSON.encodeToString(UserState.serializer(), snapshot).encodeToByteArray()
            }
            localWriteLock.withLock { local.write(_state.value) }
            _lastSyncError.value = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Read-only share or NAS offline: progress is still kept locally.
            Log.w(TAG, "NAS sync failed", e)
            _lastSyncError.value = e.message ?: e.javaClass.simpleName
        }
    } }

    companion object {
        private const val TAG = "UserStateStore"
        const val REMOTE_PATH = ".marquee/state.json"
    }
}
