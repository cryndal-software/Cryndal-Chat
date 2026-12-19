package com.cryndal.chat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
}
