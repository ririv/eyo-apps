package com.ririv.infinity.webui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidSshPasswordStoreTest {
    @Test
    fun writesCiphertextReopensAndRemoves() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = AndroidSshPasswordStore(context)
        val profile = UUID.randomUUID().toString()
        val password = "SSH fixture — ${UUID.randomUUID()}"
        val onDisk = context.noBackupFilesDir.resolve("ssh-passwords").resolve(profile)
        try {
            assertFalse(store.contains(profile))
            store.write(profile, password)
            assertTrue(store.contains(profile))
            assertFalse(onDisk.readBytes().toString(Charsets.UTF_8).contains(password))
            val reopened = AndroidSshPasswordStore(context)
            assertEquals(password, reopened.read(profile))
            val replacement = "SSH replacement — ${UUID.randomUUID()}"
            reopened.write(profile, replacement)
            assertEquals(replacement, store.read(profile))
            reopened.remove(profile)
            assertFalse(onDisk.exists())
            assertNull(store.read(profile))
        } finally {
            store.remove(profile)
        }
    }
}
