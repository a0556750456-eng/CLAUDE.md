package com.manul.lock.security.nfc

import android.app.Activity
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.Ndef
import java.nio.charset.Charset

/**
 * Foreground reader for NTAG 424 DNA SUN taps.
 *
 * Reader mode is enabled only while the NFC screen is in the foreground and
 * the user explicitly asked to tap, and disabled immediately afterwards.
 * There is no background/intent tag handling: a tag waved at the phone
 * outside this flow does nothing.
 *
 * The tag's UID ([Tag.getId]) is deliberately never read as an identity:
 * it is public and cloneable. Only the dynamic SUN parameters mirrored
 * into the NDEF URI are forwarded, and only the server can verify them.
 * Static NDEF content (text, fixed URL/code) and non-Type-4 tags are
 * rejected here, before any network call.
 */
internal class Ntag424SunReader(private val activity: Activity) {

    sealed interface TapResult {
        data class Sun(val payload: NfcSunPayload) : TapResult
        data class Rejected(val reason: NfcRejection) : TapResult
    }

    private val adapter: NfcAdapter? = NfcAdapter.getDefaultAdapter(activity)

    val isHardwarePresent: Boolean get() = adapter != null
    val isEnabled: Boolean get() = adapter?.isEnabled == true

    /**
     * Starts listening. [onTap] is called on a binder thread; the caller
     * must hop to the main thread for UI and must call [stop] after the
     * first tap (success or rejection) so one tap = one verify attempt.
     * Returns false if NFC is unavailable/off.
     */
    fun start(onTap: (TapResult) -> Unit): Boolean {
        val nfc = adapter ?: return false
        if (!nfc.isEnabled) return false
        nfc.enableReaderMode(
            activity,
            { tag -> onTap(readTag(tag)) },
            NfcAdapter.FLAG_READER_NFC_A or
                NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
            null,
        )
        return true
    }

    fun stop() {
        runCatching { adapter?.disableReaderMode(activity) }
    }

    private fun readTag(tag: Tag): TapResult {
        // NTAG 424 DNA is ISO 14443-4 (IsoDep) with an NDEF application.
        // MIFARE Classic/Ultralight/NTAG21x static tags end here.
        val techs = tag.techList.orEmpty().toSet()
        if (IsoDep::class.java.name !in techs && Ndef::class.java.name !in techs) {
            return TapResult.Rejected(NfcRejection.UNSUPPORTED_TAG)
        }
        val ndef = Ndef.get(tag) ?: return TapResult.Rejected(NfcRejection.NO_NDEF)
        val message: NdefMessage? = runCatching {
            ndef.connect()
            try {
                ndef.ndefMessage
            } finally {
                runCatching { ndef.close() }
            }
        }.getOrNull() ?: ndef.cachedNdefMessage
        val records = message?.records.orEmpty()
        if (records.isEmpty()) return TapResult.Rejected(NfcRejection.NO_NDEF)

        for (record in records) {
            val uri = decodeUriRecord(record) ?: continue
            return when (val parsed = NfcSunParser.parseMirroredUri(uri)) {
                is NfcSunParseResult.Ok -> TapResult.Sun(parsed.payload)
                is NfcSunParseResult.Rejected -> TapResult.Rejected(parsed.reason)
            }
        }
        // NDEF present but no URI record (e.g. static text/code): refuse.
        return TapResult.Rejected(NfcRejection.STATIC_CONTENT)
    }

    private fun decodeUriRecord(record: NdefRecord): String? {
        return when {
            record.tnf == NdefRecord.TNF_WELL_KNOWN &&
                record.type.contentEquals(NdefRecord.RTD_URI) -> {
                val payload = record.payload
                if (payload.isEmpty()) return null
                val prefix = URI_PREFIXES.getOrElse(payload[0].toInt() and 0xFF) { "" }
                prefix + String(payload, 1, payload.size - 1, Charset.forName("UTF-8"))
            }
            record.tnf == NdefRecord.TNF_ABSOLUTE_URI -> {
                String(record.type, Charset.forName("UTF-8"))
            }
            else -> null
        }
    }

    private companion object {
        // NDEF URI record prefix table (NFC Forum RTD_URI).
        val URI_PREFIXES = arrayOf(
            "", "http://www.", "https://www.", "http://", "https://",
            "tel:", "mailto:", "ftp://anonymous:anonymous@", "ftp://ftp.",
            "ftps://", "sftp://", "smb://", "nfs://", "ftp://", "dav://",
            "news:", "telnet://", "imap:", "rtsp://", "urn:", "pop:",
            "sip:", "sips:", "tftp:", "btspp://", "btl2cap://", "btgoep://",
            "tcpobex://", "irdaobex://", "file://", "urn:epc:id:",
            "urn:epc:tag:", "urn:epc:pat:", "urn:epc:raw:", "urn:epc:",
            "urn:nfc:",
        )
    }
}
