package de.dateimanager.app

import android.app.Application
import android.content.SharedPreferences
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

// ---------- Ausmisten: Bilder durchwischen (behalten / später / weg) ----------

enum class SortVerdict { Keep, Later }

/** DeleteBoth = Karte und ihr "bleibt"-Partner zusammen in den Papierkorb (nach unten wischen). */
enum class SortAction { Keep, Later, Delete, DeleteBoth }

/** Rückmeldung oben im Ausmisten (mit "Rückgängig"). */
class SortFeedback(val id: Long, val text: String, val argb: Long, val canUndo: Boolean, val action: String? = null)

/** Offene Android-Abfrage ("Zulassen?") – wird von der Oberfläche gestartet. */
class SystemRequest(val id: Long, val sender: IntentSender, val trash: Boolean, val items: List<FileItem>, val uris: List<Uri>)

enum class SortMode(val label: String) {
    Suggest("Vorschläge"), Open("Alle offen"), Later("Später"), Kept("Behalten")
}

enum class SortReason(val label: String, val argb: Long) {
    Dark("Fast schwarz", 0xFF37474F),
    Blank("Fast leer", 0xFF607D8B),
    Dup("Doppelt", 0xFFFB8C00),
    Similar("Ähnlich", 0xFFF9A825),
    OldShot("Alter Screenshot", 0xFF1E88E5),
    Blurry("Evtl. unscharf", 0xFF8E24AA)
}

/** Woher ein Bild stammt. WhatsApp speichert keine Chat-Zuordnung im Dateisystem, nur empfangen/gesendet. */
enum class SortSource(val label: String) {
    All("Alle Quellen"), WhatsApp("WhatsApp empfangen"), WhatsAppSent("WhatsApp gesendet"),
    Messenger("Andere Messenger"), Screenshots("Screenshots"), Camera("Kamera"),
    Downloads("Downloads"), Other("Sonstige");

    companion object {
        private val MESSENGER = listOf(
            "telegram", "signal", "snapchat", "instagram", "messenger", "threema", "viber", "facebook"
        )

        fun of(path: String): SortSource {
            val p = path.lowercase()
            return when {
                p.contains("whatsapp") -> if (p.contains("/sent/")) WhatsAppSent else WhatsApp
                MESSENGER.any { p.contains(it) } -> Messenger
                p.contains("screenshot") || p.contains("screenrecord") || p.contains("screen record") -> Screenshots
                p.contains("/dcim/") -> Camera
                p.contains("/download") -> Downloads
                else -> Other
            }
        }
    }
}

/** Löschvorschlag. partner = das Bild, das bei "Doppelt"/"Ähnlich" behalten werden soll. */
data class Suggestion(val reason: SortReason, val partner: String? = null)

private class SortStep(
    val items: List<FileItem>,
    val prev: List<SortVerdict?>,
    val trash: List<String>?,
    /** Über Android gelöscht (Android-Papierkorb): zum Zurückholen braucht es wieder eine Erlaubnis. */
    val systemUris: List<Uri>? = null
)

private class SortOpts(val dark: Boolean, val dup: Boolean, val blur: Boolean, val shots: Boolean)

