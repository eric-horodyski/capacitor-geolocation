package com.capacitorjs.plugins.geolocation

import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks the coroutine [Job] collecting each active watch, keyed by watch id.
 * Safe to use from the plugin thread and the main thread at the same time.
 */
internal class WatchJobs {

    private val jobs = ConcurrentHashMap<String, Job>()

    val size: Int
        get() = jobs.size

    operator fun contains(id: String): Boolean = jobs.containsKey(id)

    /**
     * Stores [job] under [id]. The entry is removed when that exact job completes for any reason.
     * The completion handler is installed after inserting, so an already completed job leaves no entry.
     * @param id the watch id
     * @param job the coroutine job collecting the watch
     */
    fun register(id: String, job: Job) {
        jobs[id] = job
        job.invokeOnCompletion { jobs.remove(id, job) }
    }

    /**
     * Removes and cancels the job stored under [id], if any.
     * @param id the watch id
     */
    fun cancel(id: String) {
        jobs.remove(id)?.cancel()
    }
}
