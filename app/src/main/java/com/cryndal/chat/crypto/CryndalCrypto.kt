/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.crypto

import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class SessionKeyBundle(
    val txKey: SecretKey,
    val rxKey: SecretKey,
    val fileKey: SecretKey,
    val voiceKey: SecretKey,
    val sessionFingerprint: String
)

object CryndalCrypto {

    private const val EC_CURVE = "secp256r1"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private val secureRandom = SecureRandom()

    fun generateEcKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(EC_CURVE), secureRandom)
        return generator.generateKeyPair()
    }

    fun encodePublicKey(publicKey: PublicKey): String =
        Base64.encodeToString(publicKey.encoded, Base64.NO_WRAP)

    fun encodePrivateKey(privateKey: PrivateKey): String =
        Base64.encodeToString(privateKey.encoded, Base64.NO_WRAP)

    fun decodePublicKey(base64: String): PublicKey {
        val bytes = Base64.decode(base64, Base64.NO_WRAP)
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
    }

    fun decodePrivateKey(base64: String): PrivateKey {
        val bytes = Base64.decode(base64, Base64.NO_WRAP)
        return KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes))
    }

    fun computeFingerprint(publicKeyBase64: String): String {
        val bytes = Base64.decode(publicKeyBase64, Base64.NO_WRAP)
        return computeFingerprint(bytes)
    }

    fun computeFingerprint(publicKeyBytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKeyBytes)
        return formatHexGroups(digest, groups = 8)
    }

    fun computeCombinedSafetyNumber(localPubKeyB64: String, remotePubKeyB64: String): String {
        val a = Base64.decode(localPubKeyB64, Base64.NO_WRAP)
        val b = Base64.decode(remotePubKeyB64, Base64.NO_WRAP)
        val first: ByteArray
        val second: ByteArray
        if (compareByteArrays(a, b) <= 0) {
            first = a
            second = b
        } else {
            first = b
            second = a
        }
        val md = MessageDigest.getInstance("SHA-256")
        md.update(first)
        md.update(second)
        return formatHexGroups(md.digest(), groups = 8)
    }

    fun deriveSessionKeys(
        localEphemeralPrivate: PrivateKey,
        remoteEphemeralPublic: PublicKey,
        localNodeId: String,
        remoteNodeId: String,
        localIdentityPubB64: String,
        remoteIdentityPubB64: String
    ): SessionKeyBundle {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(localEphemeralPrivate)
        agreement.doPhase(remoteEphemeralPublic, true)
        val sharedSecret = agreement.generateSecret()

        val sortedIds = listOf(localNodeId, remoteNodeId).sorted()
        val salt = MessageDigest.getInstance("SHA-256")
            .digest((sortedIds[0] + "|" + sortedIds[1]).toByteArray(Charsets.UTF_8))
        val prk = hkdfExtract(salt, sharedSecret)

        val keyAtoB = SecretKeySpec(
            hkdfExpand(prk, "cryndal-msg-${sortedIds[0]}-${sortedIds[1]}".toByteArray(), 32),
            "AES"
        )
        val keyBtoA = SecretKeySpec(
            hkdfExpand(prk, "cryndal-msg-${sortedIds[1]}-${sortedIds[0]}".toByteArray(), 32),
            "AES"
        )
        val fileKey = SecretKeySpec(
            hkdfExpand(prk, "cryndal-file-v1".toByteArray(), 32),
            "AES"
        )
        val voiceKey = SecretKeySpec(
            hkdfExpand(prk, "cryndal-voice-v1".toByteArray(), 32),
            "AES"
        )

        val isFirst = localNodeId <= remoteNodeId
        val txKey = if (isFirst) keyAtoB else keyBtoA
        val rxKey = if (isFirst) keyBtoA else keyAtoB

        val safety = computeCombinedSafetyNumber(localIdentityPubB64, remoteIdentityPubB64)
        return SessionKeyBundle(
            txKey = txKey,
            rxKey = rxKey,
            fileKey = fileKey,
            voiceKey = voiceKey,
            sessionFingerprint = safety
        )
    }

    /**
     * Derives a unique per-call AES-256-GCM voice key guaranteed to match on both peers
     * regardless of whether audio flows over LAN TCP, WAN TCP, or WAN UDP, or if handshakes race.
     */
    fun deriveCallVoiceKey(
        localIdentityPrivate: PrivateKey,
        remoteIdentityPublicB64: String,
        callId: String,
        callSalt: String
    ): SecretKey? {
        if (remoteIdentityPublicB64.isBlank() || callId.isBlank() || callSalt.isBlank()) return null
        return runCatching {
            val remotePub = decodePublicKey(remoteIdentityPublicB64)
            val agreement = KeyAgreement.getInstance("ECDH")
            agreement.init(localIdentityPrivate)
            agreement.doPhase(remotePub, true)
            val secret = agreement.generateSecret()
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec("cryndal-call-voice-v2|$callId|$callSalt".toByteArray(Charsets.UTF_8), "HmacSHA256"))
            SecretKeySpec(mac.doFinal(secret), "AES")
        }.getOrNull()
    }

    fun encryptGcm(key: SecretKey, plaintext: ByteArray, aad: ByteArray? = null): ByteArray {
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        val ciphertext = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(GCM_IV_BYTES + ciphertext.size)
            .put(iv)
            .put(ciphertext)
            .array()
    }

    fun decryptGcm(key: SecretKey, encryptedFrame: ByteArray, aad: ByteArray? = null): ByteArray {
        require(encryptedFrame.size > GCM_IV_BYTES + 16) { "Encrypted frame too short" }
        val iv = encryptedFrame.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = encryptedFrame.copyOfRange(GCM_IV_BYTES, encryptedFrame.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        return cipher.doFinal(ciphertext)
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun hkdfExtract(salt: ByteArray, ikm: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        return mac.doFinal(ikm)
    }

    private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        val okm = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val toCopy = minOf(t.size, length - offset)
            System.arraycopy(t, 0, okm, offset, toCopy)
            offset += toCopy
            counter++
        }
        return okm
    }

    private fun formatHexGroups(bytes: ByteArray, groups: Int): String {
        val hex = bytes.joinToString("") { "%02X".format(it) }
        return hex.chunked(4).take(groups).joinToString(" · ")
    }

    private fun compareByteArrays(a: ByteArray, b: ByteArray): Int {
        val min = minOf(a.size, b.size)
        for (i in 0 until min) {
            val cmp = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (cmp != 0) return cmp
        }
        return a.size - b.size
    }
}
