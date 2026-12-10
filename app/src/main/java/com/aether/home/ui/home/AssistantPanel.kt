package com.aether.home.ui.home

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.aether.home.assistant.ChatAction
import com.aether.home.assistant.PendingAction
import com.aether.home.core.connectors.ActionRisk
import com.aether.home.media.ImageHit
import com.aether.home.ui.components.AetherIcons
import com.aether.home.ui.components.IconBadge
import com.aether.home.ui.theme.Spacing
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.R
import com.aether.home.assistant.AssistantStatus
import com.aether.home.assistant.AssistantViewModel
import com.aether.home.assistant.ChatMessage
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.LocalPowerProfile
import com.aether.home.ui.theme.AetherColors
import com.aether.home.voice.wakeword.WakeState

@Composable
fun AssistantPanel(vm: AssistantViewModel, modifier: Modifier = Modifier, onOpenConnector: (String?) -> Unit = {}) {
    val c = LocalAppContainer.current
    val messages by vm.messages.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val permissionRequest by vm.permission.collectAsStateWithLifecycle()
    val wakeState by c.wakeWord.state.collectAsStateWithLifecycle()
    val wakeProfile by c.wakeWord.profile.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    // Mikrofon-Berechtigung erst anfragen, wenn der Nutzer das Mikrofon tatsächlich nutzen will.
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        c.wakeWord.refreshPermission()
        if (granted) vm.startVoiceInput()
    }

    // Berechtigungen, die eine Konnektor-Aktion braucht (Kontakte, Kalender, Fotos, Kamera).
    val actionPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.onPermissionResult(granted)
    }
    LaunchedEffect(permissionRequest) {
        permissionRequest?.let { actionPermission.launch(it.permission) }
    }

    fun send() {
        vm.submit(input)
        input = ""
    }

    Surface(
        modifier.border(1.dp, AetherColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(24.dp)),
        shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(Spacing.l)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistantOrb(status)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Aether", style = MaterialTheme.typography.titleLarge)
                    Text(statusText(status, wakeState, wakeProfile.wakeWord), style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                }
                if (status == AssistantStatus.SPEAKING) {
                    IconButton(onClick = vm::stopSpeaking) { Icon(Icons.Rounded.Stop, contentDescription = "Sprachausgabe stoppen") }
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages, key = { it.id }) { m ->
                    MessageBubble(m) { action ->
                        when (action.kind) {
                            ChatAction.Kind.OPEN_CONNECTOR -> onOpenConnector(action.target)
                            ChatAction.Kind.OPEN_STORE -> onOpenConnector(null)
                            ChatAction.Kind.GRANT_PERMISSION -> vm.requestPermissionAgain(action.target)
                            ChatAction.Kind.ACTIVATE_SKILL -> vm.activateSkill(action.target)
                        }
                    }
                }
            }
            pending?.let { p -> ConfirmCard(p, onConfirm = vm::confirmPending, onCancel = vm::cancelPending) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(AssistantViewModel.MAX_INPUT) },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Frag Aether …") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                )
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = ::send, enabled = input.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Senden")
                }
                FilledIconButton(
                    onClick = {
                        when {
                            status != AssistantStatus.IDLE -> vm.endConversation() // Zuhören/Denken/Sprechen beenden
                            c.wakeWord.hasMicPermission() -> vm.startVoiceInput()
                            else -> micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier.size(52.dp),
                ) {
                    if (status != AssistantStatus.IDLE) Icon(Icons.Rounded.Stop, contentDescription = "Beenden")
                    else Icon(painterResource(R.drawable.ic_mic), contentDescription = "Spracheingabe")
                }
            }
        }
    }
}

private fun statusText(status: AssistantStatus, wake: WakeState, wakeWord: String): String = when (status) {
    AssistantStatus.LISTENING -> "Ich höre zu …"
    AssistantStatus.THINKING -> "Denke nach …"
    AssistantStatus.SPEAKING -> "Spreche …"
    AssistantStatus.IDLE -> "Wake-Word: ${wake.labelFor(wakeWord)}"
}

