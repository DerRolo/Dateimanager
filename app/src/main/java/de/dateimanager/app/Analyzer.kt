package de.dateimanager.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File

/**
 * Kennzahlen eines Bildes für die Ausmisten-Vorschläge.
 * mean = mittlere Helligkeit 0–255 (-1 = nicht lesbar), std = Kontrast, sharp = Schärfe (Laplace-Varianz).
 */
data class ImgInfo(
    val size: Long,
    val mod: Long,
    val w: Int,
    val h: Int,
    val dhash: Long,
    val mean: Int,
    val std: Int,
    val sharp: Int
) {
    val readable: Boolean get() = mean >= 0
    val pixels: Long get() = w.toLong() * h.toLong()
}

/** Analysiert Bilder klein heruntergerechnet (schnell) und speichert die Ergebnisse in einer Datei. */
object Analyzer {

    private const val SIDE = 96

    private fun lum(c: Int): Int = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000

    fun analyze(path: String, size: Long, mod: Long): ImgInfo {
        val bad = ImgInfo(size, mod, 0, 0, 0L, -1, 0, 0)
        return try {
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            BitmapFactory.decodeFile(path, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return bad
            var sample = 1
            while (w / (sample * 2) >= SIDE && h / (sample * 2) >= SIDE) sample *= 2
            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            opts.inPreferredConfig = Bitmap.Config.RGB_565 // halber Speicher, weniger Aufräumpausen
            val bmp = BitmapFactory.decodeFile(path, opts) ?: return bad
            val sq = Bitmap.createScaledBitmap(bmp, SIDE, SIDE, true)
            val hs = Bitmap.createScaledBitmap(bmp, 9, 8, true)

            // Helligkeit und Kontrast
            val px = IntArray(SIDE * SIDE)
            sq.getPixels(px, 0, SIDE, 0, 0, SIDE, SIDE)
            val g = IntArray(px.size)
            var sum = 0L
            for (i in px.indices) {
                g[i] = lum(px[i])
                sum += g[i]
            }
            val mean = (sum / g.size).toInt()
            var vs = 0L
            for (v in g) {
                val d = (v - mean).toLong()
                vs += d * d
            }
            val std = Math.sqrt(vs.toDouble() / g.size).toInt()

            // Schärfe: Varianz des Laplace-Filters
            var ls = 0L
            var lq = 0L
            var n = 0
            for (y in 1 until SIDE - 1) {
                for (x in 1 until SIDE - 1) {
                    val i = y * SIDE + x
                    val l = (4 * g[i] - g[i - 1] - g[i + 1] - g[i - SIDE] - g[i + SIDE]).toLong()
                    ls += l
                    lq += l * l
                    n++
                }
            }
            val lm = ls.toDouble() / n
            val sharp = (lq.toDouble() / n - lm * lm).toInt().coerceAtLeast(0)

            // Differenz-Hash (wie bei "Ähnliche Bilder")
            val hp = IntArray(72)
            hs.getPixels(hp, 0, 9, 0, 0, 9, 8)
            var hash = 0L
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    hash = hash shl 1
                    if (lum(hp[y * 9 + x]) > lum(hp[y * 9 + x + 1])) hash = hash or 1L
                }
            }

            val all = HashSet<Bitmap>()
            all.add(bmp)
            all.add(sq)
            all.add(hs)
            for (b in all) b.recycle()

            ImgInfo(size, mod, w, h, hash, mean, std, sharp)
        } catch (e: Throwable) {
            bad
        }
    }

    // ---------- Zwischenspeicher (Tab-getrennte Textdatei) ----------

    fun load(file: File): HashMap<String, ImgInfo> {
        val out = HashMap<String, ImgInfo>()
        if (!file.exists()) return out
        try {
            file.forEachLine { line ->
                val p = line.split('\t')
                if (p.size >= 9) {
                    val size = p[1].toLongOrNull()
                    val mod = p[2].toLongOrNull()
                    val w = p[3].toIntOrNull()
                    val h = p[4].toIntOrNull()
                    val dh = p[5].toLongOrNull()
                    val mean = p[6].toIntOrNull()
                    val std = p[7].toIntOrNull()
                    val sharp = p[8].toIntOrNull()
                    if (size != null && mod != null && w != null && h != null && dh != null &&
                        mean != null && std != null && sharp != null
                    ) {
                        out[p[0]] = ImgInfo(size, mod, w, h, dh, mean, std, sharp)
                    }
                }
            }
        } catch (e: Exception) {
        }
        return out
    }

    private val saveLock = Any()

    fun save(file: File, map: Map<String, ImgInfo>) {
        synchronized(saveLock) {
            try {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.bufferedWriter().use { w ->
                    for ((p, i) in map) {
                        if (p.contains('\t') || p.contains('\n')) continue
                        w.write(p + "\t" + i.size + "\t" + i.mod + "\t" + i.w + "\t" + i.h + "\t" + i.dhash + "\t" +
                            i.mean + "\t" + i.std + "\t" + i.sharp + "\n")
                    }
                }
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            } catch (e: Exception) {
            }
        }
    }
}
