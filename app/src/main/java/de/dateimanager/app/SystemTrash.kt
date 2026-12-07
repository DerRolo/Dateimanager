package de.dateimanager.app

import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi

/**
 * Löschen mit Erlaubnis über Android selbst (ab Android 11).
 * Für Bilder/Videos, die die App nicht selbst verschieben darf (z. B. SD-Karte): Android zeigt
 * "Zulassen?" und verschiebt sie in den Android-Papierkorb (30 Tage wiederherstellbar).
 */
object SystemTrash {

    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Dateipfade → MediaStore-Adressen (Bilder, Videos, sonstige Dateien). */
    @RequiresApi(Build.VERSION_CODES.R)
    fun urisFor(ctx: Context, paths: List<String>): Map<String, Uri> {
        val out = HashMap<String, Uri>()
        if (paths.isEmpty()) return out
        val cr = ctx.contentResolver
        val cols = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.VOLUME_NAME
        )
        val collections: List<Pair<Uri, (String) -> Uri>> = listOf(
            Pair(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)) { v: String -> MediaStore.Images.Media.getContentUri(v) },
            Pair(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)) { v: String -> MediaStore.Video.Media.getContentUri(v) },
            Pair(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)) { v: String -> MediaStore.Files.getContentUri(v) }
        )
        for ((coll, forVolume) in collections) {
            val todo = paths.filter { it !in out }
            if (todo.isEmpty()) break
            for (chunk in todo.chunked(200)) {
                val sel = MediaStore.MediaColumns.DATA + " IN (" + chunk.joinToString(",") { "?" } + ")"
                try {
                    cr.query(coll, cols, sel, chunk.toTypedArray(), null)?.use { c ->
                        while (c.moveToNext()) {
                            val id = c.getLong(0)
                            val p = c.getString(1) ?: continue
                            val vol = c.getString(2) ?: MediaStore.VOLUME_EXTERNAL
                            out[p] = ContentUris.withAppendedId(forVolume(vol), id)
                        }
                    }
                } catch (e: Exception) {
                }
            }
        }
        return out
    }

    /** Abfrage "In den Papierkorb verschieben?" (trash = true) bzw. "Wiederherstellen?" (trash = false). */
    @RequiresApi(Build.VERSION_CODES.R)
    fun request(ctx: Context, uris: List<Uri>, trash: Boolean): IntentSender? {
        if (uris.isEmpty()) return null
        return try {
            MediaStore.createTrashRequest(ctx.contentResolver, uris, trash).intentSender
        } catch (e: Exception) {
            null
        }
    }
}
