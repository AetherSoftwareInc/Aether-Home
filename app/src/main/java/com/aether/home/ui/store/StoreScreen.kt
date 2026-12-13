@file:OptIn(ExperimentalLayoutApi::class)

package com.aether.home.ui.store

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.connectors.ActionResult
import com.aether.home.connectors.InstalledConnector
import com.aether.home.connectors.StoreItem
import com.aether.home.core.connectors.ActionRisk
import com.aether.home.core.connectors.ConnectorAction
import com.aether.home.core.connectors.ConnectorCategory
import com.aether.home.core.connectors.ConnectorSetting
import com.aether.home.core.connectors.ParamType
import com.aether.home.core.connectors.SettingType
import com.aether.home.core.settings.ExperienceLevel
import com.aether.home.data.AppSettings
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.AetherIcons
import com.aether.home.ui.components.Badge
import com.aether.home.ui.components.IconBadge
import com.aether.home.ui.components.LevelSelector
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.NoteRow
import com.aether.home.ui.components.StatusPill
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import kotlinx.coroutines.launch

private sealed interface Filter {
    data object All : Filter
    data object Installed : Filter
    data class Category(val c: ConnectorCategory) : Filter
}

/**
 * KONNEKTOREN-STORE (Querformat):
 *   links  – Suche + Kategorien
 *   Mitte  – Karten der Konnektoren
 *   rechts – Details: Aktionen („Neu“), Einstellungen, Ausprobieren, Installieren/Aktivieren
 */
