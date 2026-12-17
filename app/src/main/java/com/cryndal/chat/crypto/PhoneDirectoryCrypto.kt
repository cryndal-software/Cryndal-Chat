package com.cryndal.chat.crypto

import java.security.MessageDigest
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * Privacy-preserving phone-number normalization and zero-knowledge directory key derivation.
 * Public decentralized relays only see an irreversible SHA-256 tag and AES-256-GCM ciphertext;
 * only someone who already knows the exact phone number can query or decrypt the Node Card.
 */
object PhoneDirectoryCrypto {

    fun normalizePhoneNumber(raw: String): String {
        val trimmed = raw.trim()
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter { it.isDigit() }
        if (digits.isEmpty()) return ""
        return if (hasPlus) "+$digits" else "+$digits"
    }

    fun isValidPhoneNumber(raw: String): Boolean {
        val digits = raw.filter { it.isDigit() }
        return digits.length in 7..15
    }

    fun computeLookupTag(rawPhone: String): String {
        val normalized = normalizePhoneNumber(rawPhone)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("cryndal-phone-tag-v1|$normalized".toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "cryndal-dir-$hex"
    }

    fun deriveDirectoryKey(rawPhone: String): SecretKey {
        val normalized = normalizePhoneNumber(rawPhone)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("cryndal-phone-key-v1|$normalized".toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest, "AES")
    }
}
