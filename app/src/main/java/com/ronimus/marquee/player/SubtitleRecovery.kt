package com.ronimus.marquee.player

/** A sidecar is optional; only a confirmed failure of that exact source may remove it from playback.
 * This is session state, never a change to the library, media files or saved subtitle selection. */
internal class SubtitleRecovery(private val maxAttemptsPerVideo: Int = 3) {
    init { require(maxAttemptsPerVideo > 0) }
    data class Source(val id: String, val uri: String)
    private val excluded = mutableMapOf<String, MutableSet<String>>()

    fun excludedFor(videoKey: String): Set<String> = excluded[videoKey]?.toSet().orEmpty()

    /** Match a single configured subtitle URI. Never infer a subtitle error from a generic IO code. */
    fun excludeFailed(videoKey: String, failedUri: String?, sources: List<Source>): String? {
        if (failedUri == null) return null
        val id = sources.filter { it.uri == failedUri }.singleOrNull()?.id?.takeIf { it.isNotBlank() } ?: return null
        val skipped = excluded.getOrPut(videoKey) { mutableSetOf() }
        if (skipped.size >= maxAttemptsPerVideo || !skipped.add(id)) return null
        return id
    }

    /** Explicit retry after a successful folder refresh; other episodes remain untouched. */
    fun retry(videoKey: String) { excluded.remove(videoKey) }
}

/** Link parser/load errors to a URI using the actual exception instance, not a stale "last error". */
internal class SourceFailureEvidence(private val capacity: Int = 16) {
    init { require(capacity > 0) }
    private data class Failure(val videoKey: String, val uri: String, val error: Throwable)
    private val failures = ArrayDeque<Failure>()

    fun record(videoKey: String, uri: String, error: Throwable) {
        if (failures.size >= capacity) failures.removeFirst()
        failures.addLast(Failure(videoKey, uri, error))
    }

    fun matchingUri(videoKey: String, error: Throwable): String? {
        val causes = causeChain(error)
        // A shared cause is evidence only if it identifies one URI, not concurrent sources.
        return failures.filter { it.videoKey == videoKey &&
            causeChain(it.error).any { candidate -> causes.any { it === candidate } } }
            .map { it.uri }.distinct().singleOrNull()
    }

    companion object {
        fun causeChain(error: Throwable): List<Throwable> {
            val causes = mutableListOf<Throwable>()
            var next: Throwable? = error
            while (causes.size < 32) {
                val current = next ?: break
                if (causes.any { it === current }) break
                causes.add(current)
                next = current.cause
            }
            return causes
        }
    }
}

/** No NAS fetches for an offline video, including newly discovered library sidecars. */
internal fun <T> eligibleSidecars(
    paths: List<T>, offlineVideo: Boolean, hasLocalCopy: (T) -> Boolean, excluded: (T) -> Boolean,
): List<T> = paths.filter { !excluded(it) && (!offlineVideo || hasLocalCopy(it)) }
