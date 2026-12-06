package com.mtolba.printerhubpro.camera

/**
 * Row 52.11: the one place a suggested model becomes a confirmed model.
 *
 * [ModelIdentificationSession] already carried the rule - a model is confirmed only when the user picked
 * one of the candidates the screen showed, and a near model's picture is never offered as the exact
 * model's picture - but nothing in the app called it: the photo screen sent the picked name straight to
 * the binder, so the host would bind any name it was handed. This is the caller. The bridge op
 * `bindPrinterModel` runs the gate before it writes, so the rule holds on the host, not only in the sheet.
 *
 * The write itself stays where it was, in [com.mtolba.printerhubpro.repo.PrinterModelBinder], so the
 * read-back that proves the model was saved is unchanged. The gate records the link it approved; the
 * outcome carries it, and the caller binds exactly that model.
 */
object ModelConfirmGate {

    /** One candidate exactly as the screen displayed it. [confidence] is what the matcher reported. */
    data class Shown(
        val modelId: String,
        val name: String = modelId,
        val confidence: Float,
        /** The catalog picture for this model, when there is one. */
        val imageId: String? = null,
        /** False when the picture belongs to a near model, so it must not be shown as this model's. */
        val imageIsExactModel: Boolean = false
    )

    sealed class Outcome {
        /** The user picked a candidate the screen showed. [imageForComponentView] may still be null. */
        data class Linked(val deviceId: String, val modelId: String, val imageForComponentView: String?) : Outcome()

        /** The picked model was not one of the candidates shown. */
        object NotACandidate : Outcome()

        /** The screen showed nothing, so there is nothing a user could have confirmed. */
        object NothingWasShown : Outcome()
    }

    private class RecordingStore : DeviceModelStore {
        val links = mutableListOf<Triple<String, String, String?>>()
        override fun link(deviceId: String, modelId: String, imageId: String?) {
            links += Triple(deviceId, modelId, imageId)
        }
    }

    /**
     * The decision. [shown] is the candidate list the screen displayed, in any order; the session keeps the
     * best three by confidence, so a fourth name cannot be confirmed even if the screen somehow offered it.
     */
    fun confirm(deviceId: String, chosenModelId: String, shown: List<Shown>): Outcome {
        if (shown.isEmpty()) return Outcome.NothingWasShown
        val session = ModelIdentificationSession(
            deviceId,
            shown.map {
                ModelCandidate(
                    modelId = it.modelId,
                    name = it.name,
                    confidence = it.confidence,
                    imageId = it.imageId,
                    imageIsExactModel = it.imageIsExactModel
                )
            }
        )
        val store = RecordingStore()
        return when (val r = session.confirm(chosenModelId, store)) {
            is ConfirmResult.Linked -> Outcome.Linked(r.deviceId, r.modelId, r.imageForComponentView)
            ConfirmResult.NotACandidate -> Outcome.NotACandidate
        }
    }
}
