package com.mtolba.printerhubpro.ai

/**
 * Short, fixed messages for provider failures.
 *
 * A provider's own error body is never shown or logged. Several providers echo part of the key
 * that was sent in a 401 body, and a diagnostics export is a file the user can share, so the
 * status code picks the message and [AiAuditLogger] keeps only a coarse class for the log.
 */
object AiProviderErrors {

    fun messageFor(status: Int): String = when {
        status == 401 || status == 403 -> "رفض المزوّد المفتاح أو الصلاحية."
        status == 404 -> "المزوّد لا يعرف هذا المسار أو هذا الطراز."
        status == 429 -> "المزوّد يحدّ عدد الطلبات الآن."
        status in 400..499 -> "رفض المزوّد الطلب."
        status in 500..599 -> "خطأ من جهة المزوّد."
        else -> "تعذّر الوصول إلى المزوّد."
    }
}
