package com.ajayrajesh.musify

import com.ajayrajesh.musify.security.MusifyVaultCrypto
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultCryptoPinTest {
    @Test
    fun saltedPinHashesVerifyAndDiffer() {
        val first = MusifyVaultCrypto.hashPin("0427")
        val second = MusifyVaultCrypto.hashPin("0427")

        assertNotEquals("Each PIN hash must use an independent random salt", first, second)
        assertTrue(MusifyVaultCrypto.verifyPin("0427", first))
        assertTrue(MusifyVaultCrypto.verifyPin("0427", second))
    }

    @Test
    fun wrongOrMalformedPinsAreRejected() {
        val encoded = MusifyVaultCrypto.hashPin("0427")

        assertFalse(MusifyVaultCrypto.verifyPin("0428", encoded))
        assertFalse(MusifyVaultCrypto.verifyPin("427", encoded))
        assertFalse(MusifyVaultCrypto.verifyPin("0427", "pbkdf2_pin_v1\$210000\$bad\$bad"))
    }
}
