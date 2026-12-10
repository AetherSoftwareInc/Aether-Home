package com.aether.home.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.data.content.WeatherCodes
import com.aether.home.ui.components.AetherIcons
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.rememberNow
import com.aether.home.ui.theme.AetherColors
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Mini-Dashboard im Bild-im-Bild-Fenster: groß lesbar, ohne Bedienelemente (PiP ist nicht interaktiv). */
@Composable
fun MiniDashboard() {
    val c = LocalAppContainer.current
    val weather by c.weather.state.collectAsStateWithLifecycle()
    val now by rememberNow(showSeconds = false)
    Box(Modifier.fillMaxSize().background(AetherColors.Background).padding(10.dp), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(now.format(DateTimeFormatter.ofPattern("HH:mm")), style = MaterialTheme.typography.headlineMedium.copy(fontSize = 34.sp))
                Text(now.format(DateTimeFormatter.ofPattern("EE d. MMM", Locale.GERMAN)), style = MaterialTheme.typography.labelMedium, color = AetherColors.TextDim)
            }
            weather.data?.let { w ->
                Spacer(Modifier.width(14.dp))
                val look = WeatherCodes.describe(w.code)
                Icon(AetherIcons.weather(look.kind), contentDescription = look.text, tint = AetherColors.Accent, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(6.dp))
                Text("${w.temperatureC.roundToInt()}°", style = MaterialTheme.typography.headlineSmall)
            }
        }
    }
}

/** Ruhemodus: fast schwarzes Display mit gedimmter Uhr. Tippen beendet ihn. */
@Composable
fun SleepOverlay(onWake: () -> Unit) {
    val now by rememberNow(showSeconds = false)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onWake),
        contentAlignment = Alignment.Center,
    ) {
        // OLED-Schutz: Uhr wandert jede Minute ein Stück, damit nichts einbrennt.
        val shift = now.minute % 8
        Column(
            Modifier.offset(x = ((shift % 4) * 24 - 36).dp, y = ((shift / 4) * 40 - 20).dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(now.format(DateTimeFormatter.ofPattern("HH:mm")), style = MaterialTheme.typography.displayMedium, color = AetherColors.TextFaint.copy(alpha = 0.55f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bedtime, null, tint = AetherColors.TextFaint.copy(alpha = 0.5f), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Ruhemodus · Tippen zum Aufwecken", style = MaterialTheme.typography.labelMedium, color = AetherColors.TextFaint.copy(alpha = 0.5f))
            }
        }
    }
}
