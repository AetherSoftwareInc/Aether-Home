package com.aether.home.ui.home

import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ShortText
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.sync.DropItem
import com.aether.home.core.sync.DropKind
import com.aether.home.sync.LinkPeer
import com.aether.home.sync.Outgoing
import com.aether.home.sync.TransferStatus
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.theme.AetherColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Aether Fast Drop v2: Geräte oben, große Senden-Kacheln, Übertragungen mit Fortschritt, Empfangenes als Galerie. */
@Composable
fun FastDropV2Screen(onBack: (() -> Unit)?) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui by c.link.ui.collectAsStateWithLifecycle()
    val transfers by c.link.transfers.collectAsStateWithLifecycle()
    val inbox by c.link.inbox.collectAsStateWithLifecycle()
    var textDialog by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { c.link.discover() }
    val paired = ui.peers.filter { it.paired }
    val unpaired = ui.peers.filter { !it.paired }
    val send = fastDropSender { note = it }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        send(uris.mapNotNull { c.fileShare.describe(it) }.map { Outgoing.FileItem(it) })
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        send(uris.mapNotNull { c.fileShare.describe(it) }.map { Outgoing.FileItem(it) })
    }

    Column(Modifier.fillMaxSize().background(AetherColors.Background).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        // Kopf
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Zurück") }
            Column(Modifier.weight(1f)) {
                Text("Fast Drop", style = MaterialTheme.typography.headlineMedium)
                Text("v2 · Ende-zu-Ende im Heimnetz, mit Empfangsbestätigung", color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(enabled = !ui.searching, onClick = { scope.launch { c.link.discover() } }) { Icon(Icons.Rounded.Refresh, "Neu suchen") }
        }

        // Geräte
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            paired.forEach { p -> DeviceChip(p) }
            unpaired.forEach { p ->
                DeviceChip(p) {
                    val pin = (1000 + java.security.SecureRandom().nextInt(9000)).toString()
                    note = "Auf ${p.name} „Erlauben“ tippen – dort steht $pin."
                    scope.launch { note = c.link.connect(p, pin) }
                }
            }
            if (ui.peers.isEmpty()) Text(if (ui.searching) "Suche Geräte im WLAN …" else "Kein Gerät im WLAN gefunden.", color = AetherColors.TextDim, modifier = Modifier.padding(12.dp))
        }
        note?.let { Text(it, color = AetherColors.Accent) }

        // Senden
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SendTile(Icons.Rounded.Photo, "Fotos", Modifier.weight(1f)) { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
            SendTile(Icons.Rounded.Folder, "Dateien", Modifier.weight(1f)) { files.launch(arrayOf("*/*")) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SendTile(Icons.Rounded.ShortText, "Text / Link", Modifier.weight(1f)) { textDialog = true }
            SendTile(Icons.Rounded.ContentPaste, "Zwischenablage", Modifier.weight(1f)) {
                val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                if (clip.isNullOrBlank()) note = "Die Zwischenablage ist leer." else send(listOf(Outgoing.Text(clip)))
            }
        }

        // Übertragungen
        if (transfers.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Übertragungen", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { c.link.clearFinished() }) { Text("Aufräumen") }
            }
            Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                transfers.forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(AetherColors.Surface).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (t.status) {
                            TransferStatus.DONE -> Icon(Icons.Rounded.CheckCircle, "Angekommen", tint = AetherColors.Ok)
                            TransferStatus.FAILED -> Icon(Icons.Rounded.ErrorOutline, "Fehlgeschlagen", tint = AetherColors.Danger)
                            else -> Icon(Icons.Rounded.Share, "Sendet", tint = AetherColors.Accent)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                when (t.status) {
                                    TransferStatus.WAITING -> "wartet …"
                                    TransferStatus.SENDING -> "an ${t.peer} · ${(t.progress * 100).toInt()} %"
                                    TransferStatus.DONE -> "bei ${t.peer} angekommen" + if (t.v2) "" else " (v1)"
                                    TransferStatus.FAILED -> t.error ?: "fehlgeschlagen"
                                },
                                style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim,
                            )
                            if (t.status == TransferStatus.SENDING) LinearProgressIndicator(progress = { t.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                        if (t.status == TransferStatus.FAILED) TextButton(onClick = { c.link.retry(t.id) }) { Text("Nochmal") }
                    }
                }
            }
        }

        // Empfangen
        Text("Empfangen", style = MaterialTheme.typography.titleMedium)
        if (inbox.isEmpty()) Text("Noch nichts empfangen.", color = AetherColors.TextDim)
        val images = inbox.filter { it.kind == DropKind.FILE && it.mime.startsWith("image/") }.sortedByDescending { it.receivedAt }
        if (images.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                images.take(20).forEach { item -> ReceivedThumb(item) { openItem(context, c, item) } }
            }
        }
        inbox.filterNot { it in images }.sortedByDescending { it.receivedAt }.forEach { item ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(AetherColors.Surface).clickable { openItem(context, c, item) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(when (item.kind) { DropKind.LINK -> Icons.Rounded.Link; DropKind.FILE -> Icons.Rounded.Description; else -> Icons.Rounded.ShortText }, null, tint = AetherColors.Accent)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.text.ifBlank { item.fileName.substringAfter('_') }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("von ${item.from}", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                }
                IconButton(onClick = { c.link.remove(item.id) }) { Icon(Icons.Rounded.Delete, "Löschen", tint = AetherColors.TextDim) }
            }
        }
    }

    if (textDialog) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { textDialog = false },
            title = { Text("Text oder Link senden") },
            text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 3, placeholder = { Text("Hier eintippen oder einfügen") }) },
            confirmButton = { Button(enabled = text.isNotBlank(), onClick = { send(listOf(Outgoing.Text(text))); textDialog = false }) { Text("Senden") } },
            dismissButton = { TextButton(onClick = { textDialog = false }) { Text("Abbrechen") } },
        )
    }
}