class Sorter(
    private val app: Application,
    private val prefs: SharedPreferences,
    private val marks: Marks,
    private val scope: CoroutineScope,
    private val roots: () -> List<Root>,
    private val toast: (String) -> Unit
) {
    private val verdictFile = File(app.filesDir, "ausmisten.tsv")
    private val cacheFile = File(app.filesDir, "bildanalyse.tsv")
    private var cache: ConcurrentHashMap<String, ImgInfo>? = null
    private val steps = ArrayList<SortStep>()
    private var job: Job? = null

    companion object {
        /** Wenige Hintergrund-Threads mit niedriger Priorität, damit die Oberfläche flüssig bleibt. */
        /** Ab so vielen ungeprüften Bildern wird die App während der Prüfung gesperrt. */
        private const val BLOCK_MIN = 150
        /** Wenig Arbeitsspeicher (z. B. ältere/kleine Handys): sparsamer arbeiten. */
        val LOW_MEMORY: Boolean = Runtime.getRuntime().maxMemory() < 260L * 1024 * 1024
        private val WORKERS = if (LOW_MEMORY) 1 else (Runtime.getRuntime().availableProcessors() - 2).coerceIn(1, 3)
        private val bg: CoroutineDispatcher = Executors.newFixedThreadPool(WORKERS) { r ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                r.run()
            }, "Ausmisten").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }
    private val verdictVersion = AtomicLong(0L)
    private var writtenVersion = 0L
    private val writeLock = Any()

    // ---------- Zustand ----------

    var verdicts by mutableStateOf(loadVerdicts())
        private set
    var items by mutableStateOf<List<FileItem>>(emptyList())
        private set
    /** Zählt hoch, wenn neue Bildinfos da sind (statt die ganze Tabelle als State zu kopieren). */
    var infoTick by mutableStateOf(0)
        private set
    var suggestions by mutableStateOf<Map<String, Suggestion>>(emptyMap())
        private set
    private var hidden by mutableStateOf<Set<String>>(emptySet())
    private var front by mutableStateOf<String?>(null)

    var mode by mutableStateOf(SortMode.Open)
    var source by mutableStateOf(SortSource.All)
    var reason by mutableStateOf<SortReason?>(null)
    var loading by mutableStateOf(false)
        private set
    var progress by mutableStateOf(0f)
        private set
    var progressText by mutableStateOf("")
        private set
    var deletedCount by mutableStateOf(0)
        private set
    var freedBytes by mutableStateOf(0L)
        private set
    var canUndo by mutableStateOf(false)
        private set

    /** Erst nach "Ausmisten starten" wird geladen und geprüft. */
    var started by mutableStateOf(prefs.getBoolean("sort_started", false))
        private set
    var fullscreen by mutableStateOf(prefs.getBoolean("sort_full", false))
        private set
    /** Große Prüfung läuft: App wird mit Fortschrittsanzeige gesperrt. */
    var blocking by mutableStateOf(false)
        private set
    /** Noch nicht geprüfte Bilder (z. B. nach "Pausieren"). */
    var unchecked by mutableStateOf(0)
        private set
    var etaText by mutableStateOf("")
        private set
    private var userPaused = false

    fun start() {
        started = true
        prefs.edit().putBoolean("sort_started", true).apply()
        userPaused = false
        open()
    }

    fun pause() {
        userPaused = true
        job?.cancel()
    }

    /** Ähnliche/Doppelte als Paar zeigen (kleines "bleibt"-Bild, Tauschen, Beide weg). Aus = einfach alle Bilder einzeln. */
    var pairs by mutableStateOf(prefs.getBoolean("sort_pairs", true))
        private set

    fun updatePairs(v: Boolean) {
        pairs = v
        prefs.edit().putBoolean("sort_pairs", v).apply()
    }

    var feedback by mutableStateOf<SortFeedback?>(null)
        private set
    private var feedbackId = 0L

    private fun say(text: String, argb: Long, undo: Boolean = true, action: String? = null) {
        feedback = SortFeedback(++feedbackId, text, argb, undo, action)
    }

    // ---------- Löschen mit Android-Erlaubnis (Ordner ohne Schreibrecht, z. B. SD-Karte) ----------

    /** Bilder, die gelöscht werden sollen, aber auf deine Erlaubnis warten. */
    var waitingPermission by mutableStateOf<List<FileItem>>(emptyList())
        private set
    var systemRequest by mutableStateOf<SystemRequest?>(null)
        private set
    private var requestId = 0L

    /** "Erlauben" gedrückt: eine Android-Abfrage für alle wartenden Bilder. */
    fun requestPermissionDelete() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val list = waitingPermission
        if (list.isEmpty() || systemRequest != null) return
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                val m: Map<String, Uri> =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) SystemTrash.urisFor(app, list.map { it.path }) else emptyMap()
                val found = list.filter { m[it.path] != null }
                val uris = found.mapNotNull { m[it.path] }
                val sender: IntentSender? =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) SystemTrash.request(app, uris, true) else null
                Triple(found, uris, sender)
            }
            val sender = res.third
            if (sender == null) {
                cancelWaiting()
                toast("Android erlaubt das Löschen dieser Dateien nicht")
                return@launch
            }
            // Was Android nicht kennt, kann auch so nicht gelöscht werden
            val missing = list.filter { f -> res.first.none { it.path == f.path } }
            if (missing.isNotEmpty()) restoreHidden(missing.map { it.path })
            systemRequest = SystemRequest(++requestId, sender, true, res.first, res.second)
        }
    }

    /** Antwort von Android auf die Abfrage. */
    fun onSystemResult(id: Long, ok: Boolean) {
        val r = systemRequest ?: return
        if (r.id != id) return
        systemRequest = null
        val paths = r.items.map { it.path }.toSet()
        if (r.trash) {
            waitingPermission = waitingPermission.filter { it.path !in paths }
            if (ok) {
                items = items.filter { it.path !in paths }
                hidden = hidden - paths
                if (verdicts.keys.any { it in paths }) {
                    verdicts = verdicts - paths
                    saveVerdicts()
                }
                deletedCount += r.items.size
                freedBytes += r.items.sumOf { it.size }
                push(SortStep(r.items, r.items.map { null }, null, r.uris))
                say(
                    (if (r.items.size == 1) "In den Android-Papierkorb" else "${r.items.size} in den Android-Papierkorb"),
                    0xFFE53935
                )
            } else {
                restoreHidden(paths.toList())
                say("Nicht gelöscht", 0xFF757575, undo = false)
            }
            // Inzwischen weitere gesammelt? Bei erlaubtem "Medien verwalten" gleich weiter
            if (waitingPermission.isNotEmpty() && autoAllowed()) requestPermissionDelete()
        } else if (ok) {
            items = (items + r.items).distinctBy { it.path }.sortedByDescending { it.modified }
            unmarkGone(paths)
            front = r.items.lastOrNull()?.path
            deletedCount = (deletedCount - r.items.size).coerceAtLeast(0)
            say("Zurückgeholt", 0xFF1E88E5, undo = false)
        }
    }

    /** "Medien verwalten" ist erlaubt: Android-Abfragen laufen ohne Dialog durch. */
    fun autoAllowed(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && MediaStore.canManageMedia(app)

    /** Wartende Bilder wieder anzeigen (Abbruch). */
    fun cancelWaiting() {
        restoreHidden(waitingPermission.map { it.path })
        waitingPermission = emptyList()
    }

    private fun restoreHidden(paths: List<String>) {
        hidden = hidden - paths.toSet()
        unmarkGone(paths)
    }

    /** Rückgängig für Android-Papierkorb: Android fragt "Wiederherstellen?". */
    private fun requestUntrash(step: SortStep) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val uris = step.systemUris ?: return
        scope.launch {
            val sender = withContext(Dispatchers.IO) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) SystemTrash.request(app, uris, false) else null
            }
            if (sender == null) {
                toast("Wiederherstellen über Android nicht möglich")
                return@launch
            }
            systemRequest = SystemRequest(++requestId, sender, false, step.items, uris)
        }
    }

    fun clearFeedback(id: Long) {
        if (feedback?.id == id) feedback = null
    }

    /** Partner, der bei dieser Karte als "bleibt" gezeigt wird (nur wenn Paare an). */
    fun pairPartner(p: String): String? = if (pairs) activeSuggestion(p)?.partner else null

    fun updateFullscreen(v: Boolean) {
        fullscreen = v
        prefs.edit().putBoolean("sort_full", v).apply()
    }

    // ---------- Einstellungen ----------

    var withVideos by mutableStateOf(prefs.getBoolean("sort_videos", false))
        private set
    var useDark by mutableStateOf(prefs.getBoolean("sort_dark", true))
        private set
    var useDup by mutableStateOf(prefs.getBoolean("sort_dup", true))
        private set
    var useBlur by mutableStateOf(prefs.getBoolean("sort_blur", true))
        private set
    var useShots by mutableStateOf(prefs.getBoolean("sort_shots", true))
        private set

    fun setVideos(v: Boolean) {
        withVideos = v
        prefs.edit().putBoolean("sort_videos", v).apply()
        items = emptyList()
        restart()
    }

    fun setDark(v: Boolean) {
        useDark = v
        prefs.edit().putBoolean("sort_dark", v).apply()
        refreshSuggestions()
    }

    fun setDup(v: Boolean) {
        useDup = v
        prefs.edit().putBoolean("sort_dup", v).apply()
        refreshSuggestions()
    }

    fun setBlur(v: Boolean) {
        useBlur = v
        prefs.edit().putBoolean("sort_blur", v).apply()
        refreshSuggestions()
    }

    fun setShots(v: Boolean) {
        useShots = v
        prefs.edit().putBoolean("sort_shots", v).apply()
        refreshSuggestions()
    }

    // ---------- Abgeleitete Listen ----------
    // Alles wird in EINEM Durchlauf im Hintergrund berechnet (snapshotFlow + Default-Thread).
    // Die Oberfläche liest nur das fertige Ergebnis "view" – nie Schleifen über 10.000 Bilder auf dem Haupt-Thread.

    /** Favoriten und gesperrte Dateien gelten automatisch als "behalten". */
    fun excluded(p: String): Boolean = marks.isLocked(p) || p in marks.favorites

    private val sourceCache = ConcurrentHashMap<String, SortSource>()

    fun sourceOf(p: String): SortSource = sourceCache.getOrPut(p) { SortSource.of(p) }

    /** Ergebnis für die Oberfläche. */
    class SortView(
        val deck: List<FileItem>,
        val counts: Map<SortMode, Int>,
        val reasonCounts: Map<SortReason, Int>,
        val sourceCounts: Map<SortSource, Int>,
        val byPath: Map<String, FileItem>,
        val ready: Boolean
    )

    var view by mutableStateOf(SortView(emptyList(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), false))
        private set

    /**
     * Sofort ausgeblendete Karten (Pfad -> Aktionsnummer). Die Karte verschwindet direkt beim Wischen,
     * ohne auf die Neuberechnung im Hintergrund zu warten. Wird aufgeräumt, sobald die Berechnung nachgezogen hat.
     */
    var instantGone by mutableStateOf<Map<String, Long>>(emptyMap())
        private set
    private var actionSeq = 0L

    private fun markGone(paths: Collection<String>) {
        actionSeq++
        val m = HashMap(instantGone)
        for (p in paths) m[p] = actionSeq
        instantGone = m
    }

    private fun unmarkGone(paths: Collection<String>) {
        if (instantGone.isEmpty()) return
        instantGone = instantGone - paths.toSet()
    }

    /** Die nächsten n Karten (ohne gerade weggewischte). Billig: läuft nur bis n Treffer. */
    fun deckWindow(n: Int): List<FileItem> {
        val gone = instantGone
        val out = ArrayList<FileItem>(n)
        for (f in view.deck) {
            if (f.path in gone) continue
            out.add(f)
            if (out.size >= n) break
        }
        return out
    }

    val deckCount: Int get() = (view.deck.size - instantGone.size).coerceAtLeast(0)

    fun item(p: String): FileItem? = view.byPath[p]

    val deck: List<FileItem> get() = view.deck
    val counts: Map<SortMode, Int> get() = view.counts
    val reasonCounts: Map<SortReason, Int> get() = view.reasonCounts
    val sourceCounts: Map<SortSource, Int> get() = view.sourceCounts

    /** Vorschläge sind berechnet (vorher nicht "Keine Vorschläge" anzeigen). */
    var suggestionsReady by mutableStateOf(false)
        private set

    /** Vorschlag nur, solange das zu behaltende Partnerbild noch existiert (nie alle Kopien löschen). */
    fun activeSuggestion(p: String): Suggestion? {
        val s = suggestions[p] ?: return null
        val partner = s.partner
        if (partner != null && (partner !in view.byPath || partner in hidden)) return null
        return s
    }

    private class SortInputs(
        val items: List<FileItem>,
        val verdicts: Map<String, SortVerdict>,
        val sugg: Map<String, Suggestion>,
        val hidden: Set<String>,
        val front: String?,
        val mode: SortMode,
        val source: SortSource,
        val reason: SortReason?,
        val fav: Set<String>,
        val locked: Set<String>,
        val seq: Long
    )

    private fun buildView(i: SortInputs): SortView {
        val alive = HashMap<String, FileItem>(i.items.size * 2)
        for (f in i.items) alive[f.path] = f
        val lockedPrefixes = i.locked.map { "$it/" }
        fun excl(p: String): Boolean {
            if (p in i.fav || p in i.locked) return true
            for (l in lockedPrefixes) if (p.startsWith(l)) return true
            return false
        }
        fun act(p: String): Suggestion? {
            val s = i.sugg[p] ?: return null
            val pt = s.partner
            if (pt != null && (pt !in alive || pt in i.hidden)) return null
            return s
        }
        var sug = 0
        var open = 0
        var later = 0
        var kept = 0
        var allOpen = 0
        val reasonCounts = HashMap<SortReason, Int>()
        val sourceCounts = HashMap<SortSource, Int>()
        val openList = ArrayList<FileItem>()
        val sugList = ArrayList<Pair<FileItem, Suggestion>>()
        val verdictItems = HashMap<String, FileItem>()
        for (f in i.items) {
            val p = f.path
            if (p in i.hidden) continue
            val src = sourceOf(p)
            val v = i.verdicts[p]
            val ex = v == null && excl(p)
            if (v == null && !ex) {
                sourceCounts[src] = (sourceCounts[src] ?: 0) + 1
                allOpen++
            }
            if (i.source != SortSource.All && src != i.source) continue
            when (v) {
                SortVerdict.Keep -> {
                    kept++
                    verdictItems[p] = f
                }
                SortVerdict.Later -> {
                    later++
                    verdictItems[p] = f
                }
                null -> if (!ex) {
                    open++
                    openList.add(f)
                    val sg = act(p)
                    if (sg != null) {
                        sug++
                        reasonCounts[sg.reason] = (reasonCounts[sg.reason] ?: 0) + 1
                        if (i.reason == null || sg.reason == i.reason) sugList.add(Pair(f, sg))
                    }
                }
            }
        }
        sourceCounts[SortSource.All] = allOpen
        val list: List<FileItem> = when (i.mode) {
            SortMode.Suggest -> sugList.sortedWith(
                compareBy<Pair<FileItem, Suggestion>>(
                    { it.second.reason.ordinal },
                    { it.second.partner ?: "" },
                    { -it.first.modified }
                )
            ).map { it.first }
            SortMode.Open -> openList
            SortMode.Later, SortMode.Kept -> {
                val want = if (i.mode == SortMode.Later) SortVerdict.Later else SortVerdict.Keep
                val out = ArrayList<FileItem>()
                for ((k, v) in i.verdicts) if (v == want) verdictItems[k]?.let { out.add(it) }
                out
            }
        }
        val fr = i.front
        val idx = if (fr == null) -1 else list.indexOfFirst { it.path == fr }
        val deck = if (idx > 0) {
            val m = list.toMutableList()
            m.add(0, m.removeAt(idx))
            m
        } else {
            list
        }
        val counts = mapOf(
            SortMode.Suggest to sug, SortMode.Open to open, SortMode.Later to later, SortMode.Kept to kept
        )
        return SortView(deck, counts, reasonCounts, sourceCounts, alive, true)
    }

    init {
        // Neu berechnen, sobald sich eine Eingabe ändert; veraltete Berechnungen werden abgebrochen.
        scope.launch {
            snapshotFlow {
                SortInputs(
                    items, verdicts, suggestions, hidden, front, mode, source, reason,
                    marks.favorites, marks.locked, actionSeq
                )
            }.collectLatest { inp ->
                view = withContext(Dispatchers.Default) { buildView(inp) }
                // Was die Berechnung schon berücksichtigt hat, muss nicht mehr extra ausgeblendet werden
                val seq = inp.seq
                if (instantGone.isNotEmpty()) instantGone = instantGone.filterValues { it > seq }
            }
        }
    }

    // ---------- Laden & Analysieren ----------

    /** Bildinfo (Auflösung usw.) für die Karte. Liest infoTick, damit die Anzeige nachzieht. */
    fun info(p: String): ImgInfo? {
        if (infoTick < 0) return null
        return cache?.get(p)
    }

    /**
     * Lädt die Bildliste und prüft nur neue/geänderte Bilder (die aber mit allen alten verglichen werden).
     * Zuerst wird die zuletzt gespeicherte Liste gezeigt, damit man sofort loslegen kann.
     */
    fun open() {
        if (!started) return
        if (job?.isActive == true) return
        val videos = withVideos
        val key = if (videos) "ausmisten_videos" else "ausmisten"
        job = scope.launch {
            if (items.isEmpty()) {
                val cached = withContext(bg) {
                    if (cache == null) cache = ConcurrentHashMap(Analyzer.load(cacheFile))
                    ListCache.get(app.filesDir, key)
                }
                if (cached != null) {
                    items = cached
                    infoTick++
                    recompute()
                }
            }
            loading = items.isEmpty()
            val loadTask = BgTasks.start("Ausmisten: Bildliste aktualisieren")
            val list = try {
                withContext(bg) {
                    if (cache == null) cache = ConcurrentHashMap(Analyzer.load(cacheFile))
                    val l = ArrayList<FileItem>()
                    l.addAll(Fs.media(app, Section.Images))
                    if (videos) l.addAll(Fs.media(app, Section.Videos))
                    l.sortByDescending { it.modified }
                    ListCache.put(app.filesDir, key, l)
                    l
                }
            } finally {
                BgTasks.end(loadTask)
            }
            val changed = list != items
            if (changed) items = list
            loading = false
            infoTick++
            if (changed) recompute()
            if (userPaused) {
                val c = cache
                val all = items
                unchecked = if (c == null) 0 else withContext(bg) {
                    all.count { f -> f.kind() == Kind.Image && fresh(c[f.path], f) == null }
                }
            } else {
                analyzeMissing()
            }
        }
    }

    /** Neu laden und prüfen (z. B. "Weiter prüfen" oder Videos ein/aus). */
    fun restart() {
        userPaused = false
        job?.cancel()
        job = null
        open()
    }

    private suspend fun analyzeMissing() {
        val c = cache ?: return
        val all = items
        val todo = withContext(bg) {
            all.filter { f -> f.kind() == Kind.Image && fresh(c[f.path], f) == null }
        }
        if (todo.isEmpty()) {
            progressText = ""
            unchecked = 0
            return
        }
        unchecked = todo.size
        blocking = todo.size >= BLOCK_MIN
        val task = BgTasks.start("Ausmisten: Bilder prüfen")
        etaText = ""
        val t0 = SystemClock.uptimeMillis()
        val step = maxOf(500, todo.size / 4)
        var done = 0
        var sinceSave = 0
        var sinceRecompute = 0
        var lastUi = 0L
        try {
            for (chunk in todo.chunked(24)) {
                val res = withContext(bg) {
                    coroutineScope {
                        chunk.map { f -> async { Pair(f.path, Analyzer.analyze(f.path, f.size, f.modified)) } }.awaitAll()
                    }
                }
                for ((p, i) in res) c[p] = i
                done += chunk.size
                sinceSave += chunk.size
                sinceRecompute += chunk.size
                // Oberfläche nur alle 0,5 s aktualisieren, nicht nach jedem Bild
                val now = SystemClock.uptimeMillis()
                if (now - lastUi > 500 || done == todo.size) {
                    lastUi = now
                    progress = done.toFloat() / todo.size
                    progressText = "Bilder werden geprüft … $done von ${todo.size} (wird gespeichert)"
                    unchecked = todo.size - done
                    BgTasks.update(task, "$done von ${todo.size} $etaText", done.toFloat() / todo.size)
                    if (done >= 48) {
                        val restSec = ((now - t0).toDouble() / done * (todo.size - done) / 1000.0).toLong()
                        etaText = "noch ca. " + (if (restSec < 60) "$restSec s" else "${restSec / 60} min")
                    }
                    infoTick++
                }
                // Zwischenstand sichern: nach einem Abbruch geht es hier weiter
                if (sinceSave >= 300) {
                    sinceSave = 0
                    saveCache()
                }
                if (sinceRecompute >= step) {
                    sinceRecompute = 0
                    recompute()
                }
            }
        } finally {
            BgTasks.end(task)
            progressText = ""
            etaText = ""
            blocking = false
            unchecked = todo.size - done
            withContext(NonCancellable) { saveCache() }
        }
        infoTick++
        recompute()
    }

    private suspend fun saveCache() {
        val c = cache ?: return
        val paths = items.mapTo(HashSet()) { it.path }
        withContext(bg) {
            val snap = HashMap<String, ImgInfo>()
            for ((p, i) in c) if (p in paths) snap[p] = i
            Analyzer.save(cacheFile, snap)
        }
    }

    /** Info nur verwenden, wenn die Datei seitdem nicht verändert wurde. */
    private fun fresh(i: ImgInfo?, f: FileItem): ImgInfo? =
        if (i != null && i.size == f.size && i.mod == f.modified) i else null

    fun refreshSuggestions() {
        scope.launch { recompute() }
    }

    private suspend fun recompute() {
        val list = items
        val c = cache ?: return
        val o = SortOpts(useDark, useDup, useBlur, useShots)
        val task = BgTasks.start("Ausmisten: Vorschläge berechnen")
        try {
            suggestions = withContext(bg) { compute(list, c, o) }
            suggestionsReady = true
        } finally {
            BgTasks.end(task)
        }
    }

    private fun compute(list: List<FileItem>, inf: Map<String, ImgInfo>, o: SortOpts): Map<String, Suggestion> {
        val out = HashMap<String, Suggestion>()
        val now = System.currentTimeMillis()
        val sim = ArrayList<FileItem>()
        val simInfo = ArrayList<ImgInfo>()

        // 1) Fast schwarz / fast leer
        for (f in list) {
            val i = fresh(inf[f.path], f) ?: continue
            if (!i.readable) continue
            val dark = i.mean < 24 && i.std < 14
            val blank = i.std < 5
            if (o.dark && dark) {
                out[f.path] = Suggestion(SortReason.Dark)
            } else if (o.dark && blank) {
                out[f.path] = Suggestion(SortReason.Blank)
            } else if (!dark && !blank && i.dhash != 0L) {
                sim.add(f)
                simInfo.add(i)
            }
        }

        // 2) Doppelte & ähnliche: das beste Bild der Gruppe bleibt, die anderen werden vorgeschlagen.
        // Schnell statt "jedes mit jedem": Hash in 6 Blöcke teilen. Bei höchstens 5 abweichenden Bits
        // ist mindestens ein Block identisch, also nur Bilder mit gleichem Block vergleichen.
        if (o.dup && sim.size >= 2) {
            val n = sim.size
            val hashes = LongArray(n) { simInfo[it].dhash }
            val parent = IntArray(n) { it }
            fun find(x: Int): Int {
                var a = x
                while (parent[a] != a) {
                    parent[a] = parent[parent[a]]
                    a = parent[a]
                }
                return a
            }
            val shifts = intArrayOf(0, 11, 22, 33, 44, 54)
            val widths = intArrayOf(11, 11, 11, 11, 10, 10)
            for (b in 0 until 6) {
                val mask = (1L shl widths[b]) - 1L
                val buckets = HashMap<Int, ArrayList<Int>>()
                for (i in 0 until n) {
                    val key = ((hashes[i] ushr shifts[b]) and mask).toInt()
                    buckets.getOrPut(key) { ArrayList() }.add(i)
                }
                for (bucket in buckets.values) {
                    if (bucket.size < 2) continue
                    for (x in 0 until bucket.size) {
                        val i = bucket[x]
                        val hi = hashes[i]
                        for (y in x + 1 until bucket.size) {
                            val j = bucket[y]
                            if (java.lang.Long.bitCount(hi xor hashes[j]) <= 5) {
                                val ra = find(i)
                                val rb = find(j)
                                if (ra != rb) parent[ra] = rb
                            }
                        }
                    }
                }
            }
            val groups = HashMap<Int, ArrayList<Int>>()
            for (i in 0 until n) groups.getOrPut(find(i)) { ArrayList() }.add(i)
            for (g in groups.values) {
                if (g.size < 2) continue
                val keep = g.maxWithOrNull(
                    compareBy<Int>(
                        { if (excluded(sim[it].path) || verdicts[sim[it].path] == SortVerdict.Keep) 1 else 0 },
                        { simInfo[it].pixels },
                        { if (SortSource.of(sim[it].path) == SortSource.Camera) 1 else 0 },
                        { sim[it].size }
                    )
                ) ?: continue
                val kh = hashes[keep]
                val kp = sim[keep].path
                for (i in g) {
                    if (i == keep) continue
                    val d = java.lang.Long.bitCount(hashes[i] xor kh)
                    out[sim[i].path] = Suggestion(if (d == 0) SortReason.Dup else SortReason.Similar, kp)
                }
            }
        }

        // 3) Alte Screenshots und unscharfe Bilder
        val month = now - 30L * 86_400_000L
        for (f in list) {
            if (out.containsKey(f.path)) continue
            if (o.shots && f.modified < month && SortSource.of(f.path) == SortSource.Screenshots) {
                out[f.path] = Suggestion(SortReason.OldShot)
                continue
            }
            val i = fresh(inf[f.path], f) ?: continue
            if (o.blur && i.readable && i.std > 25 && i.sharp < 40) out[f.path] = Suggestion(SortReason.Blurry)
        }
        return out
    }

    // ---------- Entscheiden & Rückgängig ----------

    /** Gibt false zurück, wenn nichts passiert ist (die Karte bleibt dann liegen). */
    fun decide(f: FileItem, a: SortAction): Boolean {
        if (front == f.path) front = null
        markGone(listOf(f.path))
        if (a == SortAction.Delete) return delete(listOf(f))
        if (a == SortAction.DeleteBoth) return deleteBoth(f)
        val v = if (a == SortAction.Keep) SortVerdict.Keep else SortVerdict.Later
        val prev = verdicts[f.path]
        verdicts = (verdicts - f.path) + (f.path to v)
        saveVerdicts()
        push(SortStep(listOf(f), listOf(prev), null))
        if (v == SortVerdict.Keep) say("Behalten", 0xFF43A047) else say("Für später gemerkt", 0xFFFFA000)
        return true
    }

    /** Karte und ihr Partnerbild zusammen löschen – ein Schritt, ein "Rückgängig". */
    fun deleteBoth(f: FileItem): Boolean {
        val p = pairPartner(f.path)
        val other = if (p != null) item(p) else null
        if (other == null) return delete(listOf(f))
        return delete(listOf(f, other), "Beide gelöscht")
    }

    /** Löschvorgänge, die noch im Hintergrund laufen (für ein sicheres "Rückgängig"). */
    private var pendingDeletes = 0
    private var undoQueued = 0

    /** Verschiebt in den Papierkorb (wiederherstellbar). */
    fun delete(list: List<FileItem>, label: String? = null): Boolean {
        val ok = list.filter { !marks.isProtected(it.path) }
        if (ok.isEmpty()) {
            unmarkGone(list.map { it.path })
            toast("Gesperrt – wird nicht gelöscht")
            return false
        }
        markGone(ok.map { it.path })
        val paths = ok.map { it.path }
        val prevMap = HashMap<String, SortVerdict?>()
        for (f in ok) prevMap[f.path] = verdicts[f.path]
        hidden = hidden + paths
        say(label ?: if (ok.size == 1) "In den Papierkorb" else "${ok.size} in den Papierkorb", 0xFFE53935)
        pendingDeletes++
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                val trashed = try {
                    Trash.moveToTrashGetPaths(roots(), ok.map { File(it.path) })
                } catch (e: Exception) {
                    emptyList<String>()
                }
                try {
                    Fs.scan(app, paths)
                } catch (e: Exception) {
                }
                val gone = HashSet<String>()
                for (p in paths) if (!File(p).exists()) gone.add(p)
                Pair(trashed, gone)
            }
            val gone = res.second
            val failed = paths.filter { it !in gone }
            if (failed.isNotEmpty()) {
                // Festhalten, welche Ordner betroffen sind (Fehler-Protokoll)
                HangWatch.note("Löschen ohne Schreibrecht", failed.map { p ->
                    val parent = File(p).parentFile
                    p + "  (Ordner beschreibbar: " + (parent?.canWrite() ?: false) + ")"
                })
                if (SystemTrash.supported) {
                    // Nicht zurück in den Stapel: warten auf deine Erlaubnis (ein Tipp für alle)
                    val failedItems = ok.filter { it.path in failed }
                    val known = waitingPermission.map { it.path }.toSet()
                    waitingPermission = waitingPermission + failedItems.filter { it.path !in known }
                    val n = waitingPermission.size
                    if (autoAllowed()) {
                        // "Medien verwalten" erlaubt: Android löscht ohne Nachfrage
                        requestPermissionDelete()
                    } else {
                        say(
                            if (n == 1) "1 Bild braucht deine Erlaubnis" else "$n Bilder brauchen deine Erlaubnis",
                            0xFFFFA000, undo = false, action = "Erlauben"
                        )
                    }
                } else {
                    restoreHidden(failed)
                    toast(
                        (if (failed.size == 1) "Konnte nicht gelöscht werden" else "${failed.size} konnten nicht gelöscht werden") +
                            " – in diesem Ordner darf die App nichts verschieben"
                    )
                    say("Nicht gelöscht – kein Schreibrecht", 0xFF757575, undo = false)
                }
            }
            if (gone.isNotEmpty()) {
                val done = ok.filter { it.path in gone }
                items = items.filter { it.path !in gone }
                hidden = hidden - gone
                if (verdicts.keys.any { it in gone }) {
                    verdicts = verdicts - gone
                    saveVerdicts()
                }
                deletedCount += done.size
                freedBytes += done.sumOf { it.size }
                push(SortStep(done, done.map { prevMap[it.path] }, res.first))
            }
            pendingDeletes--
            // "Rückgängig" wurde gedrückt, während noch gelöscht wurde: jetzt ausführen
            if (undoQueued > 0 && pendingDeletes == 0) {
                undoQueued--
                undo()
            }
        }
        return true
    }

    /**
     * Getauscht: das große Bild (bisher "bleibt") soll weg bzw. bleiben, das kleine wird zum neuen Original.
     * big = großes Bild, small = Karte aus dem Stapel (jetzt klein angezeigt).
     */
    fun decideSwapped(small: FileItem, big: FileItem, a: SortAction): Boolean {
        return when (a) {
            SortAction.Delete -> {
                // Das kleine wird das neue Original der Gruppe, das große geht in den Papierkorb
                if (!delete(listOf(big))) return false
                repoint(big.path, small.path)
                decide(small, SortAction.Keep)
                say("Großes gelöscht · kleines bleibt", 0xFFE53935)
                true
            }
            SortAction.DeleteBoth -> {
                markGone(listOf(small.path, big.path))
                delete(listOf(small, big), "Beide gelöscht")
            }
            // Beide behalten
            SortAction.Keep -> {
                decide(big, SortAction.Keep)
                val ok = decide(small, SortAction.Keep)
                say("Beide behalten", 0xFF43A047)
                ok
            }
            SortAction.Later -> decide(small, SortAction.Later)
        }
    }

    /** Alle Vorschläge, deren Original old war, zeigen jetzt auf new; new selbst ist kein Vorschlag mehr. */
    private fun repoint(old: String, new: String) {
        val out = HashMap<String, Suggestion>(suggestions.size)
        for ((p, sg) in suggestions) {
            if (p == new) continue
            out[p] = if (sg.partner == old) sg.copy(partner = new) else sg
        }
        suggestions = out
    }

    fun undo() {
        if (pendingDeletes > 0) {
            // Löschen läuft noch – Rückgängig danach ausführen
            undoQueued++
            return
        }
        val step = steps.removeLastOrNull() ?: return
        if (step.systemUris != null) {
            // Über Android gelöscht: Android muss das Zurückholen erlauben
            canUndo = steps.isNotEmpty()
            requestUntrash(step)
            return
        }
        say("Zurückgeholt", 0xFF1E88E5, undo = false)
        canUndo = steps.isNotEmpty()
        unmarkGone(step.items.map { it.path })
        val t = step.trash
        if (t == null) {
            var v = verdicts
            step.items.forEachIndexed { i, f ->
                val p = step.prev[i]
                v = if (p == null) v - f.path else (v - f.path) + (f.path to p)
            }
            verdicts = v
            saveVerdicts()
            front = step.items.lastOrNull()?.path
            return
        }
        scope.launch {
            withContext(Dispatchers.IO) {
                val restored = ArrayList<String>()
                try {
                    Trash.restore(roots(), t.toSet(), restored)
                    Fs.scan(app, restored)
                } catch (e: Exception) {
                }
            }
            val back = step.items.filter { File(it.path).exists() }
            if (back.isEmpty()) {
                toast("Wiederherstellen nicht möglich")
                return@launch
            }
            items = (items + back).distinctBy { it.path }.sortedByDescending { it.modified }
            var v = verdicts
            step.items.forEachIndexed { i, f ->
                val p = step.prev[i]
                if (p != null && f in back) v = v + (f.path to p)
            }
            verdicts = v
            saveVerdicts()
            deletedCount = (deletedCount - back.size).coerceAtLeast(0)
            freedBytes = (freedBytes - back.sumOf { it.size }).coerceAtLeast(0L)
            front = back.lastOrNull()?.path
        }
    }

    private fun push(s: SortStep) {
        steps.add(s)
        if (steps.size > 30) steps.removeAt(0)
        canUndo = true
    }

    fun resetVerdicts() {
        verdicts = emptyMap()
        steps.clear()
        canUndo = false
        saveVerdicts()
    }

    /** Datei wurde umbenannt/verschoben: Bewertung mitnehmen. */
    fun remap(old: String, new: String) {
        val cur = verdicts
        if (cur.keys.none { it == old || it.startsWith("$old/") }) return
        val out = LinkedHashMap<String, SortVerdict>()
        for ((k, v) in cur) {
            val nk = if (k == old) new else if (k.startsWith("$old/")) new + k.substring(old.length) else k
            out[nk] = v
        }
        verdicts = out
        saveVerdicts()
    }

    // ---------- Speichern ----------

    private fun loadVerdicts(): Map<String, SortVerdict> {
        val out = LinkedHashMap<String, SortVerdict>()
        try {
            if (verdictFile.exists()) {
                verdictFile.forEachLine { l ->
                    val i = l.lastIndexOf('\t')
                    if (i > 0) {
                        val v = when (l.substring(i + 1)) {
                            "K" -> SortVerdict.Keep
                            "L" -> SortVerdict.Later
                            else -> null
                        }
                        if (v != null) out[l.substring(0, i)] = v
                    }
                }
            }
        } catch (e: Exception) {
        }
        return out
    }

    private fun saveVerdicts() {
        val snap = verdicts
        val ver = verdictVersion.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            synchronized(writeLock) {
                if (ver < writtenVersion) return@synchronized
                writtenVersion = ver
                try {
                    val tmp = File(verdictFile.parentFile, verdictFile.name + ".tmp")
                    tmp.bufferedWriter().use { w ->
                        for ((p, v) in snap) {
                            if (p.contains('\n')) continue
                            w.write(p + "\t" + (if (v == SortVerdict.Keep) "K" else "L") + "\n")
                        }
                    }
                    if (!tmp.renameTo(verdictFile)) {
                        verdictFile.delete()
                        tmp.renameTo(verdictFile)
                    }
                } catch (e: Exception) {
                }
            }
        }
    }
}