@Composable
fun StoreScreen(initialConnectorId: String?, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val c = LocalAppContainer.current
    val store by c.connectors.store.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val online by c.connectivity.isOnline.collectAsStateWithLifecycle()
    var community by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by remember { mutableStateOf<Filter>(Filter.All) }
    var selectedId by rememberSaveable { mutableStateOf(initialConnectorId) }

    LaunchedEffect(Unit) { if (store.lastCheckMs == 0L) c.connectors.refreshCatalog() }

    val results = remember(store.items, query, filter, community) {
        val cat = (filter as? Filter.Category)?.c
        c.connectors.search(query, cat).filter {
            (filter != Filter.Installed || it.installed != null) &&
                (community == !it.entry.id.startsWith("aether."))
        }
    }
    val selected = store.items.firstOrNull { it.entry.id == selectedId }
    // Mehrfachauswahl: „Auswählen“ → Karten antippen → „X installieren“
    var selecting by rememberSaveable { mutableStateOf(false) }
    val picked = remember { mutableStateMapOf<String, Boolean>() }
    val installable = results.filter { it.installed == null || it.updateAvailable }
    val pickedIds = picked.filterValues { it }.keys.filter { id -> installable.any { it.entry.id == id } }
    val batchBusy = store.busy.isNotEmpty()
    fun installIds(ids: Collection<String>) {
        c.appScope.launch { c.connectors.installMany(ids) }
        picked.clear()
        selecting = false
    }

    Row(Modifier.fillMaxSize().padding(Spacing.l)) {
        // ── Navigation ──
        Column(Modifier.width(210.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Zurück", tint = Color.White) }
                Text("Skills", style = MaterialTheme.typography.headlineSmall)
            }
            Spacer(Modifier.height(Spacing.s))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(60) },
                placeholder = { Text("Suchen, z. B. „Nachrichten“") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Suche leeren") } },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Spacing.s))
            FilterChip(selected = !community, onClick = { community = false; selectedId = null }, label = { Text("Offiziell · Aether") })
            FilterChip(selected = community, onClick = { community = true; selectedId = null }, label = { Text("Community") })
            NavItem("Alle", Icons.Rounded.Apps, filter == Filter.All, store.items.size) { filter = Filter.All }
            NavItem("Installiert", Icons.Rounded.CheckCircle, filter == Filter.Installed, store.items.count { it.installed != null }) { filter = Filter.Installed }
            Text("KATEGORIEN", style = MaterialTheme.typography.labelSmall, color = AetherColors.TextFaint, modifier = Modifier.padding(start = 12.dp, top = Spacing.m, bottom = 4.dp))
            ConnectorCategory.entries.filter { cat -> cat != ConnectorCategory.OTHER || store.items.any { ConnectorCategory.fromId(it.entry.category) == cat } }.forEach { cat ->
                NavItem(cat.label, AetherIcons.named(cat.icon), (filter as? Filter.Category)?.c == cat, store.items.count { ConnectorCategory.fromId(it.entry.category) == cat }) {
                    filter = Filter.Category(cat)
                }
            }
            Spacer(Modifier.height(Spacing.m))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp)) {
                if (store.refreshing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Icon(if (store.online) Icons.Rounded.CheckCircle else Icons.Rounded.CloudOff, null, tint = AetherColors.TextFaint, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(Spacing.s))
                Text(
                    if (store.online) "Online-Katalog" else "Eingebauter Katalog",
                    style = MaterialTheme.typography.labelMedium, color = AetherColors.TextFaint, modifier = Modifier.weight(1f),
                )
                IconButton(enabled = online && !store.refreshing, onClick = { c.appScope.launch { c.connectors.updateAll() } }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Katalog und Updates prüfen", tint = AetherColors.TextDim)
                }
            }
            store.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextFaint, modifier = Modifier.padding(horizontal = 8.dp)) }
        }

        Spacer(Modifier.width(Spacing.l))

        // ── Ergebnisse ──
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = Spacing.m)) {
                Text(
                    when {
                        selecting -> "${pickedIds.size} ausgewählt"
                        query.isNotBlank() -> "${results.size} Treffer für „$query“"
                        filter is Filter.Category -> (filter as Filter.Category).c.label
                        filter == Filter.Installed -> "Installierte Konnektoren"
                        else -> "Alle Konnektoren"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).padding(top = 6.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selecting) {
                    TextButton(onClick = {
                        val all = installable.all { picked[it.entry.id] == true }
                        installable.forEach { picked[it.entry.id] = !all }
                    }) { Text(if (installable.isNotEmpty() && installable.all { picked[it.entry.id] == true }) "Keine" else "Alle wählen") }
                    TextButton(onClick = { selecting = false; picked.clear() }) { Text("Abbrechen") }
                    Button(enabled = pickedIds.isNotEmpty() && !batchBusy, onClick = { installIds(pickedIds) }) {
                        Icon(Icons.Rounded.Download, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("${pickedIds.size} installieren")
                    }
                } else if (installable.isNotEmpty()) {
                    OutlinedButton(enabled = !batchBusy, onClick = { selecting = true }) {
                        Icon(Icons.Rounded.Checklist, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Auswählen")
                    }
                    Spacer(Modifier.width(Spacing.s))
                    Button(enabled = !batchBusy, onClick = { installIds(installable.map { it.entry.id }) }) {
                        if (batchBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = AetherColors.Background)
                        else Icon(Icons.Rounded.Download, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (installable.size == results.size) "Alle installieren (${installable.size})" else "Restliche installieren (${installable.size})")
                    }
                }
            }
            if (community) {
                NoteRow("ACHTUNG: Diese Skills stammen nicht von Aether. Aether übernimmt keine Haftung. Eingereichte Skills werden vor der Veröffentlichung geprüft.", Icons.Rounded.Info)
            }
            if (results.isEmpty()) {
                NoteRow(if (community) "Hier erscheinen freigegebene Community-Skills und deine lokal installierten eigenen Skills." else "Keine passenden Skills gefunden.", Icons.Rounded.Info)
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 250.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(results, key = { it.entry.id }) { item ->
                    val canPick = item.installed == null || item.updateAvailable
                    ConnectorCard(
                        item,
                        selected = if (selecting) picked[item.entry.id] == true else item.entry.id == selectedId,
                        busy = item.entry.id in store.busy,
                        pick = if (selecting) (if (canPick) picked[item.entry.id] == true else null) else null,
                        selecting = selecting,
                    ) {
                        if (selecting) { if (canPick) picked[item.entry.id] = picked[item.entry.id] != true }
                        else selectedId = item.entry.id
                    }
                }
            }
        }

        if (selected != null) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { selectedId = null },
                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
            ) {
                androidx.compose.material3.Surface(
                    Modifier.fillMaxWidth(0.85f).fillMaxHeight(0.92f),
                    shape = RoundedCornerShape(24.dp), color = AetherColors.Surface,
                ) {
                    ConnectorDetail(selected, settings, busy = selected.entry.id in store.busy,
                        onClose = { selectedId = null }, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun NavItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, count: Int, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) AetherColors.SurfaceHigh else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (selected) AetherColors.Accent else AetherColors.TextDim, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Spacing.m))
        Text(label, style = MaterialTheme.typography.titleSmall, color = if (selected) AetherColors.Text else AetherColors.TextDim, modifier = Modifier.weight(1f))
        Text("$count", style = MaterialTheme.typography.labelMedium, color = AetherColors.TextFaint)
    }
}

