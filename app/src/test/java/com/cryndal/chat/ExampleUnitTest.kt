package com.cryndal.chat

import com.cryndal.chat.crypto.CryndalCrypto
import com.cryndal.chat.crypto.Secp256k1Schnorr
import com.cryndal.chat.p2p.P2pFraming
import com.cryndal.chat.p2p.PacketType
import com.cryndal.chat.p2p.StunClient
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

        // Build synthetic RFC 5389 XOR-MAPPED-ADDRESS response for 203.0.113.42:51820
        val magicCookie = 0x2112A442
        val targetPort = 51820
        val targetIpInt = (203 shl 24) or (0 shl 16) or (113 shl 8) or 42
        val xPort = (targetPort xor (magicCookie ushr 16)).toShort()
        val xIp = targetIpInt xor magicCookie

        val resp = ByteBuffer.allocate(32)
            .putShort(0x0101) // Binding Success Response
            .putShort(12)     // Attribute length
            .putInt(magicCookie)
            .put(txId)
            .putShort(0x0020) // XOR-MAPPED-ADDRESS
            .putShort(8)
            .put(0)
            .put(1)           // IPv4
            .putShort(xPort)
            .putInt(xIp)
            .array()

        val parsed = StunClient.parseBindingResponse(resp, resp.size, txId)
        assertNotNull(parsed)
        assertEquals("203.0.113.42", parsed!!.first)
        assertEquals(51820, parsed.second)
    }

    @Test
    fun phone_directory_crypto_normalizes_and_encrypts_node_card() {
        assertEquals("+8801712345678", com.cryndal.chat.crypto.PhoneDirectoryCrypto.normalizePhoneNumber("+880 1712-345678"))
        assertEquals("+8801712345678", com.cryndal.chat.crypto.PhoneDirectoryCrypto.normalizePhoneNumber("8801712345678"))
        assertTrue(com.cryndal.chat.crypto.PhoneDirectoryCrypto.isValidPhoneNumber("+8801712345678"))
        assertFalse(com.cryndal.chat.crypto.PhoneDirectoryCrypto.isValidPhoneNumber("123"))

        val tag1 = com.cryndal.chat.crypto.PhoneDirectoryCrypto.computeLookupTag("+880 1712-345678")
        val tag2 = com.cryndal.chat.crypto.PhoneDirectoryCrypto.computeLookupTag("8801712345678")
        assertEquals(tag1, tag2)
        assertTrue(tag1.startsWith("cryndal-dir-"))

        val dirKey = com.cryndal.chat.crypto.PhoneDirectoryCrypto.deriveDirectoryKey("+8801712345678")
        val cardJson = """{"nodeId":"crn-abc","name":"Mamun","pub":"PUBKEY"}"""
        val cipher = CryndalCrypto.encryptGcm(dirKey, cardJson.toByteArray(Charsets.UTF_8), tag1.toByteArray(Charsets.UTF_8))
        val plain = String(CryndalCrypto.decryptGcm(dirKey, cipher, tag1.toByteArray(Charsets.UTF_8)), Charsets.UTF_8)
        assertEquals(cardJson, plain)

        val wrongKey = com.cryndal.chat.crypto.PhoneDirectoryCrypto.deriveDirectoryKey("+8801999999999")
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
        assertTrue(com.cryndal.chat.crypto.InternationalCountryCodes.ALL.size >= 150)
        assertEquals("+880", com.cryndal.chat.crypto.InternationalCountryCodes.findByDialCode("+880").dialCode)
        assertEquals("+1", com.cryndal.chat.crypto.InternationalCountryCodes.findByDialCode("+1").dialCode)

        // Local number with leading trunk 0 should normalize identically to +8801712345678
        assertEquals(
            "+8801712345678",
            com.cryndal.chat.crypto.PhoneDirectoryCrypto.normalizePhoneNumber("01712345678", "+880")
        )
        assertEquals(
            "+8801712345678",
            com.cryndal.chat.crypto.PhoneDirectoryCrypto.normalizePhoneNumber("1712345678", "+880")
        )
        assertEquals(
            "+447911123456",
            com.cryndal.chat.crypto.PhoneDirectoryCrypto.normalizePhoneNumber("07911 123456", "+44")
        )
        val (dial, local) = com.cryndal.chat.crypto.InternationalCountryCodes.splitPhoneNumber("+8801712345678")
        assertEquals("+880", dial.dialCode)
        assertEquals("1712345678", local)
    }

    @Test
    fun nip01_json_preserves_slashes_in_base64_and_tags() {
        val sampleWithSlash = "abc/def+ghi=="
        val escaped = com.cryndal.chat.p2p.DecentralizedRendezvous.escapeNip01Json(sampleWithSlash)
        assertEquals("\"abc/def+ghi==\"", escaped)
        assertFalse(escaped.contains("\\/"))

        val tagsSerialized = com.cryndal.chat.p2p.DecentralizedRendezvous.serializeTagsNip01(
            listOf(listOf("p", "deadbeef"), listOf("ecdh", "A/B+C=="))
        )
        assertEquals("""[["p","deadbeef"],["ecdh","A/B+C=="]]""", tagsSerialized)
    }
}

