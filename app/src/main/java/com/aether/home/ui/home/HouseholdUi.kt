package com.aether.home.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.household.Durations
import com.aether.home.core.household.HouseholdCommand
import com.aether.home.core.household.HouseholdParser
import com.aether.home.core.household.HouseholdText
import com.aether.home.core.household.nextTrigger
import com.aether.home.household.RingKind
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.IconBadge
import com.aether.home.ui.components.LevelSelector
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.rememberNow
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

private fun localOf(ms: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault())

/** Dashboard-Kachel: laufende Timer (live), nächster Wecker, nächste Erinnerung, Einkaufsliste. */
@Composable
fun HouseholdTile(modifier: Modifier, onOpen: () -> Unit) {
    val c = LocalAppContainer.current
    val state by c.household.state.collectAsStateWithLifecycle()
    val hasTimers = state.timers.isNotEmpty()
    val now by rememberNow(showSeconds = hasTimers)
    AetherCard(modifier, title = "Timer & Listen", icon = Icons.Rounded.Timer, onClick = onOpen, highlighted = hasTimers) {
        val nowMs = System.currentTimeMillis()
        state.timers.sortedBy { it.endsAtMs }.take(2).forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    Durations.clock((t.endsAtMs - nowMs + 999) / 1000),
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Light),
                    color = AetherColors.Accent,
                )
                Spacer(Modifier.width(Spacing.s))
                Text(t.label ?: "Timer", style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                IconButton(onClick = { c.household.cancelTimer(t.id) }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Timer stoppen", tint = AetherColors.TextFaint, modifier = Modifier.size(18.dp))
                }
            }
        }
        val zone = ZoneId.systemDefault()
        state.alarms.mapNotNull { a -> a.nextTrigger(now, zone)?.let { a to it } }.minByOrNull { it.second }?.let { (_, at) ->
            InfoLine(Icons.Rounded.Alarm, "Wecker ${HouseholdText.whenText(at, now)}")
        }
        state.reminders.minByOrNull { it.atMs }?.let { r ->
            InfoLine(Icons.Rounded.NotificationsActive, "${HouseholdText.whenText(localOf(r.atMs), now)}: ${r.text}")
        }
        val open = state.shopping.filter { !it.done }
        if (open.isNotEmpty()) InfoLine(Icons.Rounded.ShoppingCart, "${open.size} auf der Liste: ${open.take(3).joinToString(", ") { it.text }}${if (open.size > 3) " …" else ""}")
        if (!hasTimers && open.isEmpty() && state.alarms.none { it.enabled } && state.reminders.isEmpty()) {
            Text("Sag z. B. „Timer 10 Minuten Nudeln“, „Weck mich um 7“ oder „Milch auf die Einkaufsliste“.", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
        }
    }
}

