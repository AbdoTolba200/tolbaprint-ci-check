package com.mtolba.printerhubpro.core

/**
 * 51.57: the words for the sweep notice, in the language the Compose screens speak.
 *
 * The engine sends a key now ([com.mtolba.printerhubpro.nativecore.RustNetBridge.NetworkTrustEvaluation.scanNoticeKey]),
 * not a sentence. The Flutter screens word the same key from their own table in whichever language they are
 * showing; these are the Compose screens, which are Arabic, and they must not fall back to a key on screen.
 *
 * The number in the sentence is the cap the sweep is held to, substituted at render time, so the sentence cannot
 * promise a bound the sweep does not keep. That is stronger than the old pin, which compared a hardcoded sentence
 * against the cap and could only catch the drift after someone edited one of them.
 */
object ScanNoticeWords {

    const val SCAN_NOTICE = "SCAN_NOTICE"

    /** The notice for [key], or empty when this build has no words for it - and empty blocks the scan. */
    fun text(key: String, maxHosts: Int): String = when (key.trim()) {
        SCAN_NOTICE ->
            "سيفحص التطبيق الأجهزة على شبكتك المحلية (حتى $maxHosts عنوانًا) للبحث عن الطابعات. " +
                "لا يُرسل أي شيء إلى الإنترنت."
        else -> ""
    }
}
