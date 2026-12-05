package com.mtolba.printerhubpro.camera

/** One visual match. [imageIsExactModel] is false when the stored image belongs to a near model. */
data class ModelCandidate(
    val modelId: String,
    val name: String,
    val confidence: Float,
    val imageId: String?,
    val imageIsExactModel: Boolean
)

/** Where a confirmed model is stored against a device on the network. */
interface DeviceModelStore {
    fun link(deviceId: String, modelId: String, imageId: String?)
}

sealed class ConfirmResult {
    data class Linked(val deviceId: String, val modelId: String, val imageForComponentView: String?) : ConfirmResult()
    object NotACandidate : ConfirmResult()
}

/**
 * Row 52.11 (section 52, group 2: model from photo): the best three candidates with a confidence each. Nothing here is a confirmed model
 * until [confirm] is called with the user's choice, however high the confidence is.
 */
class ModelIdentificationSession(
    private val deviceId: String,
    scored: List<ModelCandidate>
) {
    val candidates: List<ModelCandidate> = scored
        .map { it.copy(confidence = it.confidence.coerceIn(0f, 1f)) }
        .sortedByDescending { it.confidence }
        .take(MAX_CANDIDATES)

    /** Always false until the user confirms; the UI must label candidates as suggestions. */
    var confirmedModelId: String? = null
        private set

    fun confirm(modelId: String, store: DeviceModelStore): ConfirmResult {
        val chosen = candidates.firstOrNull { it.modelId == modelId } ?: return ConfirmResult.NotACandidate
        // A near model's picture is never offered as the exact model's picture.
        val image = chosen.imageId?.takeIf { chosen.imageIsExactModel }
        store.link(deviceId, chosen.modelId, image)
        confirmedModelId = chosen.modelId
        return ConfirmResult.Linked(deviceId, chosen.modelId, image)
    }

    companion object {
        const val MAX_CANDIDATES = 3
    }
}
