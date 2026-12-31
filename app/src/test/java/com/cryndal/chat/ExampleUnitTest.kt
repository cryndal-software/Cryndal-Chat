/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat

import com.cryndal.chat.crypto.CryndalCrypto
import com.cryndal.chat.crypto.InternationalCountryCodes
import com.cryndal.chat.crypto.PhoneDirectoryCrypto
import com.cryndal.chat.crypto.Secp256k1Schnorr
import com.cryndal.chat.p2p.DecentralizedRendezvous
import com.cryndal.chat.p2p.P2pFraming
import com.cryndal.chat.p2p.PacketType
import com.cryndal.chat.p2p.StunClient
import com.cryndal.chat.update.AppUpdateManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.KeyAgreement
import javax.crypto.spec.SecretKeySpec

class ExampleUnitTest {

    @Test
    fun ecdh_and_aes_gcm_roundtrip_verifies_aad() {
        val alice = CryndalCrypto.generateEcKeyPair()
        val bob = CryndalCrypto.generateEcKeyPair()

        val ka1 = KeyAgreement.getInstance("ECDH").apply {
            init(alice.private)
            doPhase(bob.public, true)
        }
        val ka2 = KeyAgreement.getInstance("ECDH").apply {
            init(bob.private)
            doPhase(alice.public, true)
        }
        val secret1 = ka1.generateSecret()
        val secret2 = ka2.generateSecret()
        assertArrayEquals(secret1, secret2)

        val key = SecretKeySpec(secret1.copyOf(32), "AES")
        val plain = "Cryndal Chat zero-server E2EE message".toByteArray(Charsets.UTF_8)
        val encrypted = CryndalCrypto.encryptGcm(key, plain, "chat".toByteArray())
        val decrypted = CryndalCrypto.decryptGcm(key, encrypted, "chat".toByteArray())
        assertArrayEquals(plain, decrypted)

        var badTag = false
        try {
            CryndalCrypto.decryptGcm(key, encrypted, "tampered".toByteArray())
        } catch (_: AEADBadTagException) {
            badTag = true
        }
        assertTrue("Expected AEADBadTagException on tampered AAD", badTag)
    }

    @Test
    fun p2p_frame_and_file_chunk_roundtrip() {
        val chunkData = ByteArray(512) { (it * 3).toByte() }
        val body = P2pFraming.encodeFileChunkBody("file_01", 4, chunkData)

        val baos = ByteArrayOutputStream()
        P2pFraming.writeFrame(DataOutputStream(baos), PacketType.FILE_CHUNK, body)

        val frame = P2pFraming.readFrame(DataInputStream(ByteArrayInputStream(baos.toByteArray())))
        assertNotNull(frame)
        assertEquals(PacketType.FILE_CHUNK, frame!!.type)

        val decoded = P2pFraming.decodeFileChunkBody(frame.payload)
        assertEquals("file_01", decoded.fileId)
        assertEquals(4, decoded.chunkIndex)
        assertArrayEquals(chunkData, decoded.data)
    }

    @Test
    fun sha256_digest_matches_expected_length() {
        val digest = CryndalCrypto.sha256Hex("cryndal".toByteArray())
        assertEquals(64, digest.length)
    }

    @Test
    fun secp256k1_bip340_schnorr_sign_and_verify() {
        val secret = Secp256k1Schnorr.deriveSecretFromSeed("cryndal-test-seed".toByteArray())
        val pub = Secp256k1Schnorr.deriveXOnlyPublicKey(secret)
        val msg = ByteArray(32) { (it + 1).toByte() }

        val sig = Secp256k1Schnorr.sign(secret, msg)
        assertTrue("Expected valid BIP-340 signature", Secp256k1Schnorr.verify(pub, msg, sig))

        val tamperedMsg = msg.copyOf().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
        assertFalse("Expected tampered message to fail BIP-340 verify", Secp256k1Schnorr.verify(pub, tamperedMsg, sig))
    }

