package com.ajayrajesh.musify.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultCryptoContainerSignatureTest {

    @Test
    fun recognizesValidAudioContainerHeadersAndRejectsGarbage() {
        val mp4Head = byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte())
        val webmHead = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        val flacHead = byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        val htmlErrorPage = "<html>403 Forbidden</html>".toByteArray()

        assertTrue(MusifyVaultCrypto.hasValidAudioContainerSignature(mp4Head))
        assertTrue(MusifyVaultCrypto.hasValidAudioContainerSignature(webmHead))
        assertTrue(MusifyVaultCrypto.hasValidAudioContainerSignature(flacHead))
        assertFalse(MusifyVaultCrypto.hasValidAudioContainerSignature(htmlErrorPage))
    }
}