@Composable
internal fun fastDropSender(onStatus: (String) -> Unit): (List<Outgoing>) -> Unit {
    val link = LocalAppContainer.current.link
    val ui by link.ui.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<List<Outgoing>?>(null) }

    pending?.let { items ->
        val peers = ui.peers.filter { it.paired }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("An welches Gerät senden?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (peers.isEmpty()) Text("Gerade ist kein gekoppeltes Gerät erreichbar.")
                    peers.forEach { peer ->
                        ListItem(
                            headlineContent = { Text(peer.name) },
                            leadingContent = { Icon(peerIcon(peer), null) },
                            modifier = Modifier.clickable {
                                pending = null
                                link.sendItems(peer.name, items)
                                onStatus("Übertragung an ${peer.name} gestartet.")
                            },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pending = null }) { Text("Abbrechen") } },
        )
    }

    return send@{ items ->
        if (items.isEmpty()) return@send
        val peers = link.ui.value.peers.filter { it.paired }
        when (peers.size) {
            0 -> onStatus("Kein gekoppeltes Gerät erreichbar. Öffne Fast Drop, um ein Gerät zu verbinden.")
            1 -> {
                val peer = peers.single()
                link.sendItems(peer.name, items)
                onStatus("Übertragung an ${peer.name} gestartet.")
            }
            else -> pending = items
        }
    }
}

private fun peerIcon(peer: LinkPeer): ImageVector = when (peer.mode) {
    "STATIONARY" -> Icons.Rounded.Tv
    "DESKTOP" -> Icons.Rounded.Computer
    else -> Icons.Rounded.Smartphone
}

@Composable
private fun DeviceChip(peer: LinkPeer, onConnect: (() -> Unit)? = null) {
    val interaction = if (onConnect == null) Modifier else Modifier.clickable(onClick = onConnect)
    Column(
        Modifier.width(132.dp).clip(RoundedCornerShape(20.dp)).background(AetherColors.Surface)
            .border(1.5.dp, AetherColors.Outline, RoundedCornerShape(20.dp)).then(interaction).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(peerIcon(peer), null, Modifier.size(34.dp), tint = AetherColors.Text)
            Box(Modifier.align(Alignment.TopEnd).size(10.dp).clip(CircleShape)
                .background(if (peer.paired) AetherColors.Ok else AetherColors.TextFaint))
        }
        Spacer(Modifier.height(6.dp))
        Text(peer.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        Text(
            if (!peer.paired) "Antippen zum Verbinden" else if (peer.drop2) "v2" else "v1",
            style = MaterialTheme.typography.labelSmall,
            color = if (peer.paired) AetherColors.TextDim else AetherColors.Accent,
        )
    }
}

@Composable
private fun SendTile(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(96.dp).clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(AetherColors.SurfaceHigh, AetherColors.Surface)))
            .clickable(onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(AetherColors.AccentDim), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = AetherColors.Accent)
        }
        Text(label, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun ReceivedThumb(item: DropItem, onClick: () -> Unit) {
    val c = LocalAppContainer.current
    val bmp by produceState<Bitmap?>(null, item.id) {
        value = withContext(Dispatchers.IO) {
            c.link.fileOf(item)?.let { f ->
                val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
                runCatching { android.graphics.BitmapFactory.decodeFile(f.path, o) }.getOrNull()
            }
        }
    }
    Box(Modifier.size(110.dp).aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(AetherColors.SurfaceHigh).clickable(onClick = onClick)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Text(item.from, style = MaterialTheme.typography.labelSmall, color = Color.White,
            modifier = Modifier.align(Alignment.BottomStart).background(Color(0x88000000)).padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

private fun openItem(context: android.content.Context, c: com.aether.home.di.AppContainer, item: DropItem) {
    val intent = when {
        item.kind == DropKind.LINK -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse(item.text))
        item.kind == DropKind.FILE -> c.link.fileOf(item)?.let { f ->
            val shared = c.fileShare.fromPrivateFile(f, item.mime)
            Intent(Intent.ACTION_VIEW).setDataAndType(shared.uri, item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        else -> Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, item.text)
    } ?: return
    runCatching { context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
