package com.manul.lock.security.nfc

import android.content.SharedPreferences
import java.security.MessageDigest

/**
 * Registered ordinary NFC cards (Rav-Kav, payment card, any ISO14443 card)
 * recognised by card ID (UID) only.
 *
 * SECURITY WARNING — this is deliberately weaker than the NTAG 424 DNA
 * SUN path: a UID is public, fixed, and cloneable. Anyone who reads the
 * card once (or emulates its UID) can unlock exactly like the real card.
 * It exists only because the owner asked for everyday cards to work; it
 * must only be enrolled after master-password verification and an
 * explicit warning confirmation, and the UI must keep saying so.
 *
 * Only a SHA-256 hash of the UID is stored, never the UID itself, so the
 * preferences file does not hand out a ready-to-clone identifier.
 * Note: some payment cards present a random UID per tap; those simply
 * will not match on the next tap and cannot be used this way.
 */
internal class PlainNfcCardStore(private val preferences: SharedPreferences) {

    internal data class Card(val uidHash: String, val name: String, val addedAtEpochMs: Long)

    /** Why registration did or did not happen; the UI shows the reason. */
    internal enum class RegisterResult {
        REGISTERED, ALREADY_REGISTERED, INVALID_UID, LIMIT_REACHED, SAVE_FAILED,
    }

    fun cards(): List<Card> =
        runCatching { preferences.getStringSet(KEY, emptySet()) }.getOrNull().orEmpty()
            .mapNotNull { entry ->
                val parts = entry.split('|', limit = 3)
                val hash = parts.getOrNull(0).orEmpty()
                if (parts.size < 2 || hash.length != 64 ||
                    hash.any { it !in '0'..'9' && it !in 'a'..'f' }
                ) {
                    null
                } else {
                    Card(
                        hash,
                        parts[1].trim().ifBlank { "NFC" },
                        (parts.getOrNull(2)?.toLongOrNull() ?: 0L).coerceAtLeast(0L),
                    )
                }
            }
            .distinctBy { it.uidHash }
            .sortedBy { it.addedAtEpochMs }

    fun isRegistered(uid: ByteArray): Boolean {
        if (uid.isEmpty()) return false
        val hash = hashUid(uid)
        return cards().any { MessageDigest.isEqual(it.uidHash.toByteArray(), hash.toByteArray()) }
    }

    fun register(uid: ByteArray, name: String): RegisterResult {
        // Real card UIDs are 4, 7 or 10 bytes; anything far outside that
        // is not a card ID this store should ever match against.
        if (uid.size !in 4..16) return RegisterResult.INVALID_UID
        if (isRegistered(uid)) return RegisterResult.ALREADY_REGISTERED
        if (cards().size >= MAX_CARDS) return RegisterResult.LIMIT_REACHED
        val cleanName = name.map { if (it == '|' || it.isISOControl()) ' ' else it }
            .joinToString("").trim().ifBlank { "NFC" }.take(40)
        val entry = "${hashUid(uid)}|$cleanName|${System.currentTimeMillis()}"
        val updated = runCatching { preferences.getStringSet(KEY, emptySet()) }
            .getOrNull().orEmpty() + entry
        return if (preferences.edit().putStringSet(KEY, updated).commit()) {
            RegisterResult.REGISTERED
        } else {
            RegisterResult.SAVE_FAILED
        }
    }

    fun remove(uidHash: String): Boolean {
        val updated = runCatching { preferences.getStringSet(KEY, emptySet()) }
            .getOrNull().orEmpty()
            .filterNot { it.substringBefore('|') == uidHash }
            .toSet()
        return preferences.edit().putStringSet(KEY, updated).commit()
    }

    /** Checked: callers deleting the master password must know it worked. */
    fun clear(): Boolean = preferences.edit().remove(KEY).commit()

    private fun hashUid(uid: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(uid)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val KEY = "nfc_plain_cards"
        const val MAX_CARDS = 10
    }
}
