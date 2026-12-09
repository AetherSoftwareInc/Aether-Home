package com.aether.home.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aether.home.core.power.PowerMode
import com.aether.home.core.power.PowerProfile
import com.aether.home.core.power.PowerProfiles
import com.aether.home.di.AppContainer
import com.aether.home.ui.theme.AetherColors
import kotlinx.coroutines.delay
import java.time.LocalDateTime

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer nicht bereitgestellt") }

/** Aktives Energieprofil – jede Animation/jeder Ticker richtet sich danach. */
val LocalPowerProfile = staticCompositionLocalOf { PowerProfiles.of(PowerMode.BALANCED) }

/**
 * Animations-Spezifikation abhängig vom Energiemodus:
 * ECO (oder systemweit deaktivierte Animationen) => sofortiger Wechsel ohne Zwischenframes.
 */
fun <T> PowerProfile.motion(durationMs: Int, delayMs: Int = 0): FiniteAnimationSpec<T> =
    if (!animationsEnabled) {
        snap()
    } else {
        tween(durationMillis = (durationMs * animationScale).toInt(), delayMillis = (delayMs * animationScale).toInt())
    }

/**
 * LANDSCAPE-LOCK Ebene 3: Falls das System die Sperre doch übergeht (Split-Screen, Freeform-Fenster,
 * Android-16-Großbildschirm-Regeln), wird statt eines kaputten Hochformat-Layouts ein Hinweis gezeigt.
 */
@Composable
fun LandscapeOnly(content: @Composable () -> Unit) {
    val config = LocalConfiguration.current
    if (config.screenWidthDp >= config.screenHeightDp) {
        content()
    } else {
        Box(Modifier.fillMaxSize().background(AetherColors.Background), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                Text("⟲", fontSize = 64.sp, color = AetherColors.Accent)
                Text(
                    "Aether Home ist für das Querformat gebaut.",
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                )
                Text(
                    "Bitte das Gerät quer halten oder den geteilten Bildschirm verlassen.",
                    color = AetherColors.TextDim,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * Zeit-Ticker, der exakt auf die nächste Sekunde/Minute wartet. Nur das Composable, das ihn
 * nutzt, wird neu gezeichnet – nicht der ganze Screen.
 */
@Composable
fun rememberNow(showSeconds: Boolean): State<LocalDateTime> = produceState(LocalDateTime.now(), showSeconds) {
    while (true) {
        val period = if (showSeconds) 1_000L else 60_000L
        delay(period - System.currentTimeMillis() % period + 5)
        value = LocalDateTime.now()
    }
}

@Composable
fun Tile(
    modifier: Modifier = Modifier,
    title: String,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = AetherColors.Accent, letterSpacing = 2.sp)
        content()
    }
}

/** Kennzeichnet sichtbar, wo externe Dienste/Modelle angebunden werden müssen. */
@Composable
fun PlaceholderNote(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AetherColors.Warn.copy(alpha = 0.10f))
            .padding(12.dp),
    ) {
        Text("🧩", fontSize = 16.sp)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = AetherColors.Warn)
    }
}

fun Color.shiftHue(degrees: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    hsv[0] = ((hsv[0] + degrees) % 360f + 360f) % 360f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

fun Context.findActivity(): Activity? {
    var ctx: Context = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
