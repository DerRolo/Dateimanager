package de.dateimanager.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.LaunchedEffect
import coil.request.ImageRequest
import coil.size.Scale
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.height
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import coil.ImageLoader
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

private val SORT_RED = Color(0xFFE53935)
private val SORT_GREEN = Color(0xFF43A047)
private val SORT_AMBER = Color(0xFFFFA000)
private val SORT_GREY = Color(0xFF757575)
private val SORT_DARKRED = Color(0xFFB71C1C)

/** Maximale Kantenlänge der Kartenbilder – kleiner auf Handys mit wenig Arbeitsspeicher. */
private val CARD_MAX = if (Sorter.LOW_MEMORY) 1080 else 1600

private class CardMotion {
    val x = Animatable(0f)
    val y = Animatable(0f)
    var busy = false
}

private fun modeIcon(m: SortMode): ImageVector = when (m) {
    SortMode.Suggest -> Icons.Default.AutoAwesome
    SortMode.Open -> Icons.Default.Image
    SortMode.Later -> Icons.Default.Schedule
    SortMode.Kept -> Icons.Default.CheckCircle
}

/**
 * Ausmisten: Bilder einzeln wie Karten durchwischen.
 * ← Weg (Papierkorb) · → Behalten · ↑ Später. Tippen = groß ansehen.
 */
