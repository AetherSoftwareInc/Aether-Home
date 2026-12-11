package com.aether.home.ui.settings

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.household.AlarmSettings
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.theme.AetherColors

/** Wecker: Ton oder Spotify, sanft lauter werden, Höchstlautstärke, Taschenlampe, Briefing danach. */
@Composable
internal fun AlarmSection() {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val s by c.alarmSettings.state.collectAsStateWithLifecycle()
    fun set(block: (AlarmSettings) -> AlarmSettings) = c.alarmSettings.update(block)
    var testing by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        else @Suppress("DEPRECATION") res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        val name = uri?.let { runCatching { RingtoneManager.getRingtone(context, it)?.getTitle(context) }.getOrNull() }.orEmpty()
        set { it.copy(toneUri = uri?.toString().orEmpty(), toneName = name, source = AlarmSettings.SOURCE_RINGTONE) }
    }

    AetherCard(title = "Weckton", icon = Icons.Rounded.MusicNote) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = s.source == AlarmSettings.SOURCE_RINGTONE, onClick = { set { it.copy(source = AlarmSettings.SOURCE_RINGTONE) } }, label = { Text("Ton vom Handy") })
            FilterChip(selected = s.source == AlarmSettings.SOURCE_SPOTIFY, onClick = { set { it.copy(source = AlarmSettings.SOURCE_SPOTIFY) } }, label = { Text("Spotify-Playlist") })
        }
        if (s.source == AlarmSettings.SOURCE_RINGTONE) {
            SettingRow("Ton", s.toneName.ifBlank { "Standard-Weckton" }) {
                OutlinedButton(onClick = {
                    picker.launch(
                        Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM or RingtoneManager.TYPE_RINGTONE)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Weckton wählen")
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, s.toneUri.takeIf { it.isNotBlank() }?.let(Uri::parse)),
                    )
                }) { Text("Ändern") }
            }
        } else {
            OutlinedTextField(
                value = s.spotifyPlaylist,
                onValueChange = { v -> set { it.copy(spotifyPlaylist = v) } },
                label = { Text("Playlist, z. B. „Dein Mix der Woche“") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Klappt Spotify mal nicht (offline, nicht verbunden), klingelt der normale Weckton.", color = AetherColors.TextDim)
        }
    }

    AetherCard(title = "Sanft aufwachen", icon = Icons.Rounded.WbTwilight) {
        SettingRow("Leise anfangen und langsam lauter werden", "Aus = sofort volle Lautstärke") {
            Switch(checked = s.gentle, onCheckedChange = { v -> set { it.copy(gentle = v) } })
        }
        if (s.gentle) {
            // Regler: beim Ziehen nur die Anzeige ändern, gespeichert wird beim Loslassen (kein Springen, keine Schreibflut).
            var fade by remember(s.fadeMinutes) { mutableStateOf(s.fadeMinutes.toFloat()) }
            Text(if (fade.roundToInt() == 0) "Lauter werden: sofort" else "Lauter werden über ${fade.roundToInt()} Minuten")
            Slider(value = fade, onValueChange = { fade = it }, onValueChangeFinished = { set { it.copy(fadeMinutes = fade.roundToInt()) } }, valueRange = 0f..15f, steps = 14)
        }
        var maxVol by remember(s.maxVolume) { mutableStateOf(s.maxVolume.toFloat()) }
        Text("Höchstlautstärke: ${maxVol.roundToInt()} %")
        Slider(value = maxVol, onValueChange = { maxVol = it }, onValueChangeFinished = { set { it.copy(maxVolume = maxVol.roundToInt()) } }, valueRange = 5f..100f, steps = 18)
        var maxRing by remember(s.maxRingMinutes) { mutableStateOf(s.maxRingMinutes.toFloat()) }
        Text("Klingelt höchstens ${maxRing.roundToInt()} Minuten")
        Slider(value = maxRing, onValueChange = { maxRing = it }, onValueChangeFinished = { set { it.copy(maxRingMinutes = maxRing.roundToInt()) } }, valueRange = 1f..60f, steps = 58)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (testing) { c.gentleAlarm.stop(); testing = false } else { c.gentleAlarm.start(previewSeconds = 15); testing = true }
            }) { Text(if (testing) "Probe stoppen" else "Probehören (15 s)") }
        }
    }

    AetherCard(title = "Extras", icon = Icons.Rounded.FlashlightOn) {
        SettingRow("Taschenlampe blinkt beim Klingeln") {
            Switch(checked = s.flash, onCheckedChange = { v -> set { it.copy(flash = v) } })
        }
        SettingRow("Danach Wetter und Termine ansagen", "Guten-Morgen-Briefing, sobald du den Wecker ausmachst") {
            Switch(checked = s.briefing, onCheckedChange = { v -> set { it.copy(briefing = v) } })
        }
        Text(
            "Per Sprache: „Weck mich werktags um 6:30“, „Wecker am Wochenende um 9“, beim Klingeln „Computer, noch 10 Minuten“ oder „Stopp“, " +
                "„Erinner mich um 18 Uhr an Wäsche“, „Schlaftimer 30 Minuten“.",
            color = AetherColors.TextDim,
        )
    }
}
