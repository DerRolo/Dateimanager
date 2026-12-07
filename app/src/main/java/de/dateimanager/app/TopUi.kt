package de.dateimanager.app

import android.content.Intent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Kopfzeile rechts: Versionsnummer (antippen = nach Updates suchen) und Glocke mit Hintergrundprozessen. */
@Composable
fun TopStatus(vm: FmViewModel) {
    VersionLabel(vm.updates)
    BellButton()
}

@Composable
private fun VersionLabel(u: UpdateManager) {
    val newer = u.available != null
    Box(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable { u.check(true) }.padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        if (u.checking) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        } else {
            Text(
                "V." + u.currentName,
                style = MaterialTheme.typography.labelMedium,
                color = if (newer) Color(0xFF43A047) else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BellButton() {
    var open by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    val tasks = BgTasks.list
    val busy = tasks.isNotEmpty()
    Box {
        IconButton(onClick = { open = true }) {
            Box {
                Icon(if (busy) Icons.Default.Notifications else Icons.Default.NotificationsNone, "Hintergrundprozesse")
                if (busy) {
                    // Blinkender roter Punkt: es läuft gerade etwas
                    val tr = rememberInfiniteTransition(label = "glocke")
                    val a by tr.animateFloat(
                        initialValue = 1f,
                        targetValue = 0.15f,
                        animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
                        label = "blinken"
                    )
                    Box(
                        Modifier.align(Alignment.TopEnd).size(9.dp)
                            .graphicsLayer { alpha = a }
                            .background(Color(0xFFE53935), CircleShape)
                    )
                }
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                "Hintergrund",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            if (tasks.isEmpty()) {
                Text(
                    "Gerade läuft nichts.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            for (t in tasks.toList()) {
                Column(Modifier.widthIn(min = 260.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(t.title, style = MaterialTheme.typography.bodyMedium)
                    if (t.detail.isNotEmpty()) {
                        Text(t.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (t.progress >= 0f) {
                        LinearProgressIndicator(progress = { t.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                text = { Text("Fehler-Protokoll (${HangWatch.count})") },
                leadingIcon = { Icon(Icons.Default.BugReport, null) },
                onClick = {
                    open = false
                    showLog = true
                }
            )
        }
    }
    if (showLog) HangDialog { showLog = false }
}

/** Zeigt das Hänger-Protokoll; "Teilen" schickt es z. B. per Messenger/Mail. */
@Composable
private fun HangDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(HangWatch.read()) }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Default.BugReport, null) },
        title = { Text("Fehler-Protokoll") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(
                    if (text.isBlank()) "Keine Hänger oder Abstürze aufgezeichnet." else text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 13.sp
                )
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Dateimanager Fehler-Protokoll")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                ctx.startActivity(Intent.createChooser(send, "Protokoll teilen").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("Teilen") }
        },
        dismissButton = {
            Box {
                androidx.compose.foundation.layout.Row {
                    TextButton(enabled = text.isNotBlank(), onClick = {
                        HangWatch.clear()
                        text = ""
                    }) { Text("Löschen") }
                    TextButton(onClick = onClose) { Text("Schließen") }
                }
            }
        }
    )
}
