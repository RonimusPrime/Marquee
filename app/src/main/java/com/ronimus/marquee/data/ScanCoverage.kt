package com.ronimus.marquee.data

import com.ronimus.marquee.model.Source
import com.ronimus.marquee.model.SourceType
import com.ronimus.marquee.model.VideoFile

/**
 * A failed listing is not evidence of deletion. Retain earlier files only in unreadable
 * directory trees of the still-configured source. Successful siblings are authoritative.
 */
internal class ScanCoverage {
    private data class Gap(val source: Source, val directory: String)
    private val gaps = mutableListOf<Gap>()
    val incomplete: Boolean get() = gaps.isNotEmpty()

    fun mark(source: Source, directory: String) {
        val path = clean(directory)
        if (gaps.any { it.source.id == source.id && within(path, it.directory, source) }) return
        gaps.removeAll { it.source.id == source.id && within(it.directory, path, source) }
        gaps += Gap(source, path)
    }

    fun complete(source: Source) = gaps.none { it.source.id == source.id }

    /** Return the current source definition so retained files can follow a NAS address change. */
    fun retainedSource(file: VideoFile): Source? = sourceFor(file.sourceId, file.share, file.path)

    fun unreadable(sourceId: String, share: String, path: String): Boolean =
        sourceFor(sourceId, share, path) != null

    private fun sourceFor(sourceId: String, share: String, path: String): Source? = gaps.firstOrNull { gap ->
        gap.source.id == sourceId &&
            gap.source.share.equals(share, ignoreCase = gap.source.type == SourceType.SMB) &&
            within(path, gap.directory, gap.source) &&
            within(path, gap.source.path, gap.source)
    }?.source

    private fun clean(path: String) = path.replace('\\', '/').trim('/')

    private fun within(path: String, folder: String, source: Source): Boolean {
        val p = clean(path)
        val root = clean(folder)
        val ignoreCase = source.type == SourceType.SMB
        return root.isEmpty() || p.equals(root, ignoreCase) || p.startsWith("$root/", ignoreCase)
    }
}
