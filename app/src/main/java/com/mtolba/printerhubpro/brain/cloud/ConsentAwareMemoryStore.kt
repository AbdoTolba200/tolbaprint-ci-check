package com.mtolba.printerhubpro.brain.cloud

import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.ConsentStore
import com.mtolba.printerhubpro.brain.MemoryExample
import com.mtolba.printerhubpro.brain.MemoryStore

/**
 * The one accept path is BrainRouter.onAccepted: the router checks the answer is CLOUD and passes
 * the gate again, then calls recordAccepted. This wrapper adds the last check, at write time: the
 * consent must still be valid (a revoke, a provider change or a version bump after the answer was
 * shown means nothing is stored). Wrap the memory store given to the router with it.
 *
 * The controller calls router.onAccepted only when the user applied the suggestion unchanged
 * (a user edit is learned through the normal history path, not as a cloud answer).
 */
class ConsentAwareMemoryStore(
    private val delegate: MemoryStore,
    private val consent: ConsentStore
) : MemoryStore {

    override suspend fun examples(request: BrainRequest, limit: Int): List<MemoryExample> =
        delegate.examples(request, limit)

    override suspend fun recordAccepted(request: BrainRequest, result: BrainResult) {
        if (result.meta.source != BrainSource.CLOUD) return
        val allowed = runCatching { consent.isCloudAllowed() }.getOrDefault(false)
        if (!allowed) return
        delegate.recordAccepted(request, result)
    }
}
