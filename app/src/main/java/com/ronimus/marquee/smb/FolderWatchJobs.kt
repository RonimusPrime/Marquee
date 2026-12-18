package com.ronimus.marquee.smb

import com.ronimus.marquee.model.Source
import com.ronimus.marquee.model.SourceType
import kotlinx.coroutines.Job

/** Tracks one live monitor per source, including the credentials metadata and path it started with. */
internal class FolderWatchJobs(private val launchWatch: (Source) -> Job) {
    private data class Watch(val source: Source, val job: Job)
    private val jobs = HashMap<String, Watch>()

    @Synchronized
    fun watch(sources: List<Source>) {
        val wanted = sources.filter { it.type == SourceType.SMB }.associateBy { it.id }
        (jobs.keys - wanted.keys).forEach { jobs.remove(it)?.job?.cancel() }
        wanted.forEach { (id, src) ->
            val active = jobs[id]
            if (active == null || active.source != src || !active.job.isActive) {
                active?.job?.cancel()
                start(src)
            }
        }
    }

    /** Password-only changes may not change Source; restart the currently active watches for this host. */
    @Synchronized
    fun refresh(host: String) {
        jobs.values.filter { it.source.host.equals(host, true) }.toList().forEach {
            it.job.cancel()
            start(it.source)
        }
    }

    private fun start(src: Source) {
        val job = launchWatch(src)
        jobs[src.id] = Watch(src, job)
        job.start()
    }

    @Synchronized
    fun stopAll() {
        jobs.values.forEach { it.job.cancel() }
        jobs.clear()
    }
}
