/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.cryndal.chat.data.backup.CryndalBackupCrypto
import com.cryndal.chat.ui.components.ParsedRichMessage
import com.cryndal.chat.ui.components.RichChatPayload
import org.junit.Assert.assertEquals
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
    fun `read brand string and verify package name`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val brand = context.getString(R.string.about_brand_name)
        assertTrue("Expected Cryndal Software brand string", brand.contains("Cryndal Software"))
        assertEquals("com.cryndal.chat", context.packageName)
    }

    @Test
    fun `encrypted backup round-trip and wrong password rejection`() {
        val sampleJson = """{"profile":{"name":"Alice"},"messages":[{"text":"Secret"}]}"""
        val encrypted = CryndalBackupCrypto.encryptPayload(sampleJson, "pass1234")
        val decrypted = CryndalBackupCrypto.decryptPayload(encrypted, "pass1234")
        assertEquals(sampleJson, decrypted)

        val wrongResult = runCatching {
            CryndalBackupCrypto.decryptPayload(encrypted, "wrongpass")
        }
        assertTrue("Expected wrong password to fail decryption", wrongResult.isFailure)
    }

    @Test
    fun `rich chat payload encodes and parses location and contact`() {
        val locRaw = RichChatPayload.encodeLocation(23.8103, 90.4125, "Dhaka")
        val locParsed = RichChatPayload.parse(locRaw) as ParsedRichMessage.Location
        assertEquals(23.8103, locParsed.lat, 0.0001)
        assertEquals(90.4125, locParsed.lng, 0.0001)
        assertEquals("Dhaka", locParsed.label)
        assertEquals("Location: Dhaka", RichChatPayload.readablePreview(locRaw))

        val contactRaw = RichChatPayload.encodeContact("Jannatul", "+8801700000000", "node_123", "tok_abc")
        val contactParsed = RichChatPayload.parse(contactRaw) as ParsedRichMessage.Contact
        assertEquals("Jannatul", contactParsed.name)
        assertEquals("+8801700000000", contactParsed.phone)
        assertEquals("node_123", contactParsed.nodeId)
        assertEquals("tok_abc", contactParsed.invite)
        assertEquals("Contact: Jannatul", RichChatPayload.readablePreview(contactRaw))
    }
}