@Composable
private fun ConnectorCard(item: StoreItem, selected: Boolean, busy: Boolean, pick: Boolean? = null, selecting: Boolean = false, onClick: () -> Unit) {
    val installed = item.installed
    AetherCard(onClick = onClick, highlighted = selected, modifier = Modifier.fillMaxWidth().height(168.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(AetherIcons.named(item.entry.icon), size = 44.dp, tint = if (installed?.state?.enabled == false) AetherColors.TextFaint else AetherColors.Accent)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(item.entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${ConnectorCategory.fromId(item.entry.category).label} · v${item.entry.version}", style = MaterialTheme.typography.labelMedium, color = AetherColors.TextFaint)
            }
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else if (selecting) Icon(
                when (pick) { true -> Icons.Rounded.CheckBox; false -> Icons.Rounded.CheckBoxOutlineBlank; null -> Icons.Rounded.CheckCircle },
                contentDescription = when (pick) { true -> "Ausgewählt"; false -> "Nicht ausgewählt"; null -> "Bereits installiert" },
                tint = when (pick) { true -> AetherColors.Accent; false -> AetherColors.TextDim; null -> AetherColors.Ok },
            )
        }
        Text(item.entry.description, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                item.updateAvailable -> Badge("Update", AetherColors.Accent2)
                installed != null && !installed.state.enabled -> Badge("Deaktiviert", AetherColors.TextDim)
                installed != null -> Badge("Installiert", AetherColors.Ok)
                else -> Badge("Verfügbar", AetherColors.Accent)
            }
            if ((installed?.state?.newActions?.size ?: 0) > 0) Badge("${installed!!.state.newActions.size} neu", AetherColors.Warn)
        }
    }
}

