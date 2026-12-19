package com.cryndal.chat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.cryndal.chat.crypto.CryndalCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertTrue("Expected non-blank app_name", appName.isNotBlank())
    }

    @Test
    fun `derive call voice key matches symmetrically and varies per call`() {
        val alice = CryndalCrypto.generateEcKeyPair()
        val bob = CryndalCrypto.generateEcKeyPair()
        val alicePub = CryndalCrypto.encodePublicKey(alice.public)
        val bobPub = CryndalCrypto.encodePublicKey(bob.public)

        val kAlice = CryndalCrypto.deriveCallVoiceKey(alice.private, bobPub, "call1234", "saltABCD")
        val kBob = CryndalCrypto.deriveCallVoiceKey(bob.private, alicePub, "call1234", "saltABCD")
        assertNotNull(kAlice)
        assertNotNull(kBob)
        assertArrayEquals(kAlice!!.encoded, kBob!!.encoded)

        val kOtherCall = CryndalCrypto.deriveCallVoiceKey(alice.private, bobPub, "call9999", "saltABCD")
        val kOtherSalt = CryndalCrypto.deriveCallVoiceKey(alice.private, bobPub, "call1234", "saltWXYZ")
        assertNotNull(kOtherCall)
        assertNotNull(kOtherSalt)
        assertFalse(kAlice.encoded.contentEquals(kOtherCall!!.encoded))
        assertFalse(kAlice.encoded.contentEquals(kOtherSalt!!.encoded))
    }
}
