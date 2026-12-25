package de.dateimanager.app

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.LruCache

/** Eine installierte App mit ihrem Speicherverbrauch. */
data class AppEntry(
    val pkg: String,
    val label: String,
    val system: Boolean,
    val enabled: Boolean,
    val appBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
    val lastUsed: Long
) {
    val total: Long get() = appBytes + dataBytes + cacheBytes
}

/**
 * Installierte Apps: Größen lesen und die passenden Android-Seiten öffnen.
 * Cache leeren, Daten löschen und Beenden erzwingen erlaubt Android nur in seiner eigenen App-Info.
 */
object Apps {

    @Volatile
    private var last: List<AppEntry> = emptyList()

    private val icons = LruCache<String, Bitmap>(200)

    /** Zuletzt geladene Liste (zum sofortigen Anzeigen). */
    fun cached(): List<AppEntry> = last

    /** "Zugriff auf Nutzungsdaten" – ohne den nennt Android keine App-Größen. */
    @Suppress("DEPRECATION")
    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        } else {
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        }
        if (mode == AppOpsManager.MODE_DEFAULT) {
            return ctx.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) ==
                PackageManager.PERMISSION_GRANTED
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Alle installierten Apps, größte zuerst. Dauert ein paar Sekunden – nicht im Haupt-Thread aufrufen. */
    fun load(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val stats = ctx.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        val access = hasUsageAccess(ctx)
        val now = System.currentTimeMillis()
        val used = if (access) {
            try {
                val usage = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
                usage.queryAndAggregateUsageStats(now - 365L * 24 * 3600 * 1000, now)
            } catch (e: Exception) {
                null
            }
        } else null
        val user = Process.myUserHandle()

        val out = pm.getInstalledApplications(0).map { info ->
            var app = 0L
            var data = 0L
            var cache = 0L
            if (access) {
                try {
                    val s = stats.queryStatsForPackage(info.storageUuid, info.packageName, user)
                    app = s.appBytes
                    cache = s.cacheBytes
                    data = (s.dataBytes - s.cacheBytes).coerceAtLeast(0L)
                } catch (e: Exception) {
                }
            }
            val system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                pm.getLaunchIntentForPackage(info.packageName) == null
            AppEntry(
                info.packageName,
                info.loadLabel(pm).toString(),
                system,
                info.enabled,
                app, data, cache,
                used?.get(info.packageName)?.lastTimeUsed ?: 0L
            )
        }.sortedByDescending { it.total }
        last = out
        return out
    }

    fun icon(ctx: Context, pkg: String): Bitmap? {
        icons.get(pkg)?.let { return it }
        return try {
            val d = ctx.packageManager.getApplicationIcon(pkg)
            val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 96, 96)
            d.draw(Canvas(b))
            icons.put(pkg, b)
            b
        } catch (e: Exception) {
            null
        }
    }

    private fun start(ctx: Context, intent: Intent): Boolean = try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }

    private fun packageUri(pkg: String): Uri = Uri.parse("package:$pkg")

    /** Android-Einstellung "Zugriff auf Nutzungsdaten". */
    fun openUsageAccess(ctx: Context) {
        if (!start(ctx, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, packageUri(ctx.packageName)))) {
            start(ctx, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
    }

    /** App-Info: hier gibt es "Beenden erzwingen", "Cache leeren" und "Daten löschen". */
    fun openInfo(ctx: Context, pkg: String): Boolean =
        start(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(pkg)))

    /** Android fragt selbst noch einmal nach. */
    fun uninstall(ctx: Context, pkg: String): Boolean =
        start(ctx, Intent(Intent.ACTION_DELETE, packageUri(pkg)))

    fun launch(ctx: Context, pkg: String): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return start(ctx, i)
    }
}