    @Test
    fun stun_binding_response_parses_xor_mapped_address() {
        val txId = ByteArray(12) { (it + 10).toByte() }
        val req = StunClient.buildBindingRequest(txId)
        assertEquals(20, req.size)

        val magicCookie = 0x2112A442
        val targetPort = 51820
        val targetIpInt = (203 shl 24) or (0 shl 16) or (113 shl 8) or 42
        val xPort = (targetPort xor (magicCookie ushr 16)).toShort()
        val xIp = targetIpInt xor magicCookie

        val resp = ByteBuffer.allocate(32)
            .putShort(0x0101)
            .putShort(12)
            .putInt(magicCookie)
            .put(txId)
            .putShort(0x0020)
            .putShort(8)
            .put(0)
            .put(1)
            .putShort(xPort)
            .putInt(xIp)
            .array()

        assertTrue(StunClient.isBindingResponseHeader(resp, resp.size))
        assertFalse(StunClient.isBindingResponseHeader(req, req.size))
        assertFalse(StunClient.isBindingResponseHeader(byteArrayOf(0x56, 1, 2, 3), 4))
        assertEquals(
            txId.joinToString("") { "%02x".format(it.toInt() and 0xFF) },
            StunClient.extractTxIdHex(resp, resp.size)
        )

        val parsed = StunClient.parseBindingResponse(resp, resp.size, txId)
        assertNotNull(parsed)
        assertEquals("203.0.113.42", parsed!!.first)
        assertEquals(51820, parsed.second)
    }

    @Test
    fun phone_directory_crypto_normalizes_and_encrypts_node_card() {
        assertEquals("+8801712345678", PhoneDirectoryCrypto.normalizePhoneNumber("+880 1712-345678"))
        assertEquals("+8801712345678", PhoneDirectoryCrypto.normalizePhoneNumber("8801712345678"))
        assertTrue(PhoneDirectoryCrypto.isValidPhoneNumber("+8801712345678"))
        assertFalse(PhoneDirectoryCrypto.isValidPhoneNumber("123"))

        val tag1 = PhoneDirectoryCrypto.computeLookupTag("+880 1712-345678")
        val tag2 = PhoneDirectoryCrypto.computeLookupTag("8801712345678")
        assertEquals(tag1, tag2)
        assertTrue(tag1.startsWith("cryndal-dir-"))

        val dirKey = PhoneDirectoryCrypto.deriveDirectoryKey("+8801712345678")
        val cardJson = """{"nodeId":"crn-abc","name":"Mamun","pub":"PUBKEY"}"""
        val cipher = CryndalCrypto.encryptGcm(dirKey, cardJson.toByteArray(Charsets.UTF_8), tag1.toByteArray(Charsets.UTF_8))
        val plain = String(CryndalCrypto.decryptGcm(dirKey, cipher, tag1.toByteArray(Charsets.UTF_8)), Charsets.UTF_8)
        assertEquals(cardJson, plain)

        val wrongKey = PhoneDirectoryCrypto.deriveDirectoryKey("+8801999999999")
        var failedWithWrongNumber = false
        try {
            CryndalCrypto.decryptGcm(wrongKey, cipher, tag1.toByteArray(Charsets.UTF_8))
        } catch (_: AEADBadTagException) {
            failedWithWrongNumber = true
        }
        assertTrue("Expected decryption with wrong phone number to fail", failedWithWrongNumber)
    }

