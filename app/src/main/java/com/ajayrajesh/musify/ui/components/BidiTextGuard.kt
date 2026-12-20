package com.ajayrajesh.musify.ui.components

import androidx.compose.ui.text.style.TextDirection

/**
 * Clean-room Bidirectional (RTL/LTR) Script Detection Helper (inspired by Spotifast `bidi.rs`).
 *
 * Ensures Arabic, Hebrew, Persian, Urdu, and mixed RTL/LTR track titles or synced lyrics
 * keep proper reading direction and punctuation placement without manual toggling.
 */
object BidiTextGuard {

    fun isRtlDominant(text: String): Boolean {
        if (text.isBlank()) return false
        var rtlCount = 0
        var ltrCount = 0
        for (ch in text) {
            val dir = Character.getDirectionality(ch)
            when (dir) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> rtlCount++
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> ltrCount++
            }
        }
        return rtlCount > 0 && rtlCount >= ltrCount
    }

    fun textDirectionFor(text: String): TextDirection =
        if (isRtlDominant(text)) TextDirection.Rtl else TextDirection.ContentOrLtr
}
