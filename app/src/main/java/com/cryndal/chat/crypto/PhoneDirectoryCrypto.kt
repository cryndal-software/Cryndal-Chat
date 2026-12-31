/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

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

    fun normalizePhoneNumber(raw: String, dialCode: String = ""): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("+")) {
            val digits = trimmed.filter { it.isDigit() }
            if (digits.isEmpty()) return ""
            val matched = InternationalCountryCodes.all
                .sortedByDescending { it.dialCode.length }
                .firstOrNull { ("+$digits").startsWith(it.dialCode) }
            if (matched != null) {
                val dialDigits = matched.dialCode.removePrefix("+")
                var national = digits.removePrefix(dialDigits)
                if (national.startsWith("0") && national.length > 6) {
                    national = national.dropWhile { it == '0' }
                }
                return "+$dialDigits$national"
            }
            return "+$digits"
        }

        val localDigits = trimmed.filter { it.isDigit() }
        if (localDigits.isEmpty()) return ""
        val cleanDial = dialCode.filter { it.isDigit() }
        return if (cleanDial.isNotEmpty()) {
            val national = if (localDigits.startsWith("0") && localDigits.length > 6) {
                localDigits.dropWhile { it == '0' }
            } else if (localDigits.startsWith(cleanDial) && localDigits.length > cleanDial.length + 6) {
                localDigits.removePrefix(cleanDial)
            } else {
                localDigits
            }
            "+$cleanDial$national"
        } else {
            "+$localDigits"
        }
    }

    fun isValidPhoneNumber(raw: String, dialCode: String = ""): Boolean {
        val normalized = if (dialCode.isNotBlank()) normalizePhoneNumber(raw, dialCode) else raw
        val digits = normalized.filter { it.isDigit() }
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
