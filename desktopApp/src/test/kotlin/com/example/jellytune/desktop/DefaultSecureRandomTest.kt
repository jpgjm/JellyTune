package com.example.jellytune.desktop

import java.security.Security
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DefaultSecureRandomTest {
    @AfterTest
    fun removeProvider() = Security.removeProvider(DefaultSecureRandom.PROVIDER_NAME)

    @Test
    fun defaultSecureRandomUsesTheDelegateAndOtherAlgorithmsKeepTheirProvider() {
        val created = AtomicInteger()
        val sunDrbgBefore = SecureRandom.getInstance("DRBG").provider.name
        val signatureBefore = java.security.Signature.getInstance("SHA256withRSA").provider.name
        DefaultSecureRandom.install { created.incrementAndGet(); SecureRandom.getInstance("SHA1PRNG", "SUN") }

        val random = SecureRandom()
        assertEquals(DefaultSecureRandom.PROVIDER_NAME, random.provider.name)
        assertEquals("SHA1PRNG", random.algorithm)
        val a = ByteArray(32).also(random::nextBytes)
        val b = ByteArray(32).also(random::nextBytes)
        assertNotEquals(a.toList(), b.toList())
        assertEquals(16, random.generateSeed(16).size)
        // UUIDs come from the default SecureRandom too
        java.util.UUID.randomUUID()
        assertTrue(created.get() >= 2, "delegate created ${created.get()} times")
        // Asking by name, or for anything else, is unchanged
        assertEquals(sunDrbgBefore, SecureRandom.getInstance("DRBG").provider.name)
        assertEquals(signatureBefore, java.security.Signature.getInstance("SHA256withRSA").provider.name)
    }

    @Test
    fun installingTwiceKeepsOneProvider() {
        DefaultSecureRandom.install { SecureRandom.getInstance("SHA1PRNG", "SUN") }
        DefaultSecureRandom.install { SecureRandom.getInstance("SHA1PRNG", "SUN") }
        assertEquals(1, Security.getProviders().count { it.name == DefaultSecureRandom.PROVIDER_NAME })
    }

    @Test
    fun windowsPrngIsNotInstalledOffWindows() {
        if (System.getProperty("os.name").startsWith("Windows")) return
        assertFalse(DefaultSecureRandom.installWindowsPrng())
        assertEquals(null, Security.getProvider(DefaultSecureRandom.PROVIDER_NAME))
    }
}
