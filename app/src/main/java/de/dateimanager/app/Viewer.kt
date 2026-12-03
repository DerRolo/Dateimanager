package de.dateimanager.app

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.AsyncImage
import java.io.File

/**
 * Vollbild-Bildbetrachter: links/rechts wischen zum nächsten Bild, Tippen blendet die Leisten aus.
 * Aktionen sind optional (null = Knopf wird nicht angezeigt).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageViewer(
    paths: List<String>,
    start: String,
    loader: ImageLoader,
    onClose: () -> Unit,
    isFav: (String) -> Boolean = { false },
    onShare: ((String) -> Unit)? = null,
    onFav: ((String) -> Unit)? = null,
    onTrash: ((String) -> Unit)? = null
) {
    val list by rememberUpdatedState(paths)
    LaunchedEffect(paths.isEmpty()) { if (paths.isEmpty()) onClose() }
    if (paths.isEmpty()) return
    val startIdx = remember { paths.indexOf(start).coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = startIdx) { list.size }
    var bars by remember { mutableStateOf(true) }
    val cur = paths.getOrNull(pager.currentPage.coerceAtMost(paths.size - 1)) ?: paths[0]

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Box(Modifier.fillMaxSize()) {
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                    val p = list.getOrNull(page)
                    if (p != null) {
                        AsyncImage(
                            model = File(p),
                            imageLoader = loader,
                            contentDescription = File(p).name,
                            modifier = Modifier.fillMaxSize().clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { bars = !bars }
                        )
                    }
                }
                if (bars) {
                    Row(
                        Modifier.align(Alignment.TopStart).fillMaxWidth()
                            .background(Color(0x88000000)).padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = Color.White)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(File(cur).name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (paths.size > 1) {
                                Text(
                                    "${pager.currentPage + 1} / ${paths.size}",
                                    color = Color(0xBBFFFFFF),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                    if (onShare != null || onFav != null || onTrash != null) {
                        Row(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .background(Color(0x88000000)).padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            if (onShare != null) ViewerAction(Icons.Default.Share, "Teilen", Color.White) { onShare(cur) }
                            if (onFav != null) {
                                val fav = isFav(cur)
                                ViewerAction(
                                    if (fav) Icons.Default.Star else Icons.Default.StarBorder,
                                    "Favorit",
                                    if (fav) Color(0xFFFFB300) else Color.White
                                ) { onFav(cur) }
                            }
                            if (onTrash != null) ViewerAction(Icons.Default.Delete, "Löschen", Color(0xFFFF6F60)) { onTrash(cur) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerAction(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Column(
        Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(30.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}
