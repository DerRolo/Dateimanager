package de.dateimanager.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Block in den Einstellungen: "Update" mit Version darunter. Tippen = jetzt suchen. */
@Composable
fun UpdateSettings(u: UpdateManager) {
    val avail = u.available
    Row(
        Modifier.fillMaxWidth().clickable { u.check(true) }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (u.checking) {
            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        } else {
            Icon(
                Icons.Default.SystemUpdate, null,
                tint = if (avail != null) Color(0xFF43A047) else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(Modifier.size(16.dp))
        Column(Modifier.weight(1f)) {
            Text("Update", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Version ${u.currentName}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val st = if (u.status.isNotEmpty()) u.status else "Tippen, um nach Updates zu suchen"
            Text(
                st,
                style = MaterialTheme.typography.bodySmall,
                color = if (avail != null) Color(0xFF43A047) else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (avail != null) FontWeight.Bold else FontWeight.Normal
            )
        }
        if (avail != null) {
            Button(onClick = { u.install(avail) }) { Text("Installieren") }
        }
    }
    SwitchRow(Icons.Default.Update, "Beim Start nach Updates suchen", "Bei jedem App-Start im Hintergrund", u.autoCheck) {
        u.updateAutoCheck(it)
    }
    Row(
        Modifier.fillMaxWidth().clickable { u.openVersions() }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.History, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        Spacer(Modifier.size(16.dp))
        Text("Alle Versionen & Änderungen", style = MaterialTheme.typography.bodyLarge)
    }
}

/** Pop-up, Versionsansicht und Download-Fortschritt – einmal global eingebunden. */
@Composable
fun UpdateHost(u: UpdateManager) {
    val fail = u.failure
    if (fail != null) {
        AlertDialog(
            onDismissRequest = { u.clearFailure() },
            icon = { Icon(Icons.Default.SystemUpdate, null) },
            title = { Text("Update nicht möglich") },
            text = { Text(fail, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { Button(onClick = { u.openInBrowser() }) { Text("Im Browser öffnen") } },
            dismissButton = { TextButton(onClick = { u.clearFailure() }) { Text("Schließen") } }
        )
    }
    val p = u.prompt
    if (p != null) {
        AlertDialog(
            onDismissRequest = { u.prompt = null },
            icon = { Icon(Icons.Default.SystemUpdate, null) },
            title = { Text("Update verfügbar") },
            text = {
                Column {
                    Text(
                        "Version ${p.version} · installiert: ${u.currentName}" +
                            (if (p.apkSize > 0) " · ${Fs.formatSize(p.apkSize)}" else ""),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (p.notes.isNotBlank()) {
                        Spacer(Modifier.size(8.dp))
                        Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                            Text(p.notes, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { u.install(p) }) { Text("Installieren") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { u.skip(p) }) { Text("Überspringen") }
                    TextButton(onClick = { u.prompt = null }) { Text("Später") }
                }
            }
        )
    }

    if (u.showVersions) VersionsDialog(u)

    val d = u.downloading
    if (d != null) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
        ) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(24.dp)) {
                    Text("Lade Version ${d.version} …", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.size(16.dp))
                    LinearProgressIndicator(progress = { u.progress }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "${(u.progress * 100).toInt()} %",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { u.cancelDownload() }) { Text("Abbrechen") }
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionsDialog(u: UpdateManager) {
    Dialog(onDismissRequest = { u.showVersions = false }) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Versionen", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    if (u.checking) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(onClick = { u.check(true) }) { Text("Neu laden") }
                    }
                }
                Text(
                    "Installiert: Version ${u.currentName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                val list = u.releases
                if (list.isEmpty()) {
                    Text(
                        if (u.checking) "Lade Versionen …" else u.status.ifEmpty { "Keine Versionen gefunden" },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                } else {
                    val newest = u.newest
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 460.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(list, key = { it.version }) { r ->
                            VersionCard(u, r, isNewest = r == newest)
                        }
                    }
                    Text(
                        "Ältere Versionen lassen sich nur nach dem Deinstallieren einspielen (Android-Regel).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { u.showVersions = false }) { Text("Schließen") }
                }
            }
        }
    }
}

@Composable
private fun VersionCard(u: UpdateManager, r: AppRelease, isNewest: Boolean) {
    val installed = r.version == u.current
    Card(
        colors = if (isNewest && r.version > u.current) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else {
            CardDefaults.cardColors()
        }
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Version ${r.version}", style = MaterialTheme.typography.titleMedium)
                if (isNewest) Badge("Neueste", Color(0xFF43A047))
                if (installed) Badge("Installiert", Color(0xFF1E88E5))
            }
            val info = ArrayList<String>()
            if (r.date > 0) info.add(Fs.formatDate(r.date))
            if (r.apkSize > 0) info.add(Fs.formatSize(r.apkSize))
            if (r.apkUrl == null) info.add("ohne APK")
            if (info.isNotEmpty()) {
                Text(
                    info.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (r.notes.isNotBlank()) {
                Text(
                    r.notes,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (u.canInstall(r) && !installed) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    if (isNewest) {
                        Button(onClick = { u.install(r) }) { Text("Installieren") }
                    } else {
                        OutlinedButton(onClick = { u.install(r) }) { Text("Installieren") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(start = 8.dp)
            .background(color, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}
