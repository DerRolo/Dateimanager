package de.dateimanager.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Hänger-Melder: Ein Wächter-Thread prüft alle 0,5 s, ob der Haupt-Thread (Oberfläche) noch reagiert.
 * Hängt er länger als 2,5 s (und nochmals ab 6 s), wird festgehalten, woran er gerade arbeitet.
 * Das Protokoll kann über die Glocke angesehen und geteilt werden – damit lässt sich die Ursache finden.
 */
object HangWatch {

    private const val FIRST_MS = 2500L
    private const val SECOND_MS = 6000L
    private const val MAX_BYTES = 60_000

    @Volatile
    private var started = false
    private val pong = AtomicLong(0L)
    private var file: File? = null
    private val main = Handler(Looper.getMainLooper())

    /** Anzahl gespeicherter Hänger (für die Anzeige). */
    var count by mutableStateOf(0)
        private set

    fun start(ctx: Context) {
        if (started) return
        started = true
        val f = File(ctx.filesDir, "haenger.txt")
        file = f
        count = countIn(f)
        // Abstürze mitschreiben (danach normal weiter wie ohne Recorder)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            recordCrash(t, e)
            if (previous != null) previous.uncaughtException(t, e) else System.exit(2)
        }
        pong.set(SystemClock.uptimeMillis())
        val th = Thread({
            var stage = 0
            while (true) {
                main.post { pong.set(SystemClock.uptimeMillis()) }
                try {
                    Thread.sleep(500)
                } catch (e: InterruptedException) {
                    return@Thread
                }
                val stalled = SystemClock.uptimeMillis() - pong.get()
                if (stalled < 1000) {
                    stage = 0
                } else if (stage == 0 && stalled >= FIRST_MS) {
                    stage = 1
                    record(stalled)
                } else if (stage == 1 && stalled >= SECOND_MS) {
                    stage = 2
                    record(stalled)
                }
            }
        }, "Haenger-Melder")
        th.isDaemon = true
        th.start()
    }

    private fun record(stalledMs: Long) {
        val f = file ?: return
        try {
            val stack = Looper.getMainLooper().thread.stackTrace
            val sb = StringBuilder()
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.GERMANY).format(Date())
            sb.append("=== ").append(time)
                .append(" · Version ").append(BuildConfig.VERSION_NAME)
                .append(" · Oberfläche hängt seit ").append(stalledMs / 100 / 10.0).append(" s ===\n")
            for ((i, e) in stack.withIndex()) {
                if (i >= 60) break
                sb.append("  at ").append(e.toString()).append('\n')
            }
            // Laufende Hintergrundprozesse dazu (Hinweis, was gleichzeitig passiert)
            val tasks = BgTasks.list.toList()
            if (tasks.isNotEmpty()) {
                sb.append("  Hintergrund: ").append(tasks.joinToString(", ") { it.title + " " + it.detail }).append('\n')
            }
            sb.append('\n')
            synchronized(this) {
                val old = if (f.exists()) f.readText() else ""
                var all = old + sb.toString()
                if (all.length > MAX_BYTES) all = all.substring(all.length - MAX_BYTES)
                f.writeText(all)
            }
            val n = countIn(f)
            main.post { count = n }
        } catch (e: Exception) {
        }
    }

    /** Freie Notiz ins Fehler-Protokoll (z. B. welche Ordner nicht beschreibbar waren). */
    fun note(title: String, lines: List<String>) {
        val f = file ?: return
        try {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.GERMANY).format(Date())
            val sb = StringBuilder()
            sb.append("=== ").append(time).append(" · Version ").append(BuildConfig.VERSION_NAME)
                .append(" · ").append(title).append(" ===\n")
            sb.append("Android ").append(android.os.Build.VERSION.RELEASE)
                .append(" · ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append('\n')
            for (l in lines.take(30)) sb.append("  ").append(l).append('\n')
            sb.append('\n')
            synchronized(this) {
                val old = if (f.exists()) f.readText() else ""
                var all = old + sb.toString()
                if (all.length > MAX_BYTES) all = all.substring(all.length - MAX_BYTES)
                f.writeText(all)
            }
            val n = countIn(f)
            main.post { count = n }
        } catch (e: Exception) {
        }
    }

    /** Absturz festhalten: Fehlerart, Meldung und komplette Ursache. Läuft im sterbenden Thread, daher direkt schreiben. */
    private fun recordCrash(t: Thread, e: Throwable) {
        val f = file ?: return
        try {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.GERMANY).format(Date())
            val sb = StringBuilder()
            sb.append("=== ").append(time)
                .append(" · Version ").append(BuildConfig.VERSION_NAME)
                .append(" · ABSTURZ im Thread ").append(t.name).append(" ===\n")
            sb.append("Android ").append(android.os.Build.VERSION.RELEASE)
                .append(" · ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
                .append(" · Speicher max ").append(Runtime.getRuntime().maxMemory() / (1024 * 1024)).append(" MB\n")
            val tasks = try { BgTasks.list.toList() } catch (x: Exception) { emptyList() }
            if (tasks.isNotEmpty()) {
                sb.append("Hintergrund: ").append(tasks.joinToString(", ") { it.title + " " + it.detail }).append('\n')
            }
            val trace = e.stackTraceToString().lines()
            for ((i, line) in trace.withIndex()) {
                if (i >= 80) break
                sb.append(line).append('\n')
            }
            sb.append('\n')
            synchronized(this) {
                val old = if (f.exists()) f.readText() else ""
                var all = old + sb.toString()
                if (all.length > MAX_BYTES) all = all.substring(all.length - MAX_BYTES)
                f.writeText(all)
            }
        } catch (x: Throwable) {
        }
    }

    private fun countIn(f: File): Int = try {
        if (f.exists()) f.readLines().count { it.startsWith("=== ") } else 0
    } catch (e: Exception) {
        0
    }

    fun read(): String = try {
        file?.takeIf { it.exists() }?.readText() ?: ""
    } catch (e: Exception) {
        ""
    }

    fun clear() {
        try {
            file?.delete()
        } catch (e: Exception) {
        }
        count = 0
    }
}
