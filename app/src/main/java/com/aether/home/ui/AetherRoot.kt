package com.aether.home.ui

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.di.AppContainer
import com.aether.home.ui.components.KeepScreenOn
import com.aether.home.ui.components.LandscapeOnly
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.LocalPowerProfile
import com.aether.home.ui.components.motion
import com.aether.home.ui.home.CommandCenterScreen
import com.aether.home.ui.onboarding.LegalTexts
import com.aether.home.ui.onboarding.OnboardingScreen
import com.aether.home.ui.screensaver.ScreensaverScreen
import com.aether.home.system.UiEvent
import com.aether.home.ui.home.HouseholdScreen
import com.aether.home.ui.home.RadioScreen
import com.aether.home.ui.home.MiniDashboard
import com.aether.home.ui.home.RingingOverlay
import com.aether.home.ui.home.SleepOverlay
import com.aether.home.ui.settings.SettingsScreen
import com.aether.home.ui.store.StoreScreen
import androidx.compose.runtime.LaunchedEffect
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.AetherTheme
import kotlinx.coroutines.launch

private enum class Screen { HOME, SETTINGS, STORE, HOUSEHOLD, RADIO }
private enum class Route { LEGAL, HOME, SETTINGS, STORE, HOUSEHOLD, RADIO }

/**
 * Wurzel der UI. Bewusst ohne Navigation-Library: drei Routen + Overlay reichen,
 * spart eine Abhängigkeit und hält die Recomposition-Kette kurz.
 */
@Composable
fun AetherRoot(container: AppContainer) {
    val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val rawProfile by container.power.profile.collectAsStateWithLifecycle()
    val isIdle by container.idle.isIdle.collectAsStateWithLifecycle()
    val inPip by container.bridge.inPip.collectAsStateWithLifecycle()
    val presence by container.presence.ui.collectAsStateWithLifecycle()
    val ringing by container.household.ringing.collectAsStateWithLifecycle()

    // Respektiert "Animationen entfernen" aus den Android-Bedienungshilfen.
    val context = LocalContext.current
    val systemAnimationsOff = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val profile = remember(rawProfile, systemAnimationsOff) {
        if (systemAnimationsOff) rawProfile.copy(animationsEnabled = false) else rawProfile
    }

    CompositionLocalProvider(LocalAppContainer provides container, LocalPowerProfile provides profile) {
        AetherTheme {
            // Im Ruhemodus darf das Display ausgehen (System-Timeout), sonst nach Energieprofil.
            KeepScreenOn((profile.keepScreenOn && !presence.sleeping) || ringing.isNotEmpty())
            if (inPip) {
                // Bild-im-Bild: nur das Mini-Dashboard (Uhr, Wetter) – die gestartete App läuft im Vordergrund.
                MiniDashboard()
            } else LandscapeOnly {
                Box(Modifier.fillMaxSize().background(AetherColors.Background)) {
                    val s = settings
                    if (s != null) {
                        var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                        var storeTarget by rememberSaveable { mutableStateOf<String?>(null) }
                        var legalOpen by rememberSaveable { mutableStateOf(false) }

                        // Ereignisse aus der App-Logik: „temporäre Ansichten schließen“ (Abwesenheit) bzw. Store öffnen.
                        LaunchedEffect(Unit) {
                            container.bridge.events.collect { e ->
                                when (e) {
                                    UiEvent.GO_HOME -> { screen = Screen.HOME; legalOpen = false }
                                    UiEvent.OPEN_STORE -> { storeTarget = null; screen = Screen.STORE }
                                }
                            }
                        }
                        val scope = rememberCoroutineScope()
                        val needsConsent = s.acceptedLegalVersion < LegalTexts.VERSION

                        val route = when {
                            needsConsent || legalOpen -> Route.LEGAL
                            screen == Screen.SETTINGS -> Route.SETTINGS
                            screen == Screen.STORE -> Route.STORE
                            screen == Screen.HOUSEHOLD -> Route.HOUSEHOLD
                            screen == Screen.RADIO -> Route.RADIO
                            else -> Route.HOME
                        }
                        AnimatedContent(
                            targetState = route,
                            transitionSpec = { fadeIn(profile.motion(350)) togetherWith fadeOut(profile.motion(250)) },
                            label = "route",
                        ) { r ->
                            when (r) {
                                Route.LEGAL -> OnboardingScreen(
                                    isRevisit = !needsConsent,
                                    onAccept = {
                                        scope.launch { container.settings.setLegalAccepted(LegalTexts.VERSION) }
                                        legalOpen = false
                                    },
                                    onClose = { legalOpen = false },
                                )
                                Route.HOME -> CommandCenterScreen(
                                    onOpenSettings = { screen = Screen.SETTINGS },
                                    onOpenLegal = { legalOpen = true },
                                    onOpenStore = { id -> storeTarget = id; screen = Screen.STORE },
                                    onOpenHousehold = { screen = Screen.HOUSEHOLD },
                                    onOpenRadio = { screen = Screen.RADIO },
                                )
                                Route.HOUSEHOLD -> HouseholdScreen(onBack = { screen = Screen.HOME })
                                Route.RADIO -> RadioScreen(onBack = { screen = Screen.HOME })
                                Route.SETTINGS -> SettingsScreen(
                                    onBack = { screen = Screen.HOME },
                                    onOpenLegal = { legalOpen = true },
                                    onOpenStore = { storeTarget = null; screen = Screen.STORE },
                                )
                                Route.STORE -> StoreScreen(
                                    initialConnectorId = storeTarget,
                                    onBack = { screen = Screen.HOME },
                                )
                            }
                        }

                        // Bildschirmschoner als Overlay: der Zustand darunter bleibt erhalten.
                        AnimatedVisibility(
                            visible = isIdle && !needsConsent && !legalOpen,
                            enter = fadeIn(profile.motion(800)),
                            exit = fadeOut(profile.motion(300)),
                        ) {
                            ScreensaverScreen()
                        }

                        // Ruhemodus (Abwesenheit oder „Gute Nacht“): Display fast schwarz, Tippen weckt.
                        AnimatedVisibility(
                            visible = presence.sleeping && !needsConsent,
                            enter = fadeIn(profile.motion(1200)),
                            exit = fadeOut(profile.motion(300)),
                        ) {
                            SleepOverlay(onWake = { container.presence.wake(); container.idle.onUserActivity() })
                        }

                        // Timer/Wecker/Erinnerung klingelt: über allem (auch über Schoner und Ruhemodus).
                        if (!needsConsent) RingingOverlay()
                    }
                }
            }
        }
    }
}
