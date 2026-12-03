package de.dateimanager.app

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Zwischenspeicher für Dateilisten (Kürzlich, Bilder, Musik, Ausmisten …).
 * Beim Öffnen wird sofort die letzte Liste gezeigt, die frische Liste lädt still im Hintergrund nach.
 * Im Speicher für die laufende Sitzung, auf der Platte für den nächsten App-Start.
 */
object ListCache {

    private val mem = ConcurrentHashMap<String, List<FileItem>>()
    private val lock = Any()

    private fun file(dir: File, key: String): File =
        File(File(dir, "listen"), "liste_" + key.replace(Regex("[^A-Za-z0-9_]"), "_") + ".tsv")

    /** Nur Speicher – sofort, ohne Dateizugriff (für den Haupt-Thread). */
    fun peek(key: String): List<FileItem>? = mem[key]

    /** Speicher oder Platte (im Hintergrund aufrufen). */
    fun get(dir: File, key: String): List<FileItem>? {
        mem[key]?.let { return it }
        val f = file(dir, key)
        if (!f.exists()) return null
        val out = ArrayList<FileItem>()
        try {
            f.forEachLine { line ->
                val p = line.split('\t')
                if (p.size >= 5) {
                    val size = p[2].toLongOrNull()
                    val mod = p[3].toLongOrNull()
                    val dur = p[4].toLongOrNull()
                    if (size != null && mod != null && dur != null) {
                        val path = p[0]
                        out.add(FileItem(path, path.substringAfterLast('/'), p[1] == "1", size, mod, dur))
                    }
                }
            }
        } catch (e: Exception) {
            return null
        }
        mem[key] = out
        return out
    }

    /** Merkt sich die Liste. disk = false: nur für diese Sitzung (z. B. Ordner). */
    fun put(dir: File, key: String, list: List<FileItem>, disk: Boolean = true) {
        mem[key] = list
        if (!disk) return
        synchronized(lock) {
            try {
                val f = file(dir, key)
                f.parentFile?.mkdirs()
                val tmp = File(f.path + ".tmp")
                tmp.bufferedWriter().use { w ->
                    for (i in list) {
                        if (i.path.contains('\t') || i.path.contains('\n')) continue
                        w.write(i.path + "\t" + (if (i.isDir) "1" else "0") + "\t" + i.size + "\t" + i.modified + "\t" + i.duration + "\n")
                    }
                }
                if (!tmp.renameTo(f)) {
                    f.delete()
                    tmp.renameTo(f)
                }
            } catch (e: Exception) {
            }
        }
    }

    /** Nach Löschen/Verschieben: Listen sind dann veraltet, werden aber beim nächsten Laden ohnehin erneuert. */
    fun dropMemory() {
        mem.clear()
    }
}