@Composable
private fun ConnectorDetail(item: StoreItem, settings: AppSettings, busy: Boolean, onClose: () -> Unit, modifier: Modifier) {
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val installed = item.installed
    var error by remember(item.entry.id) { mutableStateOf<String?>(null) }
    var tryAction by remember(item.entry.id) { mutableStateOf<ConnectorAction?>(null) }

    AetherCard(modifier = modifier, contentPadding = Spacing.xl) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(AetherIcons.named(item.entry.icon), size = 52.dp)
                Spacer(Modifier.width(Spacing.m))
                Column(Modifier.weight(1f)) {
                    Text(item.entry.name, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Version ${installed?.manifest?.version ?: item.entry.version}" + if (item.updateAvailable) " → ${item.entry.version}" else "",
                        style = MaterialTheme.typography.labelMedium, color = AetherColors.TextDim,
                    )
                }
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Schließen", tint = AetherColors.TextDim) }
            }
            Text(installed?.manifest?.description ?: item.entry.description, style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim)

            // Hauptaktionen
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                when {
                    installed == null -> Button(enabled = !busy, onClick = { scope.launch { error = c.connectors.install(item.entry.id) } }) {
                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Installieren")
                    }
                    item.updateAvailable -> Button(enabled = !busy, onClick = { scope.launch { error = c.connectors.install(item.entry.id) } }) {
                        Icon(Icons.Rounded.Update, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Aktualisieren")
                    }
                    else -> Unit
                }
                if (installed != null) {
                    Text("Aktiv", style = MaterialTheme.typography.titleSmall)
                    Switch(checked = installed.state.enabled, onCheckedChange = { on -> scope.launch { c.connectors.setEnabled(installed.id, on) } })
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { scope.launch { c.connectors.uninstall(installed.id) } }) {
                        Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Entfernen")
                    }
                }
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            error?.let { NoteRow(it, Icons.Rounded.Error, AetherColors.Danger) }
            installed?.state?.lastChange?.let { NoteRow("Letztes Update: $it", Icons.Rounded.NewReleases, AetherColors.Accent2) }

            // Hinweise: benötigte Apps / Berechtigungen / Netz
            val manifest = installed?.manifest
            if (manifest != null) {
                if (manifest.permissions.isNotEmpty()) {
                    NoteRow("Benötigt ggf.: " + manifest.permissions.joinToString { permissionLabel(it) }, Icons.Rounded.Lock)
                }
                if (manifest.network.allowUserHost || manifest.network.allowedHosts.isNotEmpty()) {
                    NoteRow(
                        "Darf nur ansprechen: " + (manifest.network.allowedHosts + if (manifest.network.allowUserHost) listOf("deine eingetragene Adresse") else emptyList()).joinToString(),
                        Icons.Rounded.Info,
                    )
                }
                installed.missingRequiredSettings().takeIf { it.isNotEmpty() }?.let { missing ->
                    NoteRow("Bitte einrichten: " + missing.joinToString { it.label }, Icons.Rounded.WarningAmber, AetherColors.Warn)
                }
            }

            // Aktionen
            Text("Aktionen", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.s))
            if (manifest == null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.entry.actions.forEach { StatusPill(it, color = AetherColors.Text) }
                }
            } else {
                manifest.actions.forEach { a ->
                    ActionRow(installed, a, onTry = { tryAction = a })
                }
            }
            if (item.entry.tags.isNotEmpty() && settings.experienceLevel.shows(ExperienceLevel.ADVANCED)) {
                Text("Suchbegriffe", style = MaterialTheme.typography.titleSmall, color = AetherColors.TextDim)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.entry.tags.forEach { StatusPill(it) }
                }
            }

            // Einstellungen des Konnektors
            if (manifest != null) {
                val visible = manifest.settings.filter { settings.experienceLevel.ordinal >= it.minLevel || it.required }
                if (visible.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = Spacing.s)) {
                        Icon(Icons.Rounded.Settings, null, tint = AetherColors.TextDim, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(Spacing.s))
                        Text("Einstellungen", style = MaterialTheme.typography.titleMedium)
                    }
                    PhoneSetupButton(installed)
                    visible.forEach { s -> SettingField(installed, s) }
                    val hidden = manifest.settings.size - visible.size
                    if (hidden > 0) NoteRow("$hidden weitere Option(en) ab Stufe „Erweitert“ (Einstellungen → Bedienung).", Icons.Rounded.Info)
                }
                if (manifest.changelog.isNotEmpty() && settings.experienceLevel.shows(ExperienceLevel.STANDARD)) {
                    Text("Änderungen", style = MaterialTheme.typography.titleSmall, color = AetherColors.TextDim)
                    manifest.changelog.take(6).forEach { Text("· $it", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim) }
                }
            }
        }
    }

    tryAction?.let { a -> if (installed != null) TryActionDialog(installed, a) { tryAction = null } }
}

private fun permissionLabel(p: String) = when (p) {
    "contacts" -> "Kontakte"; "calendar" -> "Kalender"; "images" -> "Fotos"; "camera" -> "Kamera"
    "overlay" -> "Über anderen Apps einblenden"; "notifications" -> "Benachrichtigungen"; else -> p
}

