package de.dateimanager.app

import android.app.Application
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

// ---------- Update-System über GitHub-Releases ----------
// Der Build-Workflow legt bei jedem Push ein Release "vN" mit der APK an.
// Die App fragt die Releases ab, schlägt die neueste Version vor und installiert sie.

/** Eine veröffentlichte Version. apkUrl = null, wenn im Release keine APK hängt. */
data class AppRelease(
    val version: Int,
    val title: String,
    val notes: String,
    val date: Long,
    val apkUrl: String?,
    val apkSize: Long
)

/** Reiner Netzwerkteil (ohne UI-Zustand). */
object Updater {

    private fun connect(url: String, accept: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Dateimanager-App")
        c.setRequestProperty("Accept", accept)
        return c
    }

    private fun parseDate(s: String): Long = try {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        f.parse(s)?.time ?: 0L
    } catch (e: Exception) {
        0L
    }

    /** Alle Releases, neueste zuerst. */
    fun fetch(repo: String): List<AppRelease> {
        val c = connect("https://api.github.com/repos/$repo/releases?per_page=50", "application/vnd.github+json")
        try {
            when (val code = c.responseCode) {
                200 -> {}
                404 -> throw IOException("Repo nicht gefunden oder privat")
                403, 429 -> throw IOException("GitHub-Abfragelimit erreicht, später erneut versuchen")
                else -> throw IOException("Serverantwort $code")
            }
            val text = c.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(text)
            val out = ArrayList<AppRelease>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optBoolean("draft") || o.optBoolean("prerelease")) continue
                val tag = if (o.isNull("tag_name")) "" else o.optString("tag_name")
                val v = tag.trimStart('v', 'V').toIntOrNull() ?: continue
                var url: String? = null
                var size = 0L
                val assets = o.optJSONArray("assets")
                if (assets != null) {
                    for (j in 0 until assets.length()) {
                        val a = assets.getJSONObject(j)
                        if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                            url = a.optString("browser_download_url")
                            size = a.optLong("size")
                            break
                        }
                    }
                }
                val title = if (o.isNull("name")) "" else o.optString("name")
                val notes = if (o.isNull("body")) "" else o.optString("body").trim()
                val date = if (o.isNull("published_at")) 0L else parseDate(o.optString("published_at"))
                out.add(AppRelease(v, title.ifBlank { "Version $v" }, notes, date, url, size))
            }
            return out.sortedByDescending { it.version }
        } finally {
            c.disconnect()
        }
    }

    /** Lädt die APK herunter. active() = false bricht ab. */
    fun download(url: String, dest: File, onProgress: (Float) -> Unit, active: () -> Boolean) {
        val c = connect(url, "application/octet-stream")
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IOException("Serverantwort $code")
            val total = c.contentLengthLong
            val tmp = File(dest.path + ".part")
            c.inputStream.use { inp ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        if (!active()) throw IOException("Abgebrochen")
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0 && done - last >= 256 * 1024) {
                            last = done
                            onProgress(done.toFloat() / total)
                        }
                    }
                }
            }
            if (total > 0 && tmp.length() != total) {
                tmp.delete()
                throw IOException("Download unvollständig")
            }
            dest.delete()
            if (!tmp.renameTo(dest)) throw IOException("Speichern fehlgeschlagen")
            onProgress(1f)
        } finally {
            c.disconnect()
        }
    }
}