    @Test
    fun country_codes_and_dial_code_normalization_work() {
        assertTrue(InternationalCountryCodes.ALL.size >= 150)
        assertEquals("+880", InternationalCountryCodes.findByDialCode("+880").dialCode)
        assertEquals("+1", InternationalCountryCodes.findByDialCode("+1").dialCode)

        assertEquals(
            "+8801712345678",
            PhoneDirectoryCrypto.normalizePhoneNumber("01712345678", "+880")
        )
        assertEquals(
            "+8801712345678",
            PhoneDirectoryCrypto.normalizePhoneNumber("1712345678", "+880")
        )
        assertEquals(
            "+447911123456",
            PhoneDirectoryCrypto.normalizePhoneNumber("07911 123456", "+44")
        )
        val (dial, local) = InternationalCountryCodes.splitPhoneNumber("+8801712345678")
        assertEquals("+880", dial.dialCode)
        assertEquals("1712345678", local)
    }

    @Test
    fun nip01_json_preserves_slashes_in_base64_and_tags() {
        val sampleWithSlash = "abc/def+ghi=="
        val escaped = DecentralizedRendezvous.escapeNip01Json(sampleWithSlash)
        assertEquals("\"abc/def+ghi==\"", escaped)
        assertFalse(escaped.contains("\\/"))

        val tagsSerialized = DecentralizedRendezvous.serializeTagsNip01(
            listOf(listOf("p", "deadbeef"), listOf("ecdh", "A/B+C=="))
        )
        assertEquals("""[["p","deadbeef"],["ecdh","A/B+C=="]]""", tagsSerialized)
    }

    @Test
    fun app_update_version_comparison_and_repo_normalization() {
        assertTrue(AppUpdateManager.compareVersions("v1.1", "1.0") > 0)
        assertTrue(AppUpdateManager.compareVersions("1.10.0", "1.2.5") > 0)
        assertTrue(AppUpdateManager.compareVersions("2.0", "1.9.9") > 0)
        assertEquals(0, AppUpdateManager.compareVersions("v1.0.0", "1.0"))
        assertTrue(AppUpdateManager.compareVersions("1.0", "1.2") < 0)

        assertEquals(
            "https://api.github.com/repos/cryndal/Cryndal-Chat/releases/latest",
            AppUpdateManager.normalizeGitHubRepoOrUrl("cryndal/Cryndal-Chat")
        )
        assertEquals(
            "https://api.github.com/repos/cryndal/Cryndal-Chat/releases/latest",
            AppUpdateManager.normalizeGitHubRepoOrUrl("https://github.com/cryndal/Cryndal-Chat/")
        )
        assertEquals(
            "https://example.com/update.json",
            AppUpdateManager.normalizeGitHubRepoOrUrl("https://example.com/update.json")
        )
    }

    @Test
    fun custom_nostr_relays_and_reactions_helpers_work() {
        val parsed = DecentralizedRendezvous.parseCustomRelays(
            "wss://relay.example.com/, http://insecure.local\nwss://my.relay.net; invalid, wss://relay.example.com"
        )
        assertEquals(listOf("wss://relay.example.com", "wss://my.relay.net"), parsed)

        val r1 = com.cryndal.chat.data.local.ReactionsHelper.toggle("", "me", "👍")
        assertEquals("👍", com.cryndal.chat.data.local.ReactionsHelper.parse(r1)["me"])
        val r2 = com.cryndal.chat.data.local.ReactionsHelper.set(r1, "peer", "❤️")
        assertEquals(2, com.cryndal.chat.data.local.ReactionsHelper.parse(r2).size)
        val r3 = com.cryndal.chat.data.local.ReactionsHelper.toggle(r2, "me", "👍")
        assertEquals(null, com.cryndal.chat.data.local.ReactionsHelper.parse(r3)["me"])
        assertEquals("❤️", com.cryndal.chat.data.local.ReactionsHelper.parse(r3)["peer"])

        assertEquals("1 hour", com.cryndal.chat.data.local.DisappearTimers.label(com.cryndal.chat.data.local.DisappearTimers.ONE_HOUR))
        assertEquals("24 hours", com.cryndal.chat.data.local.DisappearTimers.label(com.cryndal.chat.data.local.DisappearTimers.ONE_DAY))
        assertEquals("Off", com.cryndal.chat.data.local.DisappearTimers.label(0L))
    }
}