@Composable
private fun ActionRow(c: InstalledConnector, a: ConnectorAction, onTry: () -> Unit) {
    val container = LocalAppContainer.current
    val unsupported = container.connectors.unsupportedReason(c, a)
    val isNew = a.id in c.state.newActions
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AetherColors.Background)
            .border(1.dp, if (isNew) AetherColors.Warn.copy(alpha = 0.4f) else AetherColors.Outline.copy(alpha = 0.5f), shape)
            .padding(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AetherIcons.named(a.icon), null, tint = if (unsupported == null) AetherColors.Accent else AetherColors.TextFaint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(a.title, style = MaterialTheme.typography.titleSmall)
                if (isNew) { Spacer(Modifier.width(6.dp)); Badge("Neu", AetherColors.Warn) }
                if (a.risk == ActionRisk.HIGH) { Spacer(Modifier.width(6.dp)); Badge("Mit Bestätigung", AetherColors.Accent2) }
            }
            when {
                unsupported != null -> Text(unsupported, style = MaterialTheme.typography.bodySmall, color = AetherColors.Warn)
                a.utterances.isNotEmpty() -> Text("„${exampleOf(a.utterances.first())}“", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                a.description.isNotBlank() -> Text(a.description, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
            }
        }
        if (unsupported == null && c.state.enabled) {
            IconButton(onClick = onTry) { Icon(Icons.Rounded.PlayArrow, contentDescription = "Ausprobieren", tint = AetherColors.Accent) }
        }
    }
}

/** Macht aus „schalte [das] licht {room?} an“ ein lesbares Beispiel. */
internal fun exampleOf(utterance: String): String = utterance
    .replace(Regex("\\[([^\\]|]*)[^\\]]*]"), "$1")
    .replace(Regex("\\(([^)|]*)[^)]*\\)"), "$1")
    .replace(Regex("\\{(\\w+)\\??\\}")) { m ->
        when (m.groupValues[1]) {
            "contact", "to" -> "Anna"; "text" -> "bin gleich da"; "room" -> "Wohnzimmer"; "query" -> "Katze"; "temperature" -> "21"
            "brightness" -> "50"; "app" -> "YouTube"; "place" -> "München"; "when" -> "morgen"; else -> "…"
        }
    }
    .replace(Regex("\\s+"), " ").trim()

/** Einstellungen bequem am Handy eintippen: QR-Code mit Einmal-Adresse im Heimnetz. */
@Composable
private fun PhoneSetupButton(c: InstalledConnector) {
    val container = LocalAppContainer.current
    val session by container.skillSetup.session.collectAsStateWithLifecycle()
    var failed by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        container.skillSetup.saved.collect { name -> android.widget.Toast.makeText(container.appContext, "„$name“ gespeichert", android.widget.Toast.LENGTH_LONG).show() }
    }
    OutlinedButton(onClick = { failed = container.skillSetup.start(c.id) == null }) { Text("Am Handy eingeben (QR-Code)") }
    if (failed) NoteRow("Kein WLAN gefunden. Aether und das Handy müssen im selben WLAN sein.", Icons.Rounded.Info)
    val s = session
    if (s != null && s.connectorId == c.id) {
        val bmp = remember(s.url) { com.aether.home.ui.home.qrBitmap(s.url, 512) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { container.skillSetup.stop() },
            title = { Text("${c.manifest.name} am Handy einrichten") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    bmp?.let { androidx.compose.foundation.Image(it.asImageBitmap(), contentDescription = "QR-Code", modifier = Modifier.size(240.dp)) }
                    Text("Mit der Handy-Kamera scannen. Das Handy muss im selben WLAN sein. Die Adresse gilt 5 Minuten und nur einmal.", color = AetherColors.TextDim)
                    Text(s.url, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                }
            },
            confirmButton = { TextButton(onClick = { container.skillSetup.stop() }) { Text("Schließen") } },
        )
    }
}

