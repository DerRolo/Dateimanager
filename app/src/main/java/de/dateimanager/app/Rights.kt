package de.dateimanager.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * Alle Rechte, die der Dateimanager zum Aufräumen braucht – an einem Ort.
 * Android vergibt diese Rechte nur über die eigenen Einstellungsseiten; die App führt direkt dorthin.
 */
object Perms {

    /** Alle Dateien lesen und bearbeiten. */
    fun allFiles(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ctx.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

    /** "Medien verwalten" gibt es ab Android 12. */
    val manageMediaSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** Bilder/Videos überall löschen (auch SD-Karte) – ohne jedes Mal nachzufragen. */
    fun manageMedia(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaStore.canManageMedia(ctx) else true

    /** Updates selbst installieren. */
    fun installs(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun allGranted(ctx: Context): Boolean = allFiles(ctx) && manageMedia(ctx) && installs(ctx) && Apps.hasUsageAccess(ctx)

    private fun open(ctx: Context, action: String, withPackage: Boolean) {
        try {
            val i = if (withPackage) Intent(action, Uri.parse("package:${ctx.packageName}")) else Intent(action)
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (x: Exception) {
            }
        }
    }

    fun openAllFiles(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            open(ctx, Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, true)
        } else {
            open(ctx, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
        }
    }

    fun openManageMedia(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            open(ctx, Settings.ACTION_REQUEST_MANAGE_MEDIA, true)
        }
    }

    fun openInstalls(ctx: Context) {
        open(ctx, Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, true)
    }
}

/**
 * Rechte-Übersicht: beim ersten Start, nach jedem Update (falls etwas fehlt) und über Einstellungen.
 * Jede Zeile: was es bringt, Status (Haken) oder Knopf "Erlauben".
 */
@Composable
fun RightsDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    // Nach Rückkehr aus den Android-Einstellungen neu prüfen
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val t = tick
    val files = Perms.allFiles(ctx) || t < 0
    val media = Perms.manageMedia(ctx)
    val installs = Perms.installs(ctx)
    val usage = Apps.hasUsageAccess(ctx)
    val all = files && media && installs && usage

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().padding(16.dp)
        ) {
            Column(Modifier.heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Security, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                    Spacer(Modifier.size(12.dp))
                    Text("Rechte zum Aufräumen", style = MaterialTheme.typography.headlineSmall)
                }
                Text(
                    if (all) "Alles erlaubt – der Dateimanager darf dein Handy aufräumen, ohne nachzufragen."
                    else "Einmal erlauben, danach fragt die App nicht mehr nach. Jeder Knopf öffnet die passende Android-Einstellung – dort den Schalter einschalten und zurückkommen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
                )

                RightRow(
                    Icons.Default.Folder, "Alle Dateien verwalten",
                    "Dateien lesen, verschieben, umbenennen und löschen", files
                ) { Perms.openAllFiles(ctx) }
                if (Perms.manageMediaSupported) {
                    RightRow(
                        Icons.Default.Delete, "Medien verwalten",
                        "Bilder und Videos überall löschen – auch auf der SD-Karte – ohne jedes Mal „Zulassen?“", media
                    ) { Perms.openManageMedia(ctx) }
                }
                RightRow(
                    Icons.Default.Android, "Nutzungsdaten",
                    "Speicherverbrauch der installierten Apps anzeigen", usage
                ) { Apps.openUsageAccess(ctx) }
                RightRow(
                    Icons.Default.SystemUpdate, "Updates installieren",
                    "Neue Versionen direkt aus der App installieren", installs
                ) { Perms.openInstalls(ctx) }

                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    if (!all) TextButton(onClick = onClose) { Text("Später") }
                    Spacer(Modifier.size(8.dp))
                    Button(onClick = onClose) { Text(if (all) "Fertig" else "Weiter") }
                }
            }
        }
    }
}

@Composable
private fun RightRow(icon: ImageVector, title: String, sub: String, ok: Boolean, onGrant: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        Spacer(Modifier.size(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.size(8.dp))
        if (ok) {
            Icon(Icons.Default.CheckCircle, "Erlaubt", tint = Color(0xFF43A047), modifier = Modifier.size(30.dp))
        } else {
            Button(onClick = onGrant) { Text("Erlauben") }
        }
    }
}