/** Pulsierender Status-Kreis. Liest den Animationswert erst in der Draw-Phase -> keine Recomposition pro Frame. */
@Composable
private fun AssistantOrb(status: AssistantStatus) {
    val profile = LocalPowerProfile.current
    val color = when (status) {
        AssistantStatus.LISTENING -> AetherColors.Accent
        AssistantStatus.THINKING -> AetherColors.Accent2
        AssistantStatus.SPEAKING -> AetherColors.Ok
        AssistantStatus.IDLE -> AetherColors.TextDim
    }
    val pulse = if (status != AssistantStatus.IDLE && profile.animationsEnabled) {
        rememberInfiniteTransition(label = "orb")
            .animateFloat(0.82f, 1.12f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "pulse")
    } else {
        null
    }
    Box(
        Modifier
            .size(44.dp)
            .graphicsLayer {
                val s = pulse?.value ?: 1f
                scaleX = s
                scaleY = s
            }
            .background(Brush.radialGradient(listOf(color, color.copy(alpha = 0.08f))), CircleShape),
    )
}

@Composable
private fun MessageBubble(message: ChatMessage, onAction: (ChatAction) -> Unit) {
    val isUser = message.role == ChatMessage.Role.USER
    val bg = when (message.role) {
        ChatMessage.Role.USER -> AetherColors.AccentDim
        ChatMessage.Role.AETHER -> AetherColors.SurfaceHigh
        ChatMessage.Role.NOTICE -> AetherColors.Warn.copy(alpha = 0.08f)
    }
    val shape = RoundedCornerShape(
        topStart = 18.dp, topEnd = 18.dp,
        bottomStart = if (isUser) 18.dp else 6.dp, bottomEnd = if (isUser) 6.dp else 18.dp,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .background(bg, shape)
                .then(if (message.role == ChatMessage.Role.NOTICE) Modifier.border(1.dp, AetherColors.Warn.copy(alpha = 0.25f), shape) else Modifier)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                if (message.role == ChatMessage.Role.NOTICE) {
                    Icon(Icons.Rounded.Shield, null, tint = AetherColors.Warn, modifier = Modifier.size(16.dp).padding(top = 2.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    message.text,
                    color = if (message.role == ChatMessage.Role.NOTICE) AetherColors.Warn else AetherColors.Text,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            message.lines.forEach { line ->
                Row {
                    Box(Modifier.padding(top = 8.dp).size(4.dp).background(AetherColors.Accent, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(line, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                }
            }
            if (message.images.isNotEmpty()) ImageStrip(message.images)
            message.action?.let { a ->
                OutlinedButton(onClick = { onAction(a) }) { Text(a.label) }
            }
        }
    }
}

/** Bestätigung einer erkannten Aktion (z. B. WhatsApp-Nachricht) – große, eindeutige Knöpfe. */
@Composable
private fun ConfirmCard(p: PendingAction, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.s)
            .clip(shape)
            .background(AetherColors.SurfaceHigh)
            .border(1.dp, AetherColors.Accent.copy(alpha = 0.5f), shape)
            .padding(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(AetherIcons.named(p.icon))
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text("${p.connectorName} · ${p.actionTitle}", style = MaterialTheme.typography.titleSmall)
            Text(p.summary, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim, maxLines = 2)
            if (p.risk == ActionRisk.HIGH) Text("Wird nur vorbereitet – senden musst du selbst.", style = MaterialTheme.typography.labelSmall, color = AetherColors.Accent2)
        }
        Spacer(Modifier.width(Spacing.s))
        OutlinedButton(onClick = onCancel) { Icon(Icons.Rounded.Close, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Nein") }
        Spacer(Modifier.width(Spacing.s))
        Button(onClick = onConfirm) { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Ausführen") }
    }
}

/** Fotos aus der lokalen Bildersuche – Vorschaubilder werden lokal erzeugt, Tippen öffnet die Galerie. */
@Composable
fun ImageStrip(images: List<ImageHit>) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val px = with(LocalDensity.current) { 96.dp.roundToPx() }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.height(96.dp)) {
        items(images, key = { it.uri.toString() }) { hit ->
            val bitmap by produceState<android.graphics.Bitmap?>(null, hit.uri) { value = c.images.thumbnail(hit.uri, px) }
            Box(
                Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AetherColors.Background)
                    .clickable {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.content.Intent.ACTION_VIEW)
                                    .setDataAndType(hit.uri, "image/*")
                                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
            ) {
                bitmap?.let { Image(it.asImageBitmap(), contentDescription = hit.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
        }
    }
}