/** Zustand für Einstellungen, Pop-up, Versionsliste und Download. */
class UpdateManager(
    private val app: Application,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val toast: (String) -> Unit
) {
    val repo: String = BuildConfig.GITHUB_REPO
    val current: Int = BuildConfig.VERSION_CODE
    val currentName: String = BuildConfig.VERSION_NAME

    var releases by mutableStateOf<List<AppRelease>>(emptyList())
        private set

    /** Fehlermeldung beim Herunterladen/Installieren (Dialog mit "Im Browser öffnen"). */
    var failure by mutableStateOf<String?>(null)
        private set

    fun clearFailure() {
        failure = null
    }

    /** Ausweg: neueste Version im Browser herunterladen. */
    fun openInBrowser() {
        failure = null
        try {
            app.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$repo/releases/latest"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            toast("Kein Browser gefunden")
        }
    }
    var checking by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var lastCheck by mutableStateOf(prefs.getLong("upd_last", 0L))
        private set
    var autoCheck by mutableStateOf(prefs.getBoolean("upd_auto", true))
        private set

    /** Pop-up "Update verfügbar" (null = keins). */
    var prompt by mutableStateOf<AppRelease?>(null)

    /** Versionsansicht geöffnet. */
    var showVersions by mutableStateOf(false)

    var downloading by mutableStateOf<AppRelease?>(null)
        private set
    var progress by mutableStateOf(0f)
        private set

    private var job: Job? = null
    private var lastAttempt = 0L

    /** Neueste Version mit APK. */
    val newest: AppRelease? get() = releases.firstOrNull { it.apkUrl != null }

    /** Neuere Version als die installierte, sonst null. */
    val available: AppRelease? get() = newest?.takeIf { it.version > current }

    fun updateAutoCheck(v: Boolean) {
        autoCheck = v
        prefs.edit().putBoolean("upd_auto", v).apply()
    }

    private var firstRun = true

    /**
     * Bei jedem App-Start im Hintergrund suchen. Beim Zurückkehren in die laufende App
     * höchstens alle 3 Stunden; nach einem Versuch frühestens nach 10 Minuten erneut.
     */
    fun autoCheckIfDue() {
        if (!autoCheck || repo.isBlank()) return
        val now = System.currentTimeMillis()
        if (lastAttempt > 0L && now - lastAttempt < 10 * 60_000L) return
        if (!firstRun && now - lastCheck < 3 * 3_600_000L) return
        firstRun = false
        check(false)
    }

    /** manual = vom Nutzer angestoßen: zeigt immer ein Ergebnis. */
    fun check(manual: Boolean) {
        if (checking) return
        if (repo.isBlank()) {
            status = "Keine Update-Quelle (lokal gebaute Version)"
            if (manual) toast(status)
            return
        }
        checking = true
        lastAttempt = System.currentTimeMillis()
        status = "Suche nach Updates …"
        scope.launch {
            val task = BgTasks.start("Nach Updates suchen")
            val res = try {
                withContext(Dispatchers.IO) { runCatching { Updater.fetch(repo) } }
            } finally {
                BgTasks.end(task)
            }
            checking = false
            res.onSuccess { list ->
                releases = list
                lastCheck = System.currentTimeMillis()
                prefs.edit().putLong("upd_last", lastCheck).apply()
                val a = available
                if (a != null) {
                    status = "Version ${a.version} verfügbar"
                    val skipped = prefs.getInt("upd_skip", 0)
                    if (manual || a.version > skipped) prompt = a
                } else {
                    status = "Du hast die neueste Version"
                    if (manual) toast(status)
                }
            }.onFailure { e ->
                status = "Update-Suche fehlgeschlagen" + (e.message?.let { ": $it" } ?: "")
                if (manual) toast(status)
            }
        }
    }

    /** Pop-up für diese Version nicht mehr automatisch zeigen. */
    fun skip(r: AppRelease) {
        prefs.edit().putInt("upd_skip", r.version).apply()
        prompt = null
    }

    fun openVersions() {
        showVersions = true
        if (releases.isEmpty()) check(false)
    }

    fun canInstall(r: AppRelease): Boolean = r.apkUrl != null && r.version >= current

    fun install(r: AppRelease) {
        val url = r.apkUrl
        if (url == null) {
            toast("In dieser Version ist keine APK enthalten")
            return
        }
        if (r.version < current) {
            toast("Android installiert keine ältere Version über eine neuere")
            return
        }
        prompt = null
        if (!app.packageManager.canRequestPackageInstalls()) {
            try {
                app.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
            }
            toast("Bitte „Aus dieser Quelle zulassen“ einschalten und dann erneut auf Installieren tippen")
            return
        }
        // Genug freier Speicher? (APK + Puffer für die Installation)
        val need = (if (r.apkSize > 0) r.apkSize * 2 else 40L * 1024 * 1024) + 20L * 1024 * 1024
        val free = app.cacheDir.usableSpace
        if (free in 1 until need) {
            failure = "Zu wenig freier Speicher: ${Fs.formatSize(free)} frei, etwa ${Fs.formatSize(need)} nötig. " +
                "Lösche ein paar Dateien (z. B. im Ausmisten) oder lade die App im Browser herunter."
            return
        }
        job?.cancel()
        downloading = r
        progress = 0f
        job = scope.launch {
            val task = BgTasks.start("Update herunterladen: Version ${r.version}")
            try {
            val dir = File(app.cacheDir, "updates")
            val dest = File(dir, "Dateimanager-v${r.version}.apk")
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    dir.mkdirs()
                    dir.listFiles()?.forEach { if (it.name != dest.name) it.delete() }
                    Updater.download(url, dest, { p -> progress = p }) { isActive }
                }
            }
            val wasCancelled = downloading == null
            downloading = null
            if (wasCancelled) return@launch
            res.onSuccess { startInstall(dest) }
                .onFailure { e ->
                    failure = "Download fehlgeschlagen" + (e.message?.let { ": $it" } ?: "") +
                        ". Du kannst die neueste Version auch im Browser herunterladen."
                }
            } finally {
                BgTasks.end(task)
            }
        }
    }

    fun cancelDownload() {
        downloading = null
        job?.cancel()
    }

    private fun startInstall(f: File) {
        try {
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", f)
            app.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            failure = "Die Installation konnte nicht gestartet werden. Lade die App im Browser herunter und installiere sie von dort."
        }
    }
}
