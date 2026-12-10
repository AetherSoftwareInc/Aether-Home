package com.aether.home.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.aether.home.data.AccountError
import com.aether.home.data.AccountOverview
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.LocalAppContainer
import kotlinx.coroutines.launch

@Composable
internal fun AccountSection() {
    val account = LocalAppContainer.current.account
    val scope = rememberCoroutineScope()
    var overview by remember { mutableStateOf(AccountOverview(account.hasLocalSession)) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    suspend fun perform(action: suspend () -> Unit) {
        busy = true
        message = null
        try { action() }
        catch (e: AccountError) { message = e.message }
        finally { busy = false }
    }
    LaunchedEffect(account) {
        if (account.configured) perform { overview = account.overview() } else busy = false
    }
    AetherCard(title = "AETHER-Konto") {
        if (!account.configured) {
            Text("Das optionale Konto ist in diesem Build noch nicht eingerichtet.")
        } else if (overview.signedIn) {
            Text("Angemeldet")
            TextButton(enabled = !busy, onClick = {
                scope.launch { perform { try { account.logout() } finally { overview = AccountOverview(false) } } }
            }) { Text("Abmelden") }
        } else {
            OutlinedTextField(email, { email = it }, label = { Text("E-Mail") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Passwort") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(enabled = !busy && email.isNotBlank() && password.isNotBlank(), onClick = {
                    scope.launch { perform { if (account.login(email, password, false)) { password = ""; overview = AccountOverview(true); overview = account.overview() } } }
                }) { Text("Anmelden") }
                TextButton(enabled = !busy && email.isNotBlank() && password.isNotBlank(), onClick = {
                    scope.launch { perform {
                        val signedIn = account.login(email, password, true)
                        password = ""
                        if (signedIn) { overview = AccountOverview(true); overview = account.overview() }
                        else message = "Bitte bestätige deine E-Mail-Adresse."
                    } }
                }) { Text("Registrieren") }
                TextButton(enabled = !busy && email.isNotBlank(), onClick = {
                    scope.launch { perform { account.recover(email); message = "Wenn ein Konto zu dieser Adresse gehört, erhältst du eine E-Mail." } }
                }) { Text("Passwort vergessen") }
            }
        }
        if (busy) Text("Wird geladen …")
        message?.let { Text(it) }
    }
    if (account.configured) {
        var news by remember { mutableStateOf<List<String>?>(null) }
        AetherCard(title = "AETHER-Neuigkeiten") {
            news?.ifEmpty { listOf("Keine Neuigkeiten vorhanden.") }?.forEach { Text(it) }
            TextButton(enabled = !busy, onClick = { scope.launch { perform { news = account.news() } } }) { Text("Neuigkeiten laden") }
        }
    }
    if (overview.signedIn) {
        var name by remember { mutableStateOf("") }
        var avatar by remember { mutableStateOf("") }
        LaunchedEffect(overview.signedIn) {
            try { val profile = account.profile(); name = profile.first; avatar = profile.second }
            catch (e: AccountError) { message = e.message }
        }
        AetherCard(title = "Profil") {
            OutlinedTextField(name, { name = it.take(40) }, label = { Text("Profilname") }, singleLine = true)
            OutlinedTextField(avatar, { avatar = it.take(16) }, label = { Text("Avatar (Emoji)") }, singleLine = true)
            TextButton(enabled = !busy && name.isNotBlank(), onClick = {
                scope.launch { perform { account.saveProfile(name, avatar); message = "Profil gespeichert." } }
            }) { Text("Profil speichern") }
        }
        var sync by remember { mutableStateOf(account.syncEnabled) }
        AetherCard(title = "Einstellungen synchronisieren") {
            com.aether.home.ui.components.SwitchRow(
                "Kontosync", sync, { on -> sync = on; account.setSyncEnabled(on) },
                subtitle = "Gleicht Sprachausgabe und Weckwort-Empfindlichkeit ab.",
            )
            TextButton(enabled = sync && !busy, onClick = {
                scope.launch { perform { account.syncSettings(); message = "Einstellungen abgeglichen." } }
            }) { Text("Jetzt abgleichen") }
        }
        var messages by remember { mutableStateOf<List<String>?>(null) }
        var feedback by remember { mutableStateOf("") }
        AetherCard(title = "Postfach") {
            messages?.ifEmpty { listOf("Keine Nachrichten in den letzten sieben Tagen.") }?.forEach { Text(it) }
            TextButton(enabled = !busy, onClick = { scope.launch { perform { messages = account.inbox() } } }) { Text("Nachrichten laden") }
        }
        AetherCard(title = "Feedback") {
            OutlinedTextField(feedback, { feedback = it.take(2000) }, label = { Text("Dein Feedback") }, modifier = Modifier.fillMaxWidth())
            TextButton(enabled = !busy && feedback.trim().length >= 5, onClick = {
                scope.launch { perform { account.feedback(feedback); feedback = ""; message = "Feedback gesendet." } }
            }) { Text("Feedback senden") }
        }
    }
    if (overview.signedIn) AetherCard(title = "Meine Geräte") {
        overview.devices.forEach { device ->
            Text(if (device.isLocal) "${device.name} · Dieses Gerät" else device.name)
            if (!device.isLocal) TextButton(enabled = !busy, onClick = {
                scope.launch { perform { account.removeDevice(device.id); overview = account.overview() } }
            }) { Text("Entfernen") }
        }
        TextButton(enabled = !busy, onClick = { scope.launch { perform { overview = account.overview() } } }) {
            Text("Geräte aktualisieren")
        }
    }
}
