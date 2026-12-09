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
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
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
fun AssistantPanel(vm: AssistantViewModel, modifier: Modifier = Modifier) {
    val c = LocalAppContainer.current
    val messages by vm.messages.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val wakeState by c.wakeWord.state.collectAsStateWithLifecycle()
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

    fun send() {
        vm.submit(input)
        input = ""
    }

    Surface(modifier, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistantOrb(status)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Aether", style = MaterialTheme.typography.titleLarge)
                    Text(statusText(status, wakeState), style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                }
                if (status == AssistantStatus.SPEAKING) {
                    IconButton(onClick = vm::stopSpeaking) { Icon(Icons.Default.Close, contentDescription = "Sprachausgabe stoppen") }
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages, key = { it.id }) { MessageBubble(it) }
            }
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
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Senden")
                }
                FilledIconButton(
                    onClick = {
                        if (c.wakeWord.hasMicPermission()) vm.startVoiceInput()
                        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_mic), contentDescription = "Spracheingabe")
                }
            }
        }
    }
}

private fun statusText(status: AssistantStatus, wake: WakeState): String = when (status) {
    AssistantStatus.LISTENING -> "Ich höre zu …"
    AssistantStatus.THINKING -> "Denke nach …"
    AssistantStatus.SPEAKING -> "Spreche …"
    AssistantStatus.IDLE -> "Wake-Word: ${wake.label}"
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
private fun MessageBubble(message: ChatMessage) {
    val isUser = message.role == ChatMessage.Role.USER
    val bg = when (message.role) {
        ChatMessage.Role.USER -> AetherColors.Accent.copy(alpha = 0.16f)
        ChatMessage.Role.AETHER -> AetherColors.SurfaceHigh
        ChatMessage.Role.NOTICE -> AetherColors.Warn.copy(alpha = 0.12f)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Text(
            message.text,
            color = if (message.role == ChatMessage.Role.NOTICE) AetherColors.Warn else AetherColors.Text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .widthIn(max = 520.dp)
                .background(bg, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}
