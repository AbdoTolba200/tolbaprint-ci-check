package com.mtolba.printerhubpro.brain.cloud

import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.DecisionProvider
import com.mtolba.printerhubpro.brain.MemoryExample

/**
 * Third provider in the router. Abstains (null) on every gate failure, so the router falls back to
 * rules or the on-device model. The result is a candidate only: the router passes it through the
 * suggestion gate before anything is shown, and rejects a result whose source is not CLOUD.
 *
 * [examples] are ignored on purpose: memory examples never go to the cloud. The payload is built
 * only by [toCloudFields] and checked again by the allow-list inside [CloudGateway].
 */
class CloudProvider(
    private val gateway: CloudGateway,
    private val parser: CloudResultParser = CloudAnswerParser
) : DecisionProvider {

    override val source: BrainSource = BrainSource.CLOUD

    override suspend fun decide(request: BrainRequest, examples: List<MemoryExample>): BrainResult? {
        val task = request.toCloudFields() ?: return null
        val outcome = gateway.call(task.taskId, task.fields)
        val candidate = outcome as? GatewayOutcome.Candidate ?: return null
        return runCatching { parser.parse(request, candidate.text) }.getOrNull()
    }
}
