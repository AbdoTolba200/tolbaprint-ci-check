package com.mtolba.printerhubpro.printing

/**
 * 10.3 Error Classification. One class per failure, and one answer to "may the app send again by
 * itself": only when nothing can have reached the printer. An outcome that may have printed is
 * UNCERTAIN_OUTCOME and is never resent automatically.
 */
enum class PrintErrorClass(val autoRetrySafe: Boolean, val labelAr: String) {
    UNREACHABLE(true, "الطابعة غير قابلة للوصول"),
    CONNECTION_REFUSED(true, "الطابعة رفضت الاتصال"),
    TIMEOUT_BEFORE_SEND(true, "انتهت المهلة قبل إرسال أي بيانات"),
    UNCERTAIN_OUTCOME(false, "نتيجة الإرسال غير مؤكدة؛ قد تكون الصفحات طُبعت"),
    PRINTER_REJECTED(false, "الطابعة رفضت المهمة"),
    UNSUPPORTED(false, "غير مدعوم في هذه الطابعة"),
    PRINTER_CONDITION(false, "حالة في الطابعة تمنع الطباعة"),
    SECURITY(false, "فشل الاتصال الآمن"),
    CANCELED_BY_USER(false, "ألغاها المستخدم"),
    /** 50.13.a: a cancel that stopped the send after part of the job was already on the wire. */
    CANCELED_AFTER_DATA(false, "أُلغي بعد إرسال جزء من البيانات؛ قد تكون صفحات طُبعت"),
    UNKNOWN(false, "سبب غير معروف")
}

object PrintErrorClassifier {
    /**
     * [dataMayHaveBeenSent] is true once any byte of the job left the app. A timeout or a dropped
     * connection after that point is uncertain, never a reason to resend.
     */
    fun classify(error: Throwable?, message: String? = null, dataMayHaveBeenSent: Boolean = false): PrintErrorClass {
        val text = (message ?: error?.message ?: "").lowercase()
        val name = error?.javaClass?.simpleName.orEmpty()
        return when {
            error is PrintCanceledAfterDataSignal -> PrintErrorClass.CANCELED_AFTER_DATA
            error is PrintJobCanceledSignal -> PrintErrorClass.CANCELED_BY_USER
            error is PrintOutcomeUncertainException -> PrintErrorClass.UNCERTAIN_OUTCOME
            "uncertain" in text -> PrintErrorClass.UNCERTAIN_OUTCOME
            name.contains("SSL") || name.contains("Certificate") || "handshake" in text || "certificate" in text -> PrintErrorClass.SECURITY
            name.contains("UnknownHost") || name.contains("NoRouteToHost") || "unreachable" in text || "no route" in text ->
                if (dataMayHaveBeenSent) PrintErrorClass.UNCERTAIN_OUTCOME else PrintErrorClass.UNREACHABLE
            "refused" in text -> if (dataMayHaveBeenSent) PrintErrorClass.UNCERTAIN_OUTCOME else PrintErrorClass.CONNECTION_REFUSED
            name.contains("Timeout") || "timed out" in text || "timeout" in text ->
                if (dataMayHaveBeenSent) PrintErrorClass.UNCERTAIN_OUTCOME else PrintErrorClass.TIMEOUT_BEFORE_SEND
            "connection reset" in text || "broken pipe" in text || "unexpected end" in text ->
                if (dataMayHaveBeenSent) PrintErrorClass.UNCERTAIN_OUTCOME else PrintErrorClass.UNREACHABLE
            "not supported" in text || "unsupported" in text || error is UnsupportedOperationException -> PrintErrorClass.UNSUPPORTED
            "out of paper" in text || "jam" in text || "offline" in text || "door open" in text || "out of toner" in text -> PrintErrorClass.PRINTER_CONDITION
            "client-error" in text || "server-error" in text || "rejected" in text || "status 4" in text || "status 5" in text -> PrintErrorClass.PRINTER_REJECTED
            else -> PrintErrorClass.UNKNOWN
        }
    }
}