@Composable
fun SortScreen(vm: FmViewModel, loader: ImageLoader, onPreview: (String) -> Unit) {
    val s = vm.sorter
    if (!s.started) {
        SortIntro(s)
        return
    }
    FullscreenEffect(s.fullscreen)
    val scope = rememberCoroutineScope()
    var bulk by remember { mutableStateOf<List<FileItem>?>(null) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    val deck = s.deck
    // Nur die nächsten Karten – gerade weggewischte sind sofort raus, ohne auf die Neuberechnung zu warten
    val win = s.deckWindow(6)
    val top = win.firstOrNull()
    val next = win.getOrNull(1)
    val motion = remember(top?.path) { CardMotion() }
    // Tauschen: großes und kleines ("bleibt") Bild wechseln
    var swapped by remember(top?.path) { mutableStateOf(false) }
    val topPartner = top?.let { s.pairPartner(it.path) }
    var showFilter by remember { mutableStateOf(false) }

    // Android-Abfrage "Zulassen?" (Löschen/Wiederherstellen ohne eigenes Schreibrecht)
    var launchedId by remember { mutableStateOf(-1L) }
    val sysLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        s.onSystemResult(launchedId, res.resultCode == Activity.RESULT_OK)
    }
    val sysReq = s.systemRequest
    LaunchedEffect(sysReq?.id) {
        if (sysReq != null) {
            launchedId = sysReq.id
            try {
                sysLauncher.launch(IntentSenderRequest.Builder(sysReq.sender).build())
            } catch (e: Exception) {
                s.onSystemResult(sysReq.id, false)
            }
        }
    }
    val ctx = LocalContext.current
    // Vorladen: nächste Karten und das Partnerbild in Kartengröße (für sofortiges Tauschen)
    val ahead = win.drop(1).take(if (Sorter.LOW_MEMORY) 2 else 4).map { it.path } + listOfNotNull(topPartner)
    LaunchedEffect(ahead, area) {
        if (area.width > 0) for (p in ahead) loader.enqueue(cardRequest(ctx, p, area))
    }

    val act: (SortAction) -> Unit = act@{ a ->
        val t = top ?: return@act
        if (motion.busy) return@act
        motion.busy = true
        val w = area.width.toFloat().coerceAtLeast(1f)
        val h = area.height.toFloat().coerceAtLeast(1f)
        val big = if (swapped && topPartner != null) s.item(topPartner) else null
        scope.launch {
            when (a) {
                SortAction.Delete -> motion.x.animateTo(-w * 1.3f, tween(150))
                SortAction.Keep -> motion.x.animateTo(w * 1.3f, tween(150))
                SortAction.Later -> motion.y.animateTo(-h * 1.3f, tween(150))
                SortAction.DeleteBoth -> motion.y.animateTo(h * 1.3f, tween(150))
            }
            val ok = if (big != null) s.decideSwapped(t, big, a) else s.decide(t, a)
            if (!ok) {
                motion.x.snapTo(0f)
                motion.y.snapTo(0f)
                motion.busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (s.fullscreen) {
            // Vollbild: nur eine schmale Zeile mit Zähler und Ausgang
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    s.mode.label + " · " + s.deckCount,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (s.progressText.isNotEmpty()) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(8.dp))
                }
                IconButton(onClick = { showFilter = true }) {
                    Icon(Icons.Default.FilterList, "Filter")
                }
                IconButton(onClick = { s.updateFullscreen(false) }) {
                    Icon(Icons.Default.FullscreenExit, "Vollbild beenden")
                }
            }
        } else {
        // Eine Zeile: Vollbild + Filter (Stapel, Grund, Quelle, Paare – alles im Filter-Fenster)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalIconButton(onClick = { s.updateFullscreen(true) }) {
                Icon(Icons.Default.Fullscreen, "Vollbild")
            }
            FilterChip(
                selected = s.reason != null || s.source != SortSource.All || s.mode != SortMode.Open,
                onClick = { showFilter = true },
                label = {
                    Text(
                        filterSummary(s) + "  ·  " + s.deckCount,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = { Icon(Icons.Default.FilterList, null, Modifier.size(18.dp)) },
                modifier = Modifier.weight(1f)
            )
        }

        val r = s.reason
        if (s.mode == SortMode.Suggest && r != null && s.deckCount > 1) {
            OutlinedButton(
                onClick = { bulk = deck.filter { it.path !in s.instantGone } },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Default.Delete, null, tint = SORT_RED)
                Spacer(Modifier.size(8.dp))
                Text("Alle ${s.deckCount} „${r.label}“ prüfen & löschen")
            }
        }

        if (s.waitingPermission.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${s.waitingPermission.size} warten auf deine Erlaubnis zum Löschen",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { s.cancelWaiting() }) { Text("Behalten") }
                if (Perms.manageMediaSupported) {
                    TextButton(onClick = { vm.openRights() }) { Text("Immer") }
                }
                Button(onClick = { s.requestPermissionDelete() }) { Text("Erlauben") }
            }
        } else if (s.progressText.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                Text(
                    s.progressText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (s.unchecked > 0) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${s.unchecked} Bilder noch nicht geprüft",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { s.restart() }) { Text("Weiter prüfen") }
            }
        } else if (s.deletedCount > 0) {
            Text(
                "${s.deletedCount} weg · ${Fs.formatSize(s.freedBytes)} frei",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }
        } // Ende Kopfbereich

        // Kartenstapel
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .padding(horizontal = if (s.fullscreen) 4.dp else 16.dp, vertical = if (s.fullscreen) 2.dp else 8.dp)
                .onSizeChanged { area = it }
        ) {
            if (top == null) {
                EmptyDeck(s)
            } else if (area.width > 0 && area.height > 0) {
                if (next != null) {
                    key(next.path) {
                        SortCard(
                            f = next,
                            s = s,
                            loader = loader,
                            modifier = Modifier.fillMaxSize().graphicsLayer {
                                scaleX = 0.94f
                                scaleY = 0.94f
                                alpha = 0.55f
                            },
                            onPreview = {},
                            px = area
                        )
                    }
                }
                key(top.path) {
                    val w = area.width.toFloat().coerceAtLeast(1f)
                    val h = area.height.toFloat().coerceAtLeast(1f)
                    val actNow by rememberUpdatedState(act)
                    val tapTarget by rememberUpdatedState(if (swapped && topPartner != null) topPartner else top.path)
                    SortCard(
                        f = top,
                        s = s,
                        loader = loader,
                        modifier = Modifier.fillMaxSize()
                            .graphicsLayer {
                                translationX = motion.x.value
                                translationY = motion.y.value
                                rotationZ = motion.x.value / w * 12f
                            }
                            .pointerInput(top.path) {
                                detectTapGestures(onTap = { onPreview(tapTarget) })
                            }
                            .pointerInput(top.path, area) {
                                detectDragGestures(
                                    onDragEnd = {
                                        val x = motion.x.value
                                        val y = motion.y.value
                                        if (x < -w * 0.3f) {
                                            actNow(SortAction.Delete)
                                        } else if (x > w * 0.3f) {
                                            actNow(SortAction.Keep)
                                        } else if (y < -h * 0.2f && abs(y) > abs(x)) {
                                            actNow(SortAction.Later)
                                        } else if (y > h * 0.2f && abs(y) > abs(x) && topPartner != null) {
                                            // Nach unten: Karte UND "bleibt"-Bild löschen
                                            actNow(SortAction.DeleteBoth)
                                        } else {
                                            scope.launch {
                                                launch { motion.x.animateTo(0f, spring()) }
                                                motion.y.animateTo(0f, spring())
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch {
                                            motion.x.snapTo(0f)
                                            motion.y.snapTo(0f)
                                        }
                                    },
                                    onDrag = { change, d ->
                                        if (!motion.busy) {
                                            change.consume()
                                            scope.launch {
                                                motion.x.snapTo(motion.x.value + d.x)
                                                motion.y.snapTo(motion.y.value + d.y)
                                            }
                                        }
                                    }
                                )
                            },
                        onPreview = onPreview,
                        px = area,
                        swapped = swapped,
                        onSwap = { swapped = !swapped },
                        stampX = { motion.x.value / (w * 0.3f) },
                        stampY = { -motion.y.value / (h * 0.2f) },
                        stampDown = { if (topPartner != null) motion.y.value / (h * 0.2f) else 0f }
                    )
                }
            }

        }

        // Rückmeldung in eigener Zeile über den Knöpfen – verdeckt nie das Bild, Platz ist immer reserviert
        Box(
            Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            val fb = s.feedback
            if (fb != null) {
                LaunchedEffect(fb.id) {
                    delay(if (fb.action != null) 8000 else 3500)
                    s.clearFeedback(fb.id)
                }
                Row(
                    Modifier.clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(10.dp).background(Color(fb.argb), CircleShape))
                    Spacer(Modifier.size(8.dp))
                    Text(
                        fb.text,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (fb.action != null) {
                        TextButton(onClick = {
                            s.clearFeedback(fb.id)
                            s.requestPermissionDelete()
                        }) { Text(fb.action) }
                    } else if (fb.canUndo) {
                        TextButton(onClick = {
                            s.clearFeedback(fb.id)
                            s.undo()
                        }) { Text("Rückgängig") }
                    } else {
                        Spacer(Modifier.size(width = 14.dp, height = 40.dp))
                    }
                }
            }
        }

        // Große Knöpfe (gleiche Aktionen wie die Wischgesten)
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            RoundAction(Icons.AutoMirrored.Filled.Undo, "Zurück", 52.dp, SORT_GREY, s.canUndo) { s.undo() }
            RoundAction(Icons.Default.Delete, "Weg", 72.dp, SORT_RED, top != null) { act(SortAction.Delete) }
            RoundAction(Icons.Default.Schedule, "Später", 60.dp, SORT_AMBER, top != null) { act(SortAction.Later) }
            RoundAction(Icons.Default.Check, "Behalten", 72.dp, SORT_GREEN, top != null) { act(SortAction.Keep) }
            if (topPartner != null) {
                RoundAction(Icons.Default.DeleteSweep, "Beide weg", 52.dp, SORT_DARKRED, true) { act(SortAction.DeleteBoth) }
            }
        }
    }

    if (showFilter) FilterDialog(s) { showFilter = false }

    if (s.blocking || (s.loading && s.items.isEmpty())) BlockingDialog(s)

    val b = bulk
    if (b != null) {
        BulkDeleteDialog(b, loader, vm.trashDays, onDismiss = { bulk = null }) {
            s.delete(b)
            bulk = null
        }
    }
}