@Composable
private fun InfoLine(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = AetherColors.Accent2, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(Spacing.s))
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Vollansicht: Timer · Wecker · Erinnerungen · Einkaufsliste nebeneinander (Querformat). */
@Composable
fun HouseholdScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().padding(horizontal = Spacing.xl, vertical = Spacing.m)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Zurück", tint = Color.White) }
            Text("Timer, Wecker & Listen", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(Spacing.s))
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            TimerPanel(Modifier.weight(1f).fillMaxHeight())
            AlarmPanel(Modifier.weight(1f).fillMaxHeight())
            ReminderPanel(Modifier.weight(1f).fillMaxHeight())
            ShoppingPanel(Modifier.weight(1.1f).fillMaxHeight())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimerPanel(modifier: Modifier) {
    val c = LocalAppContainer.current
    val state by c.household.state.collectAsStateWithLifecycle()
    val now by rememberNow(showSeconds = state.timers.isNotEmpty())
    AetherCard(modifier, title = "Timer", icon = Icons.Rounded.Timer) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1, 3, 5, 10, 15, 30, 60).forEach { m ->
                OutlinedButton(onClick = { c.household.startTimer(m * 60L, null) }, contentPadding = ButtonDefaults.TextButtonContentPadding) {
                    Text(if (m < 60) "$m Min" else "1 Std")
                }
            }
        }
        val nowMs = now.let { System.currentTimeMillis() }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            items(state.timers.sortedBy { it.endsAtMs }, key = { it.id }) { t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(Durations.clock((t.endsAtMs - nowMs + 999) / 1000), fontSize = 34.sp, fontWeight = FontWeight.Light, color = AetherColors.Accent)
                        Text("${t.label ?: "Timer"} · ${Durations.speak(t.durationMs / 1000)}", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                    }
                    IconButton(onClick = { c.household.cancelTimer(t.id) }) { Icon(Icons.Rounded.Close, contentDescription = "Stoppen", tint = AetherColors.TextDim) }
                }
            }
        }
        if (state.timers.isEmpty()) Text("Kein Timer aktiv.", color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

private enum class Repeat(val label: String, val days: Set<Int>) {
    ONCE("Einmalig", emptySet()), WORKDAYS("Werktags", setOf(1, 2, 3, 4, 5)), DAILY("Täglich", (1..7).toSet()), WEEKEND("Wochenende", setOf(6, 7))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlarmPanel(modifier: Modifier) {
    val c = LocalAppContainer.current
    val state by c.household.state.collectAsStateWithLifecycle()
    val now by rememberNow(showSeconds = false)
    var adding by remember { mutableStateOf(false) }
    AetherCard(
        modifier, title = "Wecker", icon = Icons.Rounded.Alarm,
        trailing = { IconButton(onClick = { adding = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Rounded.Add, contentDescription = "Wecker hinzufügen", tint = AetherColors.Accent) } },
    ) {
        if (!c.household.scheduler.canScheduleExact()) {
            Text("Android verschiebt Wecker evtl. um einige Minuten – Freigabe „Wecker & Erinnerungen“ unter Einstellungen → Dashboard-Modus.", style = MaterialTheme.typography.bodySmall, color = AetherColors.Warn)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            items(state.alarms.sortedBy { it.hour * 60 + it.minute }, key = { it.id }) { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("%d:%02d".format(a.hour, a.minute), fontSize = 30.sp, fontWeight = FontWeight.Light, color = if (a.enabled) AetherColors.Text else AetherColors.TextFaint)
                        val sub = if (a.days.isNotEmpty()) HouseholdText.daysText(a.days)
                        else a.nextTrigger(now, ZoneId.systemDefault())?.let { HouseholdText.whenText(it, now) } ?: "aus"
                        Text(listOfNotNull(a.label, sub).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                    }
                    Switch(checked = a.enabled, onCheckedChange = { c.household.toggleAlarm(a.id, it) })
                    IconButton(onClick = { c.household.deleteAlarm(a.id) }) { Icon(Icons.Rounded.Close, contentDescription = "Löschen", tint = AetherColors.TextFaint) }
                }
            }
        }
        if (state.alarms.isEmpty()) Text("Kein Wecker gestellt.", color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
    }
    if (adding) {
        val picker = rememberTimePickerState(initialHour = 7, initialMinute = 0, is24Hour = true)
        var repeat by remember { mutableStateOf(Repeat.ONCE) }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Neuer Wecker") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    TimePicker(state = picker)
                    LevelSelector(Repeat.entries, repeat, { it.label }, { repeat = it })
                }
            },
            confirmButton = {
                Button(onClick = {
                    c.household.setAlarm(picker.hour, picker.minute, repeat.days, null, null)
                    adding = false
                }) { Text("Stellen") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Abbrechen") } },
        )
    }
}

@Composable
private fun ReminderPanel(modifier: Modifier) {
    val c = LocalAppContainer.current
    val state by c.household.state.collectAsStateWithLifecycle()
    val now by rememberNow(showSeconds = false)
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun add() {
        val text = input.trim()
        if (text.isEmpty()) return
        when (val cmd = HouseholdParser.parse("Erinnere mich $text", LocalDateTime.now())) {
            is HouseholdCommand.AddReminder -> { c.household.addReminder(cmd.at, cmd.text); input = ""; error = null }
            else -> error = "Bitte mit Zeit, z. B. „morgen 15 Uhr Zahnarzt“ oder „in 20 Minuten Wäsche“."
        }
    }
    AetherCard(modifier, title = "Erinnerungen", icon = Icons.Rounded.NotificationsActive) {
        OutlinedTextField(
            value = input, onValueChange = { input = it; error = null }, singleLine = true,
            placeholder = { Text("morgen 15 Uhr Zahnarzt") },
            trailingIcon = { IconButton(onClick = { add() }) { Icon(Icons.Rounded.Add, contentDescription = "Hinzufügen") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AetherColors.Warn) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            items(state.reminders.sortedBy { it.atMs }, key = { it.id }) { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.text, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(HouseholdText.whenText(localOf(r.atMs), now), style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                    }
                    IconButton(onClick = { c.household.deleteReminder(r.id) }) { Icon(Icons.Rounded.Close, contentDescription = "Löschen", tint = AetherColors.TextFaint) }
                }
            }
        }
        if (state.reminders.isEmpty()) Text("Keine Erinnerungen.", color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ShoppingPanel(modifier: Modifier) {
    val c = LocalAppContainer.current
    val state by c.household.state.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    fun add() {
        val items = HouseholdParser.extractItems(input).ifEmpty { listOf(input.trim()).filter { it.isNotEmpty() } }
        if (items.isNotEmpty()) c.household.addItems(items)
        input = ""
    }
    AetherCard(
        modifier, title = "Einkaufsliste", icon = Icons.Rounded.ShoppingCart,
        trailing = {
            if (state.shopping.any { it.done }) {
                IconButton(onClick = { c.household.clearDone() }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Erledigte entfernen", tint = AetherColors.TextDim)
                }
            }
        },
    ) {
        OutlinedTextField(
            value = input, onValueChange = { input = it }, singleLine = true,
            placeholder = { Text("Milch, Eier und Brot") },
            trailingIcon = { IconButton(onClick = { add() }) { Icon(Icons.Rounded.Add, contentDescription = "Hinzufügen") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            modifier = Modifier.fillMaxWidth(),
        )
        LazyColumn {
            items(state.shopping.sortedBy { it.done }, key = { it.id }) { item ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { c.household.toggleItem(item.id) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (item.done) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank, contentDescription = null,
                        tint = if (item.done) AetherColors.Ok else AetherColors.TextDim,
                    )
                    Spacer(Modifier.width(Spacing.s))
                    Text(
                        item.text, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                        color = if (item.done) AetherColors.TextFaint else AetherColors.Text,
                        textDecoration = if (item.done) TextDecoration.LineThrough else null,
                    )
                    IconButton(onClick = { c.household.deleteItem(item.id) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Entfernen", tint = AetherColors.TextFaint, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        if (state.shopping.isEmpty()) Text("Die Liste ist leer.", color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

/** Liegt über allem, solange etwas klingelt: große Knöpfe „Stopp“ und „Schlummern“ (auch per Sprache). */
@Composable
fun RingingOverlay() {
    val c = LocalAppContainer.current
    val ringing by c.household.ringing.collectAsStateWithLifecycle()
    val current = ringing.lastOrNull() ?: return
    val pulse by rememberInfiniteTransition(label = "ring").animateFloat(
        initialValue = 1f, targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse",
    )
    Box(
        Modifier.fillMaxSize().background(AetherColors.Background.copy(alpha = 0.96f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
            val icon = when (current.kind) {
                RingKind.TIMER -> Icons.Rounded.Timer
                RingKind.ALARM -> Icons.Rounded.Alarm
                RingKind.REMINDER -> Icons.Rounded.NotificationsActive
            }
            IconBadge(icon, Modifier.scale(pulse), size = 120.dp, tint = AetherColors.Accent)
            Text(current.title, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
            Text(current.text, style = MaterialTheme.typography.titleLarge, color = AetherColors.TextDim, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 48.dp))
            if (ringing.size > 1) Text("+${ringing.size - 1} weitere", color = AetherColors.TextFaint)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
                if (current.kind != RingKind.REMINDER) {
                    OutlinedButton(onClick = { c.household.snooze(9, current.id) }, modifier = Modifier.height(64.dp)) {
                        Icon(Icons.Rounded.Snooze, contentDescription = null)
                        Spacer(Modifier.width(Spacing.s))
                        Text("Schlummern", style = MaterialTheme.typography.titleMedium)
                    }
                }
                Button(onClick = { c.household.stopRinging(current.id) }, modifier = Modifier.height(64.dp).width(220.dp)) {
                    Text(if (current.kind == RingKind.REMINDER) "Erledigt" else "Stopp", style = MaterialTheme.typography.titleMedium)
                }
            }
            Text("Oder sag „Aether, stopp“.", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextFaint)
        }
    }
}
