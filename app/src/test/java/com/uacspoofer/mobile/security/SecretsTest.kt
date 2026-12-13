package com.uacspoofer.mobile.security

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * Proves the signature-keyed string pipeline end to end: the table authored by
 * tools/encrypt_strings.py decrypts back to plaintext under the key derived from
 * the build's certificate (expected cert in debug/test builds).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class SecretsTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun decryptsAddonMirror() {
        assertEquals(
            "https://github.com/aboutsg99-png/assets-cache/releases/download/v1/",
            Secrets.get(ctx, "addon.mirror"),
        )
    }

    @Test fun unknownIdIsEmpty() {
        assertEquals("", Secrets.get(ctx, "no.such.secret"))
    }

    @Test fun engineStartAllowedInDebugBuild() {
        // BuildConfig.DEBUG is true under unit tests, so the lock permits startup
        // (the hard signature binding only applies to the shipped release).
        assertTrue(SignatureLock.engineStartAllowed(ctx))
    }

    @Test fun stringKeyIsStableAndKeyed() {
        val a = SignatureKey.stringKey(ctx)
        val b = SignatureKey.stringKey(ctx)
        assertEquals(32, a.size)
        assertTrue(a.contentEquals(b))
        // string key and engine key must differ (different domain tags)
        assertTrue(!SignatureKey.engineKey(ctx).contentEquals(a))
    }
}
