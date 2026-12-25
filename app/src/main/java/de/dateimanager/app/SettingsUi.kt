package de.dateimanager.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Brightness2
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.Swipe
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Ein Symbol pro Bereich – gleich in Reitern, Kacheln und Einstellungen. */
fun sectionIcon(s: Section): ImageVector = when (s) {
    Section.Recent -> Icons.Default.History
    Section.Sort -> Icons.Default.Style
    Section.Browse -> Icons.Default.Folder
    Section.Images -> Icons.Default.Image
    Section.Videos -> Icons.Default.Videocam
    Section.Music -> Icons.Default.MusicNote
    Section.Docs -> Icons.Default.Description
    Section.Favorites -> Icons.Default.Star
    Section.Storage -> Icons.Default.PieChart
    Section.More -> Icons.Default.Apps
    Section.Settings -> Icons.Default.Settings
    Section.Apps -> Icons.Default.Android
    else -> Icons.Default.Folder
}

/** Alle Schalter an einem Ort. */
@Composable
fun SettingsScreen(vm: FmViewModel) {
    val s = vm.sorter
    var confirmReset by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        SettingsHeader("Update")
        UpdateSettings(vm.updates)

        SettingsHeader("Rechte")
        OptionRowWide(Icons.Default.Security, "Rechte prüfen (Dateien, Medien, Apps, Updates)") { vm.openRights() }

        SettingsHeader("Beim Öffnen der App")
        ChipLine(
            options = FmViewModel.START_CHOICES.map { it.title },
            selected = FmViewModel.START_CHOICES.indexOf(vm.startSection)
        ) { i -> vm.setStart(FmViewModel.START_CHOICES[i]) }

        SettingsHeader("Reiter oben")
        for (t in FmViewModel.OPTIONAL_TABS) {
            SwitchRow(sectionIcon(t), t.title, null, t !in vm.hiddenTabs) { vm.setTabVisible(t, it) }
        }
        Text(
            "Ausgeblendete Reiter findest du unter „Mehr“.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        SettingsHeader("Bedienung")
        SwitchRow(Icons.Default.Swipe, "Wischen in Listen", "→ Favorit · ← Papierkorb", vm.swipeLists) { vm.updateSwipeLists(it) }
        SwitchRow(Icons.Default.Visibility, "Schnellansicht", "PDF, Office und Text in der App", vm.pdfQuick) { vm.togglePdfQuick() }
        SwitchRow(Icons.Default.PlayCircle, "Musik & Videos in der App", null, vm.playInApp) { vm.togglePlayInApp() }
        SwitchRow(Icons.Default.VisibilityOff, "Versteckte Dateien zeigen", "Namen mit Punkt am Anfang", vm.showHidden) { vm.setHidden(it) }

        SettingsHeader("Papierkorb automatisch leeren")
        val days = listOf(7, 30, 90, 0)
        ChipLine(
            options = days.map { if (it == 0) "Nie" else "$it Tage" },
            selected = days.indexOf(vm.trashDays)
        ) { i -> vm.updateTrashDays(days[i]) }

        SettingsHeader("Ausmisten")
        SwitchRow(Icons.Default.Videocam, "Videos mit durchgehen", null, s.withVideos) { s.setVideos(it) }
        SwitchRow(Icons.Default.Brightness2, "Fast schwarze & leere vorschlagen", null, s.useDark) { s.setDark(it) }
        SwitchRow(Icons.Default.ContentCopy, "Doppelte & ähnliche vorschlagen", "Das beste Bild bleibt immer", s.useDup) { s.setDup(it) }
        SwitchRow(Icons.Default.BlurOn, "Unscharfe vorschlagen", "Schätzung – bitte selbst prüfen", s.useBlur) { s.setBlur(it) }
        SwitchRow(Icons.Default.Smartphone, "Screenshots älter als 30 Tage vorschlagen", null, s.useShots) { s.setShots(it) }
        OptionRowWide(Icons.Default.Refresh, "„Behalten“ und „Später“ zurücksetzen") { confirmReset = true }
        OptionRowWide(Icons.Default.Delete, "Papierkorb öffnen") { vm.selectSection(Section.Trash) }

    }

    if (confirmReset) {
        ConfirmDialog(
            title = "Bewertungen zurücksetzen",
            text = "Alle Bilder, die du als „Behalten“ oder „Später“ markiert hast, werden wieder als offen angezeigt. Es wird nichts gelöscht.",
            confirm = "Zurücksetzen",
            onOk = {
                s.resetVerdicts()
                confirmReset = false
            },
            onDismiss = { confirmReset = false }
        )
    }
}

@Composable
fun SettingsHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)
    )
}

@Composable
fun SwitchRow(icon: ImageVector, title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        Spacer(Modifier.size(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) {
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun OptionRowWide(icon: ImageVector, text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        Spacer(Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ChipLine(options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEachIndexed { i, o ->
            FilterChip(selected = i == selected, onClick = { onPick(i) }, label = { Text(o) })
        }
    }
}
