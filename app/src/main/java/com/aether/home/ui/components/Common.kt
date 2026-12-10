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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.aether.home.ui.theme.Spacing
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
fun LandscapeOnly(allowPortrait: Boolean = false, content: @Composable () -> Unit) {
    val config = LocalConfiguration.current
    if (allowPortrait || config.screenWidthDp >= config.screenHeightDp) {
        content()
    } else {
        Box(Modifier.fillMaxSize().background(AetherColors.Background), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                Icon(Icons.Rounded.ScreenRotation, contentDescription = null, tint = AetherColors.Accent, modifier = Modifier.size(64.dp))
                Spacer(Modifier.height(Spacing.l))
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

/**
 * Basis-Karte des Designs: eine Flächen-Ebene, feiner Rand, einheitlicher Innenabstand.
 * Optional mit Kopfzeile (Icon + Titel + Aktion rechts).
 */
@Composable
fun AetherCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    highlighted: Boolean = false,
    contentPadding: androidx.compose.ui.unit.Dp = Spacing.l,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(if (highlighted) AetherColors.SurfaceHigh else AetherColors.Surface)
            .border(1.dp, if (highlighted) AetherColors.Accent.copy(alpha = 0.45f) else AetherColors.Outline.copy(alpha = 0.6f), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        if (title != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, tint = AetherColors.Accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.s))
                }
                Text(
                    title, style = MaterialTheme.typography.labelLarge, color = AetherColors.TextDim,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                trailing?.invoke(this)
            }
        }
        content()
    }
}

/** Kompatibilität: ältere Kacheln nutzen weiter [Tile]. */
@Composable
fun Tile(
    modifier: Modifier = Modifier,
    title: String,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = AetherCard(modifier, title = title, icon = icon, onClick = onClick, content = content)

/** Icon in getönter, abgerundeter Fläche – für Konnektoren, Einstellungsgruppen, Aktionen. */
@Composable
fun IconBadge(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = AetherColors.Accent, size: androidx.compose.ui.unit.Dp = 40.dp) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.55f))
    }
}

/** Kleine Statusanzeige (Pill) mit Icon. */
@Composable
fun StatusPill(text: String, icon: ImageVector? = null, color: Color = AetherColors.TextDim, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(AetherColors.Surface)
            .border(1.dp, AetherColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(50))
            .padding(horizontal = Spacing.m, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
    }
}

/** Kleines farbiges Abzeichen („Neu“, „Update“, „Installiert“). */
@Composable
fun Badge(text: String, color: Color = AetherColors.Accent) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

/**
 * Stufenwahl als Segment-Leiste (z. B. Einfach · Standard · Erweitert · Experte).
 * Darunter erklärt ein Satz die gewählte Stufe – so sind die Abstufungen verständlich.
 */
@Composable
fun <T> LevelSelector(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    description: ((T) -> String)? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(AetherColors.Background)
                .border(1.dp, AetherColors.Outline.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                .padding(4.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { o ->
                val active = o == selected
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) AetherColors.AccentDim else Color.Transparent)
                        .clickable { onSelect(o) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(o),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) AetherColors.Text else AetherColors.TextDim,
                        maxLines = 1,
                    )
                }
            }
        }
        description?.let { Text(it(selected), style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim) }
    }
}

/** Einstellungszeile mit Schalter. */
@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, subtitle: String? = null, icon: ImageVector? = null, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            IconBadge(icon, size = 34.dp)
            Spacer(Modifier.width(Spacing.m))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (enabled) AetherColors.Text else AetherColors.TextFaint)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim) }
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/** Überschrift einer Einstellungsgruppe. */
@Composable
fun SectionHeader(title: String, subtitle: String? = null, icon: ImageVector? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = Spacing.s, bottom = Spacing.xs)) {
        if (icon != null) {
            IconBadge(icon, size = 36.dp)
            Spacer(Modifier.width(Spacing.m))
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleLarge)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim) }
        }
    }
}

/** Kennzeichnet sichtbar, wo externe Dienste/Modelle angebunden werden müssen. */
@Composable
fun PlaceholderNote(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AetherColors.Warn.copy(alpha = 0.08f))
            .border(1.dp, AetherColors.Warn.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
            .padding(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Extension, contentDescription = "Platzhalter", tint = AetherColors.Warn, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = AetherColors.Warn)
    }
}

/** Hinweiszeile mit Icon (Info/Warnung/Erfolg). */
@Composable
fun NoteRow(text: String, icon: ImageVector, color: Color = AetherColors.TextDim, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp).padding(top = 2.dp))
        Spacer(Modifier.width(Spacing.s))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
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
