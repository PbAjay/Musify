package com.ajayrajesh.musify.data

import com.ajayrajesh.musify.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Clean-room Stream Network Diagnostic Engine (inspired by Antra `network_diagnostic.go`)
 * and Multi-Facet Library Filter & Sort Engine (inspired by BlackCandy `filterable.rb` / `sortable.rb`).
 *
 * - Diagnoses DNS blocks, TCP timeouts, TLS/SNI interception, and reachability to core streaming
 *   & lyrics hosts with zero telemetry or external logging.
 */
data class HostProbeResult(
    val label: String,
    val host: String,
    val dnsResolved: Boolean,
    val tlsConnected: Boolean,
    val tlsProtocol: String,
    val latencyMs: Long,
    val errorSummary: String = ""
)

data class NetworkDiagnosticReport(
    val results: List<HostProbeResult>,
    val overallVerdict: String,
    val healthy: Boolean
) {
    fun formatPlainText(): String = buildString {
        append("Verdict: ").append(overallVerdict).append('\n')
        for (r in results) {
            val icon = if (r.tlsConnected) "OK" else "FAIL"
            append("• ").append(r.label).append(" [").append(icon).append("] ")
            if (r.tlsConnected) {
                append(r.tlsProtocol).append(" (").append(r.latencyMs).append(" ms)")
            } else {
                append(r.errorSummary.ifBlank { "Unreachable" })
            }
            append('\n')
        }
    }.trimEnd()
}

object StreamNetworkDiagnostics {
    private val defaultTargets = listOf(
        "YouTube Music" to "music.youtube.com",
        "YouTube API" to "www.youtube.com",
        "LRCLIB Lyrics" to "lrclib.net"
    )

    suspend fun runFullCheck(timeoutMs: Int = 4_500): NetworkDiagnosticReport = withContext(Dispatchers.IO) {
        val probes = defaultTargets.map { (label, host) ->
            probeTlsHost(label, host, timeoutMs)
        }
        evaluateProbes(probes)
    }

    fun evaluateProbes(probes: List<HostProbeResult>): NetworkDiagnosticReport {
        if (probes.isEmpty()) {
            return NetworkDiagnosticReport(emptyList(), "No hosts probed", false)
        }
        val allOk = probes.all { it.tlsConnected }
        val anyDnsFail = probes.any { !it.dnsResolved }
        val anyTlsFail = probes.any { it.dnsResolved && !it.tlsConnected }
        val avgMs = probes.filter { it.tlsConnected }.map { it.latencyMs }.average()

        val verdict = when {
            allOk && avgMs <= 450.0 -> "All streaming & lyrics routes healthy (fast TLS)"
            allOk -> "All routes reachable (elevated latency ~${avgMs.toLong()} ms)"
            anyDnsFail && probes.none { it.dnsResolved } -> "No DNS resolution — check mobile data / Wi-Fi or private DNS"
            anyTlsFail -> "DNS works but TLS/SNI handshake blocked — network firewall or proxy detected"
            else -> "Partial connectivity — some endpoints unreachable"
        }
        return NetworkDiagnosticReport(probes, verdict, allOk)
    }

    private fun probeTlsHost(label: String, host: String, timeoutMs: Int): HostProbeResult {
        val start = System.nanoTime()
        val addr = try {
            InetAddress.getByName(host)
        } catch (e: Exception) {
            val ms = (System.nanoTime() - start) / 1_000_000L
            return HostProbeResult(label, host, dnsResolved = false, tlsConnected = false, tlsProtocol = "", latencyMs = ms, errorSummary = "DNS error: ${e.javaClass.simpleName}")
        }

        return try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            (factory.createSocket() as SSLSocket).use { sock ->
                sock.connect(InetSocketAddress(addr, 443), timeoutMs)
                sock.soTimeout = timeoutMs
                sock.startHandshake()
                val proto = sock.session?.protocol ?: "TLS"
                val ms = (System.nanoTime() - start) / 1_000_000L
                HostProbeResult(label, host, dnsResolved = true, tlsConnected = true, tlsProtocol = proto, latencyMs = ms)
            }
        } catch (e: Exception) {
            val ms = (System.nanoTime() - start) / 1_000_000L
            HostProbeResult(
                label = label,
                host = host,
                dnsResolved = true,
                tlsConnected = false,
                tlsProtocol = "",
                latencyMs = ms,
                errorSummary = "TLS/SNI failed: ${e.message?.take(60) ?: e.javaClass.simpleName}"
            )
        }
    }
}

enum class LibrarySortMode(val label: String) {
    RECENT("Recently Added"),
    TITLE_ASC("Title A–Z"),
    ARTIST_ASC("Artist A–Z"),
    DURATION_DESC("Longest First"),
    DURATION_ASC("Shortest First")
}

object LibrarySmartFilter {
    fun filterAndSort(
        songs: List<Song>,
        query: String = "",
        offlineOnly: Boolean = false,
        sortMode: LibrarySortMode = LibrarySortMode.RECENT
    ): List<Song> {
        val q = query.trim().lowercase()
        val filtered = songs.filter { s ->
            val passOffline = !offlineOnly || s.localUri.isNotBlank()
            val passQuery = q.isEmpty() ||
                s.title.lowercase().contains(q) ||
                s.artist.lowercase().contains(q) ||
                s.album.lowercase().contains(q)
            passOffline && passQuery
        }
        return when (sortMode) {
            LibrarySortMode.RECENT -> filtered
            LibrarySortMode.TITLE_ASC -> filtered.sortedBy { it.title.lowercase() }
            LibrarySortMode.ARTIST_ASC -> filtered.sortedWith(compareBy<Song> { it.artist.lowercase() }.thenBy { it.title.lowercase() })
            LibrarySortMode.DURATION_DESC -> filtered.sortedByDescending { it.durationSec }
            LibrarySortMode.DURATION_ASC -> filtered.sortedBy { it.durationSec }
        }
    }
}
