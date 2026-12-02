package com.capacitorjs.plugins.geolocation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchJobsTest {

    @Test
    fun cancel_cancelsRunningJobAndRemovesEntry() = runBlocking {
        val watchJobs = WatchJobs()
        val job = launch { awaitCancellation() }
        watchJobs.register("watch", job)
        assertTrue("watch" in watchJobs)

        watchJobs.cancel("watch")
        job.join()

        assertTrue(job.isCancelled)
        assertFalse("watch" in watchJobs)
        assertEquals(0, watchJobs.size)
    }

    @Test
    fun entryIsRemovedWhenJobCompletesNormally() = runBlocking {
        val watchJobs = WatchJobs()
        val finish = CompletableDeferred<Unit>()
        val job = launch { finish.await() }
        watchJobs.register("watch", job)
        assertTrue("watch" in watchJobs)

        finish.complete(Unit)
        job.join()

        assertFalse(job.isCancelled)
        assertFalse("watch" in watchJobs)
    }

    @Test
    fun entryIsRemovedWhenJobFails() = runBlocking {
        val watchJobs = WatchJobs()
        val job = Job()
        watchJobs.register("watch", job)
        assertTrue("watch" in watchJobs)

        job.completeExceptionally(IllegalStateException("boom"))
        job.join()

        assertFalse("watch" in watchJobs)
    }

    @Test
    fun entryIsNotLeftForAlreadyCompletedJob() {
        val watchJobs = WatchJobs()
        val job = Job().apply { complete() }

        watchJobs.register("watch", job)

        assertFalse("watch" in watchJobs)
    }

    @Test
    fun cancel_unknownIdDoesNothing() {
        val watchJobs = WatchJobs()
        val job = Job()
        watchJobs.register("watch", job)

        watchJobs.cancel("unknown")

        assertFalse(job.isCancelled)
        assertTrue("watch" in watchJobs)
        assertEquals(1, watchJobs.size)
        job.cancel()
    }

    @Test
    fun completionOfReplacedJobDoesNotRemoveNewEntry() = runBlocking {
        val watchJobs = WatchJobs()
        val oldJob = Job()
        val newJob = Job()
        watchJobs.register("watch", oldJob)
        watchJobs.register("watch", newJob)

        oldJob.complete()
        oldJob.join()

        assertTrue("watch" in watchJobs)
        watchJobs.cancel("watch")
        assertTrue(newJob.isCancelled)
        assertFalse("watch" in watchJobs)
    }
}
