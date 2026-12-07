package com.mtolba.printerhubpro.scan

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job

/**
 * 16a16: the scan's cancel request, made real.
 *
 * The transport checks a flag per 16 KB chunk (see [ScanCopy]), and until this existed nothing ever
 * set one: the only production caller passed no `cancelled` at all, so it was `{ false }`, and an
 * interrupt cannot unblock a thread waiting in a socket read. A scan the user stopped kept reading
 * to the end of the page and then reported the page as complete.
 *
 * The flag is set when the job that owns the scan completes, which is what a cancelled coroutine, a
 * screen going away or the activity stopping all do. The read loop then stops at the next chunk and
 * deletes the partial page, so a stop is felt inside one chunk rather than at the end of the page.
 */
object ScanCancellation {

    /**
     * A cancel flag for one scan, set when [job] completes for any reason.
     *
     * The job is required, not optional: a scan with no job has nothing that could ever stop it, and
     * that is the state this replaces. The caller passes the coroutine's own job.
     */
    fun flagFor(job: Job): AtomicBoolean {
        val flag = AtomicBoolean(false)
        job.invokeOnCompletion { flag.set(true) }
        return flag
    }
}