@Composable
private fun SortCard(
    f: FileItem,
    s: Sorter,
    loader: ImageLoader,
    modifier: Modifier,
    onPreview: (String) -> Unit,
    px: IntSize,
    swapped: Boolean = false,
    onSwap: (() -> Unit)? = null,
    stampX: () -> Float = { 0f },
    stampY: () -> Float = { 0f },
    stampDown: () -> Float = { 0f }
) {
    val ctx = LocalContext.current
    val sug = s.activeSuggestion(f.path)
    val partner = s.pairPartner(f.path)
    // Groß = soll weg, klein = bleibt. Nach dem Tauschen umgekehrt.
    val bigItem = if (swapped && partner != null) (s.item(partner) ?: f) else f
    val smallPath = if (swapped && partner != null) f.path else partner
    val info = s.info(bigItem.path)
    val req = remember(bigItem.path, px) { cardRequest(ctx, bigItem.path, px) }
    Box(modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xFF111111))) {
        AsyncImage(
            model = req,
            imageLoader = loader,
            contentDescription = bigItem.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
        if (bigItem.kind() == Kind.Video) {
            Icon(
                Icons.Default.PlayCircle, null,
                tint = Color(0xD9FFFFFF),
                modifier = Modifier.align(Alignment.Center).size(72.dp)
            )
        }

        // Grund des Vorschlags
        if (sug != null) {
            Row(
                Modifier.align(Alignment.TopStart).padding(12.dp)
                    .background(Color(sug.reason.argb), RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(sug.reason.label, color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }

        // Bei Doppelt/Ähnlich: dieses Bild bleibt
        if (smallPath != null) {
            Column(
                Modifier.align(Alignment.TopEnd).padding(10.dp)
                    .clickable { if (onSwap != null) onSwap() else onPreview(smallPath) },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box {
                    AsyncImage(
                        model = File(smallPath),
                        imageLoader = loader,
                        contentDescription = "Bleibt erhalten – antippen zum Tauschen",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(76.dp).clip(RoundedCornerShape(10.dp))
                            .border(2.dp, Color.White, RoundedCornerShape(10.dp))
                    )
                    if (onSwap != null) {
                        // Tausch-Symbol: antippen = groß und klein wechseln
                        Box(
                            Modifier.align(Alignment.BottomStart).padding(3.dp).size(24.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.SwapHoriz, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Text(
                    "bleibt",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 2.dp)
                        .background(Color(0x99000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp)
                )
            }
        }

        // Infos unten
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 14.dp)
        ) {
            Text(s.sourceOf(bigItem.path).label, color = Color.White, style = MaterialTheme.typography.titleMedium)
            val parts = ArrayList<String>()
            parts.add(Fs.formatDate(bigItem.modified))
            parts.add(Fs.formatSize(bigItem.size))
            if (info != null && info.w > 0) parts.add("${info.w}×${info.h}")
            Text(
                parts.joinToString(" · "),
                color = Color(0xDDFFFFFF),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Stamp("BEHALTEN", SORT_GREEN) { stampX() }
        Stamp("WEG", SORT_RED) { -stampX() }
        Stamp("SPÄTER", SORT_AMBER) { stampY() }
        Stamp("BEIDE WEG", SORT_DARKRED) { stampDown() }
    }
}

@Composable
private fun BoxScope.Stamp(text: String, color: Color, strength: () -> Float) {
    // Stärke wird nur beim Zeichnen gelesen: Ziehen löst keinen Neuaufbau des Bildschirms aus
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.align(Alignment.Center)
            .graphicsLayer {
                alpha = strength().coerceIn(0f, 1f)
                rotationZ = -12f
            }
            .border(4.dp, color, RoundedCornerShape(12.dp))
            .background(Color(0x66000000), RoundedCornerShape(12.dp))
            .padding(horizontal = 18.dp, vertical = 8.dp)
    )
}

@Composable
private fun RoundAction(icon: ImageVector, label: String, size: Dp, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(size).clip(CircleShape)
                .background(if (enabled) color else color.copy(alpha = 0.3f))
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, label, tint = Color.White, modifier = Modifier.size(size * 0.5f))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun EmptyDeck(s: Sorter) {
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (s.loading || !s.view.ready) {
            CircularProgressIndicator()
            Spacer(Modifier.size(12.dp))
            Text("Bilder werden geladen …")
            return@Column
        }
        val checking = s.progressText.isNotEmpty() || !s.suggestionsReady
        Icon(Icons.Default.CheckCircle, null, tint = SORT_GREEN, modifier = Modifier.size(80.dp))
        Spacer(Modifier.size(12.dp))
        Text(
            when (s.mode) {
                SortMode.Suggest -> if (checking) "Noch keine Vorschläge" else "Keine Vorschläge mehr"
                SortMode.Open -> "Alles durchgesehen"
                SortMode.Later -> "Nichts für später"
                SortMode.Kept -> "Noch nichts behalten"
            },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        if (s.mode == SortMode.Suggest && checking) {
            Text(
                "Vorschläge erscheinen, während die Bilder geprüft werden.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        Spacer(Modifier.size(16.dp))
        val c = s.counts
        val open = c[SortMode.Open] ?: 0
        val later = c[SortMode.Later] ?: 0
        if (s.mode != SortMode.Open && open > 0) {
            Button(onClick = {
                s.mode = SortMode.Open
                s.reason = null
            }) { Text("Alle offenen durchgehen ($open)") }
        }
        if (s.mode != SortMode.Later && later > 0) {
            OutlinedButton(onClick = { s.mode = SortMode.Later }) { Text("Später-Stapel ($later)") }
        }
        if (s.source != SortSource.All) {
            TextButton(onClick = { s.source = SortSource.All }) { Text("Alle Quellen anzeigen") }
        }
    }
}

@Composable
private fun BulkDeleteDialog(
    list: List<FileItem>,
    loader: ImageLoader,
    trashDays: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    var total = 0L
    for (f in list) total += f.size
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp)) {
                Text("${list.size} Bilder in den Papierkorb?", style = MaterialTheme.typography.headlineSmall)
                Text(
                    Fs.formatSize(total) + " · " +
                        (if (trashDays > 0) "$trashDays Tage wiederherstellbar" else "wiederherstellbar bis zum Leeren"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                )
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(72.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(list, key = { it.path }) { f ->
                        AsyncImage(
                            model = File(f.path),
                            imageLoader = loader,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) { Text("Abbrechen") }
                    Spacer(Modifier.size(8.dp))
                    Button(onClick = onConfirm, colors = ButtonDefaults.buttonColors(containerColor = SORT_RED)) {
                        Icon(Icons.Default.Delete, null)
                        Spacer(Modifier.size(6.dp))
                        Text("In Papierkorb")
                    }
                }
            }
        }
    }
}

/** Systemleisten (Uhr, Navigation) im Vollbild ausblenden; Wischen vom Rand zeigt sie kurz. */
@Composable
private fun FullscreenEffect(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on) {
        val act = view.context.findActivity()
        val ctl = act?.window?.let { WindowCompat.getInsetsController(it, view) }
        if (on && ctl != null) {
            ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Startbildschirm: erklärt kurz die Gesten und startet die erste Prüfung. */
@Composable
private fun SortIntro(s: Sorter) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.Style, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(88.dp))
        Spacer(Modifier.size(12.dp))
        Text("Ausmisten", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.size(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IntroGesture(Icons.AutoMirrored.Filled.ArrowBack, "Weg", SORT_RED)
            IntroGesture(Icons.Default.ArrowUpward, "Später", SORT_AMBER)
            IntroGesture(Icons.AutoMirrored.Filled.ArrowForward, "Behalten", SORT_GREEN)
        }
        Spacer(Modifier.size(24.dp))
        Text(
            "Beim ersten Start werden alle Bilder einmal geprüft. Das kann einige Minuten dauern – " +
                "die App ist solange gesperrt. Danach werden nur neue Bilder geprüft und mit allen alten verglichen.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.size(24.dp))
        Button(
            onClick = { s.start() },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
        ) {
            Icon(Icons.Default.PlayArrow, null)
            Spacer(Modifier.size(8.dp))
            Text("Ausmisten starten", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun IntroGesture(icon: ImageVector, label: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(color),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, label, tint = Color.White, modifier = Modifier.size(32.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Sperre während der großen Prüfung: Fortschritt, Restzeit, Bildschirm bleibt an. */
@Composable
private fun BlockingDialog(s: Sorter) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.Style, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
                Spacer(Modifier.size(12.dp))
                Text(
                    if (s.loading) "Bilder werden gesucht …" else "Bilder werden geprüft",
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    "Beim ersten Mal dauert das einige Minuten. Danach geht es schnell – nur neue Bilder werden geprüft.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.size(16.dp))
                if (s.loading || s.progressText.isEmpty()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.size(6.dp))
                    Text("${(s.progress * 100).toInt()} %  ·  ${s.etaText}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        s.progressText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.size(12.dp))
                Text(
                    "Bildschirm bleibt an. Der Fortschritt wird laufend gespeichert.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (!s.loading) {
                    TextButton(onClick = { s.pause() }, modifier = Modifier.padding(top = 8.dp)) {
                        Text("Pausieren")
                    }
                }
            }
        }
    }
}

/** Gleiche Anfrage für Anzeige und Vorladen (gleicher Cache-Schlüssel), Größe begrenzt. */
private fun cardRequest(ctx: Context, path: String, px: IntSize): ImageRequest =
    ImageRequest.Builder(ctx)
        .data(File(path))
        .size(px.width.coerceIn(1, CARD_MAX), px.height.coerceIn(1, CARD_MAX))
        .scale(Scale.FIT)
        .crossfade(false)
        .build()

/** Kurzbeschreibung des aktiven Filters, z. B. "Vorschläge · Ähnlich · WhatsApp". */
private fun filterSummary(s: Sorter): String {
    val parts = ArrayList<String>()
    parts.add(s.mode.label)
    s.reason?.let { parts.add(it.label) }
    if (s.source != SortSource.All) parts.add(s.source.label)
    return parts.joinToString(" · ")
}

/** Ein Fenster für alles: Stapel, Grund, Quelle und Paare. Auch im Vollbild erreichbar. */
@Composable
private fun FilterDialog(s: Sorter, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(20.dp)
            ) {
                Text("Filter", style = MaterialTheme.typography.headlineSmall)

                FilterHeader("Stapel")
                FlowChips {
                    for (m in SortMode.values()) {
                        FilterChip(
                            selected = s.mode == m && (m != SortMode.Suggest || s.reason == null),
                            onClick = {
                                s.mode = m
                                s.reason = null
                            },
                            label = { Text(m.label + "  " + (s.counts[m] ?: 0)) },
                            leadingIcon = { Icon(modeIcon(m), null, Modifier.size(18.dp)) }
                        )
                    }
                }

                val rc = s.reasonCounts
                if (rc.isNotEmpty()) {
                    FilterHeader("Nur Vorschläge mit Grund")
                    FlowChips {
                        for (r in SortReason.values()) {
                            val n = rc[r] ?: 0
                            if (n == 0 && s.reason != r) continue
                            FilterChip(
                                selected = s.reason == r,
                                onClick = {
                                    if (s.reason == r) {
                                        s.reason = null
                                    } else {
                                        s.mode = SortMode.Suggest
                                        s.reason = r
                                    }
                                },
                                label = { Text(r.label + "  " + n) },
                                leadingIcon = { Box(Modifier.size(10.dp).background(Color(r.argb), CircleShape)) }
                            )
                        }
                    }
                }

                FilterHeader("Quelle")
                val sc = s.sourceCounts
                FlowChips {
                    for (src in SortSource.values()) {
                        val n = sc[src] ?: 0
                        if (src != SortSource.All && n == 0 && s.source != src) continue
                        FilterChip(
                            selected = s.source == src,
                            onClick = { s.source = src },
                            label = { Text(src.label + "  " + n) }
                        )
                    }
                }

                FilterHeader("Anzeige")
                Row(
                    Modifier.fillMaxWidth().clickable { s.updatePairs(!s.pairs) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Ähnliche als Paar zeigen", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (s.pairs) "Kleines „bleibt“-Bild, Tauschen, nach unten = beide weg"
                            else "Aus: einfach alle Bilder einzeln, ohne Paare",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = s.pairs, onCheckedChange = { s.updatePairs(it) })
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = {
                        s.mode = SortMode.Open
                        s.reason = null
                        s.source = SortSource.All
                    }) { Text("Zurücksetzen") }
                    Spacer(Modifier.size(8.dp))
                    Button(onClick = onClose) { Text("Fertig") }
                }
            }
        }
    }
}

@Composable
private fun FilterHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)
    )
}

/** Chips, die automatisch in die nächste Zeile umbrechen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowChips(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) { content() }
}
