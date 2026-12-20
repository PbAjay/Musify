package com.ajayrajesh.musify.security

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Clean-room Local Crash-Safe Diagnostics Store for Musify v1.6.2.
 *
 * - Captures uncaught exceptions locally in private app storage (`filesDir/crash_logs/`)
 *   before delegating cleanly to the OS default handler.
 * - Keeps at most [MAX_REPORTS] rolling logs and never uploads anything off-device.
 */
data class LocalCrashReport(
    val id: String,
    val timestampMs: Long,
    val threadName: String,
    val summary: String,
    val fullText: String
)

object MusifyCrashLogStore {
    private const val DIR_NAME = "crash_logs"
    private const val MAX_REPORTS = 5
    private const val MAX_REPORT_CHARS = 12_000

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                recordException(crashDir(appCtx), thread.name, throwable)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun recordException(
        dir: File,
        threadName: String,
        throwable: Throwable,
        nowMs: Long = System.currentTimeMillis()
    ): File? {
        return try {
            dir.mkdirs()
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val trace = sw.toString().take(MAX_REPORT_CHARS)
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(nowMs))
            val summary = "${throwable.javaClass.simpleName}: ${throwable.message?.take(120) ?: "No message"}"
            val body = buildString {
                append("Musify Local Crash Report\n")
                append("Time: ").append(stamp).append('\n')
                append("Thread: ").append(threadName).append('\n')
                append("Summary: ").append(summary).append('\n')
                append("Device: ").append(Build.MANUFACTURER ?: "Android").append(' ')
                    .append(Build.MODEL ?: "Device").append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
                append("---\n")
                append(trace)
            }
            val file = File(dir, "crash_${nowMs}.log")
            file.writeText(body, Charsets.UTF_8)
            pruneOld(dir)
            file
        } catch (_: Exception) {
            null
        }
    }

    fun listReports(context: Context): List<LocalCrashReport> = listReportsInDir(crashDir(context.applicationContext))

    fun listReportsInDir(dir: File): List<LocalCrashReport> {
        if (!dir.exists()) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?.take(MAX_REPORTS)
            ?.mapNotNull { f ->
                runCatching {
                    val txt = f.readText(Charsets.UTF_8)
                    val lines = txt.lineSequence().take(8).toList()
                    val thread = lines.firstOrNull { it.startsWith("Thread:") }?.substringAfter(":")?.trim().orEmpty()
                    val summary = lines.firstOrNull { it.startsWith("Summary:") }?.substringAfter(":")?.trim()
                        ?: f.name
                    val ts = Regex("""crash_(\d+)\.log""").find(f.name)?.groupValues?.getOrNull(1)?.toLongOrNull()
                        ?: f.lastModified()
                    LocalCrashReport(f.name, ts, thread, summary, txt)
                }.getOrNull()
            }
            .orEmpty()
    }

    fun clearAll(context: Context): Int = clearDir(crashDir(context.applicationContext))

    fun clearDir(dir: File): Int {
        if (!dir.exists()) return 0
        var count = 0
        dir.listFiles()?.forEach { f ->
            if (f.isFile && runCatching { f.delete() }.getOrDefault(false)) count++
        }
        return count
    }

    private fun pruneOld(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        for (old in files.drop(MAX_REPORTS)) {
            runCatching { old.delete() }
        }
    }

    private fun crashDir(context: Context): File = File(context.filesDir, DIR_NAME)
}
