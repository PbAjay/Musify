package com.ajayrajesh.musify.ui.screens

import java.text.Normalizer

/**
 * Clean-room Accent-Insensitive Settings Search Index
 * (inspired by Levyra's `SettingsSearchIndex.kt`).
 */
data class SettingsSearchEntry(
    val id: String,
    val title: String,
    val description: String,
    val keywords: String,
    val targetPageKey: String
)

object SettingsSearchIndex {

    val entries: List<SettingsSearchEntry> = listOf(
        SettingsSearchEntry("quality", "Wi-Fi & Cellular Quality", "Streaming bitrate & Lossless FLAC cache", "flac lossless bitrate wifi mobile audio", "MEDIA_QUALITY"),
        SettingsSearchEntry("dsp_v2", "Studio DSP v2 & AutoEQ", "Headphone curves, Bauer bs2b crossfeed, HRTF, Limiter", "autoeq eq crossfeed hrtf limiter headphone", "MEDIA_QUALITY"),
        SettingsSearchEntry("night", "Night Listening Mode", "Soft bedtime loudness ceiling & warm treble roll-off", "night sleep bedtime quiet warm soft", "MEDIA_QUALITY"),
        SettingsSearchEntry("pedalboard", "Pedalboard Studio FX", "Noise Gate, Tube Warmth soft-clipper & Stereo Chorus", "pedalboard chorus warmth gate distortion fx", "MEDIA_QUALITY"),
        SettingsSearchEntry("skip_silence", "Skip Silence", "Trim dead air automatically during playback", "silence skip podcast dead air", "MEDIA_QUALITY"),
        SettingsSearchEntry("net_diag", "Stream Network Diagnostics", "Test DNS & TLS/SNI handshakes locally", "network dns tls test connection ping", "MEDIA_QUALITY"),
        SettingsSearchEntry("crash_logs", "Local Crash Diagnostics", "View or clear on-device crash reports", "crash log error debug diagnostics", "MEDIA_QUALITY"),
        SettingsSearchEntry("crossfade", "Crossfade & Gapless", "Smooth song overlap transitions & volume normalize", "crossfade gapless normalize autoplay playback", "PLAYBACK"),
        SettingsSearchEntry("exclusions", "Excluded Artists & AI-Slop Filter", "Block unwanted artists or synthetic AI cover tracks", "block exclude artist ai filter slop hide", "AI_PRIVACY"),
        SettingsSearchEntry("privacy_backup", "Privacy, PIN Lock & Auto-Backup", "4-digit PIN lock, encrypted export/restore, local auto-backup", "pin lock vault backup restore passphrase", "SECURITY"),
        SettingsSearchEntry("data_usage", "Internet Data Consumption & Saver", "Today/month traffic stats & Data Saver mode", "data saver usage mb gb wifi cellular", "DATA_USAGE"),
        SettingsSearchEntry("profile", "Profile & Music Preferences", "Display name, photo, DOB, languages & favorite artists", "account profile photo name dob artists", "ACCOUNT"),
        SettingsSearchEntry("about", "About Musify & App Updates", "Version info & check for GitHub updates", "version update about github", "ABOUT")
    )

    fun search(rawQuery: String): List<SettingsSearchEntry> {
        val q = normalize(rawQuery)
        if (q.isEmpty()) return emptyList()
        val tokens = q.split(' ').filter { it.isNotEmpty() }
        return entries.mapNotNull { entry ->
            val titleN = normalize(entry.title)
            val descN = normalize(entry.description)
            val kwN = normalize(entry.keywords)
            val combined = "$titleN $descN $kwN"
            if (!tokens.all { combined.contains(it) }) return@mapNotNull null
            val score = (if (titleN.contains(q)) 100 else 0) +
                tokens.count { titleN.contains(it) } * 20 +
                tokens.count { kwN.contains(it) } * 10
            entry to score
        }.sortedByDescending { it.second }.map { it.first }
    }

    private fun normalize(s: String): String {
        val nfd = Normalizer.normalize(s.trim().lowercase(), Normalizer.Form.NFD)
        return nfd.replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .replace(Regex("""\s+"""), " ")
    }
}
