package com.example.jellytune.desktop

import com.example.jellytune.log.AppLog
import java.security.Provider
import java.security.SecureRandom
import java.security.SecureRandomSpi
import java.security.Security

/**
 * Makes `new SecureRandom()` use the JDK's Windows-PRNG (SunMSCAPI) instead of the SUN provider's DRBG.
 *
 * Why: on Windows the DRBG is seeded by sun.security.provider.SeedGenerator, whose native part calls
 * CryptAcquireContextA with the key container "J2SE" and creates it with CRYPT_NEWKEYSET when it is missing
 * (OpenJDK WinCAPISeedGenerator.c, jdk-21+35 and master). That leaves a file under
 * %APPDATA%\Microsoft\Crypto\RSA\<SID>\ outside the portable folder (seen with Process Monitor on the
 * GitHub runner, 2026-12-28). Windows-PRNG asks CryptoAPI with CRYPT_VERIFYCONTEXT, which needs no key
 * container (SunMSCAPI security.cpp), and the JDK already lists it first in securerandom.strongAlgorithms
 * on Windows.
 *
 * How: SecureRandom's no-argument constructor takes the default SecureRandom service of the first provider
 * that has one (SecureRandom.getDefaultPRNG). A provider with only that one service is put first, so no other
 * algorithm (signatures, ciphers, key stores) changes provider. Code that asks for "DRBG" by name still gets
 * the SUN provider. Call this before anything uses SecureRandom (UUIDs, TLS in OkHttp).
 */
object DefaultSecureRandom {
    private const val TAG = "SecureRandom"
    const val PROVIDER_NAME = "JellyTuneDefaultRandom"

    /** Installs Windows-PRNG on Windows; elsewhere does nothing. Returns whether it was installed. */
    fun installWindowsPrng(): Boolean {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return false
        val mscapi = Security.getProvider("SunMSCAPI")
        if (mscapi == null) {
            // The runtime image lacks jdk.crypto.mscapi: the DRBG (and its J2SE key container) stays in use
            AppLog.w(TAG, "SunMSCAPI not in the runtime; default SecureRandom stays ${SecureRandom().algorithm}")
            return false
        }
        return install { SecureRandom.getInstance("Windows-PRNG", mscapi) }
    }

    /** Puts a provider whose only service is a SecureRandom backed by [delegate] first. Visible for tests. */
    internal fun install(delegate: () -> SecureRandom): Boolean {
        if (Security.getProvider(PROVIDER_NAME) != null) return true
        val algorithm = delegate().algorithm
        Security.insertProviderAt(DelegatingProvider(algorithm, delegate), 1)
        val check = SecureRandom()
        AppLog.i(TAG, "default SecureRandom: ${check.algorithm} (provider ${check.provider.name})")
        return true
    }

    private class DelegatingProvider(algorithm: String, delegate: () -> SecureRandom) :
        Provider(PROVIDER_NAME, "1.0", "Default SecureRandom backed by $algorithm") {
        init {
            putService(object : Service(
                this, "SecureRandom", algorithm, DelegatingSpi::class.java.name, null,
                // the SunMSCAPI PRNG methods are synchronized
                mapOf("ThreadSafe" to "true"),
            ) {
                override fun newInstance(constructorParameter: Any?): Any = DelegatingSpi(delegate())
            })
        }
    }

    private class DelegatingSpi(private val random: SecureRandom) : SecureRandomSpi() {
        override fun engineSetSeed(seed: ByteArray) = random.setSeed(seed)
        override fun engineNextBytes(bytes: ByteArray) = random.nextBytes(bytes)
        override fun engineGenerateSeed(numBytes: Int): ByteArray = random.generateSeed(numBytes)
    }
}
