package com.mtolba.printerhubpro.intake

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef

/**
 * Row 3.1: reader mode for the foreground Activity. Reader mode needs an Activity and only
 * works while it is in the foreground, so [stop] must be called from onPause.
 *
 * Answers are the codes the UI shows honestly: NO_NFC_HARDWARE, NFC_DISABLED, LISTENING.
 */
class NfcTagListener(
    private val activity: Activity,
    private val onTag: (NfcTagContent) -> Unit,
) {
    private var listening = false

    fun start(): String {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return NO_HARDWARE
        if (!adapter.isEnabled) return DISABLED
        if (listening) return LISTENING
        adapter.enableReaderMode(
            activity,
            { tag -> handle(tag) },
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or
                NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
            null,
        )
        listening = true
        return LISTENING
    }

    fun stop() {
        if (!listening) return
        listening = false
        runCatching { NfcAdapter.getDefaultAdapter(activity)?.disableReaderMode(activity) }
    }

    private fun handle(tag: Tag) {
        val ndef = Ndef.get(tag) ?: return
        val message = try {
            ndef.connect()
            ndef.ndefMessage ?: ndef.cachedNdefMessage
        } catch (_: Exception) {
            ndef.cachedNdefMessage
        } finally {
            runCatching { ndef.close() }
        } ?: return
        val content = NfcNdefDecoder.decode(
            message.records.map { NdefRecordData(it.tnf.toInt(), it.type, it.payload) },
        )
        activity.runOnUiThread { onTag(content) }
    }

    companion object {
        const val LISTENING = "LISTENING"
        const val NO_HARDWARE = "NO_NFC_HARDWARE"
        const val DISABLED = "NFC_DISABLED"
    }
}
