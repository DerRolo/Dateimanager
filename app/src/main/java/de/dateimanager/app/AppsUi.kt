package de.dateimanager.app

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.storage.StorageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class AppSort(val label: String) { Total("Größe"), Cache("Cache"), Data("Daten"), Unused("Lange nicht benutzt"), Name("Name") }

/** Alle installierten Apps mit Speicherverbrauch. Antippen öffnet die Aktionen. */
@Composable
fun AppsScreen(vm: FmViewModel) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(Apps.cached()) }
    var loading by remember { mutableStateOf(false) }
    var resumes by remember { mutableStateOf(0) }
    var access by remember { mutableStateOf(Apps.hasUsageAccess(ctx)) }
    var sort by rememberSaveable { mutableStateOf(AppSort.Total) }
    var withSystem by rememberSaveable { mutableStateOf(false) }
    var openPkg by rememberSaveable { mutableStateOf<String?>(null) }

    // Nach Deinstallieren, Cache leeren oder Rechte geben neu laden
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(resumes, vm.appsTick) {
        access = Apps.hasUsageAccess(ctx)
        loading = true
        val task = BgTasks.start("Apps prüfen")
        try {
            list = withContext(Dispatchers.IO) { Apps.load(ctx.applicationContext) }
        } finally {
            BgTasks.end(task)
            loading = false
        }
    }

    val clearCaches = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK) {
            Toast.makeText(ctx, "Caches geleert", Toast.LENGTH_SHORT).show()
            resumes++
        }
    }

    val shown = remember(list, sort, withSystem) {
        val base = if (withSystem) list else list.filter { !it.system }
        when (sort) {
            AppSort.Total -> base.sortedByDescending { it.total }
            AppSort.Cache -> base.sortedByDescending { it.cacheBytes }
            AppSort.Data -> base.sortedByDescending { it.dataBytes }
            AppSort.Unused -> base.sortedWith(compareBy<AppEntry> { it.lastUsed }.thenByDescending { it.total })
            AppSort.Name -> base.sortedBy { it.label.lowercase() }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        if (access) "${shown.size} Apps · ${Fs.formatSize(shown.sumOf { it.total })} · davon Cache ${Fs.formatSize(shown.sumOf { it.cacheBytes })}"
                        else "${shown.size} Apps",
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (!access) {
                        Text(
                            "Für die Größen braucht der Dateimanager „Zugriff auf Nutzungsdaten“.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                        Button(onClick = { Apps.openUsageAccess(ctx) }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                            Text("Erlauben")
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        FilledTonalButton(
                            onClick = {
                                try {
                                    clearCaches.launch(Intent(StorageManager.ACTION_CLEAR_APP_CACHE))
                                } catch (e: Exception) {
                                    Toast.makeText(ctx, "Dein Handy bietet das nicht an", Toast.LENGTH_LONG).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(top = 8.dp)
                        ) {
                            Icon(Icons.Default.CleaningServices, null, Modifier.size(22.dp))
                            Spacer(Modifier.size(8.dp))
                            Text("Caches aller Apps leeren")
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppSort.values().forEach { s ->
                            FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) })
                        }
                        FilterChip(selected = withSystem, onClick = { withSystem = !withSystem }, label = { Text("System-Apps") })
                    }
                }
            }
            items(shown, key = { it.pkg }) { a ->
                Row(
                    Modifier.fillMaxWidth().clickable { openPkg = a.pkg }.heightIn(min = 68.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppIcon(a.pkg, 48)
                    Spacer(Modifier.size(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                        val sub = when {
                            !a.enabled -> "Deaktiviert"
                            sort == AppSort.Unused && access ->
                                if (a.lastUsed <= 0L) "Seit über einem Jahr nicht benutzt" else "Zuletzt " + Fs.dayLabel(Fs.epochDay(a.lastUsed))
                            access -> "Daten ${Fs.formatSize(a.dataBytes)} · Cache ${Fs.formatSize(a.cacheBytes)}"
                            else -> a.pkg
                        }
                        Text(
                            sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (access) {
                        Spacer(Modifier.size(8.dp))
                        Text(Fs.formatSize(if (sort == AppSort.Cache) a.cacheBytes else a.total))
                    }
                }
                HorizontalDivider()
            }
        }
    }

    val open = openPkg?.let { p -> list.firstOrNull { it.pkg == p } }
    if (open != null) AppDialog(open, access) { openPkg = null }
}

@Composable
private fun AppIcon(pkg: String, sizeDp: Int) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) { Apps.icon(ctx.applicationContext, pkg) }
    }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), null, Modifier.size(sizeDp.dp))
    else Icon(Icons.Default.Android, null, Modifier.size(sizeDp.dp))
}

@Composable
private fun AppDialog(a: AppEntry, access: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val own = a.pkg == ctx.packageName
    fun failed(ok: Boolean) {
        if (!ok) Toast.makeText(ctx, "Geht bei dieser App nicht", Toast.LENGTH_SHORT).show()
    }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a.pkg, 56)
                    Spacer(Modifier.size(14.dp))
                    Text(a.label, style = MaterialTheme.typography.headlineSmall)
                }
                if (access) {
                    SizeLine("App", a.appBytes)
                    SizeLine("Daten (Downloads, Konten, Einstellungen)", a.dataBytes)
                    SizeLine("Cache", a.cacheBytes)
                    HorizontalDivider()
                    SizeLine("Gesamt", a.total)
                }
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = { failed(Apps.openInfo(ctx, a.pkg)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                ) {
                    Icon(Icons.Default.Settings, null, Modifier.size(22.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Beenden · Cache · Daten")
                }
                Text(
                    "Öffnet die App-Info von Android: dort „Beenden erzwingen“ oder unter „Speicher“ „Cache leeren“ bzw. „Daten löschen“. Diese drei Dinge darf keine andere App selbst ausführen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = { failed(Apps.launch(ctx, a.pkg)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                ) {
                    Icon(Icons.Default.OpenInNew, null, Modifier.size(22.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("App öffnen")
                }
                if (!a.system && !own) {
                    Button(
                        onClick = {
                            failed(Apps.uninstall(ctx, a.pkg))
                            onClose()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    ) {
                        Icon(Icons.Default.Delete, null, Modifier.size(22.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Deinstallieren")
                    }
                }
                TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End)) { Text("Schließen") }
            }
        }
    }
}

@Composable
private fun SizeLine(label: String, bytes: Long) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f))
        Text(Fs.formatSize(bytes))
    }
}