@Composable
private fun SettingField(c: InstalledConnector, s: ConnectorSetting) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val current = c.setting(s.key)
    fun save(v: String) = scope.launch { container.connectors.setSetting(c.id, s.key, v) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (s.type) {
            SettingType.BOOLEAN -> com.aether.home.ui.components.SwitchRow(s.label, current == "true", { save(it.toString()) }, s.description.ifBlank { null })
            SettingType.CHOICE -> {
                Text(s.label + if (s.required) " *" else "", style = MaterialTheme.typography.titleSmall)
                if (s.options.size <= 4) {
                    LevelSelector(s.options, s.options.firstOrNull { it.value == current } ?: s.options.first(), { it.label }, { save(it.value) })
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        s.options.forEach { o -> FilterChip(selected = o.value == current, onClick = { save(o.value) }, label = { Text(o.label) }) }
                    }
                }
                if (s.description.isNotBlank()) Text(s.description, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
            }
            else -> {
                var text by remember(c.id, s.key, current) { mutableStateOf(if (s.type == SettingType.SECRET) "" else current) }
                val isSecret = s.type == SettingType.SECRET
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(2000) },
                    label = { Text(s.label + if (s.required) " *" else "") },
                    placeholder = { if (isSecret && current.isNotEmpty()) Text("gespeichert – zum Ändern neu eingeben") },
                    supportingText = { if (s.description.isNotBlank()) Text(s.description) },
                    singleLine = s.type != SettingType.TEXT || s.key != "signature",
                    visualTransformation = if (isSecret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = when (s.type) {
                            SettingType.URL -> KeyboardType.Uri; SettingType.NUMBER -> KeyboardType.Number; SettingType.PHONE -> KeyboardType.Phone
                            SettingType.SECRET -> KeyboardType.Password; else -> KeyboardType.Text
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                val changed = if (isSecret) text.isNotEmpty() else text != current
                if (changed) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Button(onClick = { save(text.trim()); if (isSecret) text = "" }) { Text("Speichern") }
                        TextButton(onClick = { text = if (isSecret) "" else current }) { Text("Verwerfen") }
                    }
                }
            }
        }
    }
}

/** Aktion direkt aus dem Store ausführen – mit Formular für die Parameter. */
@Composable
private fun TryActionDialog(c: InstalledConnector, a: ConnectorAction, onDismiss: () -> Unit) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val values = remember(a.id) { mutableStateMapOf<String, String>().apply { a.params.forEach { p -> p.default?.let { put(p.name, it) } } } }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ActionResult?>(null) }

    fun execute() {
        running = true
        scope.launch {
            val r = container.executor.execute(c.id, a.id, values.toMap(), container.settings.current().detailLevel)
            running = false
            result = r
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) execute()
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(AetherIcons.named(a.icon), null) },
        title = { Text(a.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (a.description.isNotBlank()) Text(a.description, color = AetherColors.TextDim)
                a.params.filter { it.type != ParamType.ATTACHMENTS }.forEach { p ->
                    OutlinedTextField(
                        value = values[p.name].orEmpty(),
                        onValueChange = { values[p.name] = it.take(500) },
                        label = { Text(p.label + if (p.required) " *" else "") },
                        singleLine = p.type != ParamType.TEXT,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (a.risk == ActionRisk.HIGH) NoteRow("Wird nur vorbereitet – gesendet wird in der Ziel-App durch dich.", Icons.Rounded.Info)
                when (val r = result) {
                    is ActionResult.Done -> {
                        NoteRow(r.message, Icons.Rounded.CheckCircle, AetherColors.Ok)
                        r.lines.forEach { Text("· $it", style = MaterialTheme.typography.bodySmall) }
                        if (r.images.isNotEmpty()) com.aether.home.ui.home.ImageStrip(r.images)
                    }
                    is ActionResult.Failed -> NoteRow(r.message, Icons.Rounded.Error, AetherColors.Danger)
                    is ActionResult.NeedsInput -> NoteRow(r.message, Icons.Rounded.WarningAmber, AetherColors.Warn)
                    is ActionResult.NeedsSetup -> NoteRow(r.message, Icons.Rounded.WarningAmber, AetherColors.Warn)
                    is ActionResult.NeedsPermission -> {
                        NoteRow(r.message, Icons.Rounded.Lock, AetherColors.Warn)
                        OutlinedButton(onClick = { permissionLauncher.launch(r.permission) }) { Text("Zugriff erlauben") }
                    }
                    null -> Unit
                }
            }
        },
        confirmButton = {
            Button(enabled = !running, onClick = ::execute) {
                if (running) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Ausführen")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}
