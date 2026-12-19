package com.manul.lock.security.nfc

import android.app.Activity
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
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
 * The dynamic SUN parameters mirrored
 * into the NDEF URI are forwarded, and only the server can verify them.
 * Static NDEF content (text, fixed URL/code) is rejected here, before any
 * network call. A card with no NDEF application at all (payment card,
 * Rav-Kav, other ISO14443 cards — most of them IsoDep) is reported as an
 * ordinary card by UID; whether that UID opens anything is the caller's
 * decision (registered cards only, kiosk/app-lock gates only).
 */
internal class Ntag424SunReader(private val activity: Activity) {

    sealed interface TapResult {
        data class Sun(val payload: NfcSunPayload) : TapResult

        /**
         * Ordinary card (Rav-Kav, payment card, ...): no SUN payload,
         * only the public card ID. Callers may accept it ONLY if the
         * owner explicitly registered this card (see PlainNfcCardStore)
         * after the cloneability warning; otherwise reject.
         */
        data class PlainCard(val uid: ByteArray) : TapResult {
            override fun equals(other: Any?): Boolean =
                other is PlainCard && uid.contentEquals(other.uid)
            override fun hashCode(): Int = uid.contentHashCode()
        }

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
                NfcAdapter.FLAG_READER_NFC_F or
                NfcAdapter.FLAG_READER_NFC_V or
                NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
            null,
        )
        return true
    }

    fun stop() {
        runCatching { adapter?.disableReaderMode(activity) }
    }

    private fun readTag(tag: Tag): TapResult {
        // The dividing line is the NDEF application, not IsoDep: payment
        // cards and Rav-Kav are IsoDep (ISO 14443-4) with no NDEF, and
        // they must reach the ordinary-card path by UID. An NTAG 424 DNA
        // SUN tag always carries NDEF, so a tag WITH Ndef whose SUN
        // content cannot be read or parsed is rejected outright below:
        // falling back to its plain UID would downgrade a secure tag
        // (or a crafted look-alike) to the cloneable-card path.
        val techs = tag.techList.orEmpty().toSet()
        if (Ndef::class.java.name !in techs) {
            return plainCardOrReject(tag)
        }
        val ndef = Ndef.get(tag) ?: return TapResult.Rejected(NfcRejection.NO_NDEF)
        // Live read only. The cached NDEF message is a stale copy from a
        // previous tap; accepting it would replay an old SUN payload (and
        // could resurrect a revoked tag's last mirror). No cache fallback.
        val message: NdefMessage? = runCatching {
            ndef.connect()
            try {
                ndef.ndefMessage
            } finally {
                runCatching { ndef.close() }
            }
        }.getOrNull()
        val records = message?.records.orEmpty()
        if (records.isEmpty()) return TapResult.Rejected(NfcRejection.NO_NDEF)

        val uris = records.mapNotNull { decodeUriRecord(it) }
        if (uris.isEmpty()) return TapResult.Rejected(NfcRejection.STATIC_CONTENT)
        // More than one URI record is ambiguous: refuse rather than pick
        // whichever parses (a static decoy next to a SUN mirror, or two
        // SUN mirrors, must never be guessed between).
        if (uris.size > 1) return TapResult.Rejected(NfcRejection.MALFORMED_SUN)
        return when (val parsed = NfcSunParser.parseMirroredUri(uris.single())) {
            is NfcSunParseResult.Ok -> TapResult.Sun(parsed.payload)
            is NfcSunParseResult.Rejected -> TapResult.Rejected(parsed.reason)
        }
    }

    private fun plainCardOrReject(tag: Tag): TapResult {
        val uid = tag.id
        return if (uid != null && uid.size in 4..16) {
            // Copy: the system-owned array must not be mutated under us.
            TapResult.PlainCard(uid.copyOf())
        } else {
            TapResult.Rejected(NfcRejection.UNSUPPORTED_TAG)
        }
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
