package com.aether.home.ui

import com.aether.home.update.blocksInteraction
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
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
import com.aether.home.ui.home.MobileDestination
import com.aether.home.ui.home.MobileDevicesScreen
import com.aether.home.ui.home.MobileFastDropScreen
import com.aether.home.ui.home.MobileNavigation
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

private enum class Screen { HOME, ASSISTANT, DROP, SETTINGS, STORE, HOUSEHOLD, RADIO, CAMERA, GALLERY, LYRICS }
private enum class Route { LEGAL, HOME, ASSISTANT, DROP, SETTINGS, STORE, HOUSEHOLD, RADIO, CAMERA, GALLERY, LYRICS }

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
    val vm: com.aether.home.assistant.AssistantViewModel =
        androidx.lifecycle.viewmodel.compose.viewModel(factory = com.aether.home.assistant.AssistantViewModel.factory(container))
    val faceEnrollment by vm.faceEnrollment.collectAsStateWithLifecycle()
    val assistantStatus by vm.status.collectAsStateWithLifecycle()
    val chooserRequested by container.deviceMode.chooserRequested.collectAsStateWithLifecycle()
    val answerCard by container.proactive.card.collectAsStateWithLifecycle()
    val appUpdate by container.updater.state.collectAsStateWithLifecycle()
    val updatedLaunch by container.updater.updatedLaunch.collectAsStateWithLifecycle()
    val updatingApp = appUpdate.blocksInteraction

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
            // Stationär: immer wach (außer Ruhemodus) · Mobil: normales Handy-Verhalten · noch nicht gewählt: Energieprofil.
            val keepOn = when (settings?.deviceMode) {
                com.aether.home.core.ai.DeviceMode.STATIONARY -> true
                com.aether.home.core.ai.DeviceMode.MOBILE -> false
                null -> profile.keepScreenOn
            }
            KeepScreenOn(updatingApp || updatedLaunch || (keepOn && !presence.sleeping) || ringing.isNotEmpty())
            if (inPip) {
                // Bild-im-Bild: nur das Mini-Dashboard (Uhr, Wetter) – die gestartete App läuft im Vordergrund.
                MiniDashboard()
            } else LandscapeOnly(allowPortrait = settings?.deviceMode == com.aether.home.core.ai.DeviceMode.MOBILE) {
                Box(
                    Modifier.fillMaxSize().background(AetherColors.Background),
                ) {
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
                                    UiEvent.OPEN_CAMERA -> screen = Screen.CAMERA
                                    UiEvent.OPEN_GALLERY -> screen = Screen.GALLERY
                                    UiEvent.OPEN_LYRICS -> screen = Screen.LYRICS
                                    UiEvent.OPEN_DROP -> screen = Screen.DROP
                                }
                            }
                        }
                        val scope = rememberCoroutineScope()
                        val needsConsent = s.acceptedLegalVersion < LegalTexts.VERSION
                        val needsBetaSetup = !needsConsent && s.betaSetupVersion < com.aether.home.ui.onboarding.BetaSetupVersion
                        LaunchedEffect(s.privacyMode, s.guestMode) {
                            if (s.privacyMode || s.guestMode) vm.finishFaceEnrollment(false)
                        }

                        val mobile = s.deviceMode == com.aether.home.core.ai.DeviceMode.MOBILE
                        val route = when {
                            needsConsent || legalOpen -> Route.LEGAL
                            screen == Screen.ASSISTANT -> Route.ASSISTANT
                            screen == Screen.DROP -> Route.DROP
                            screen == Screen.SETTINGS -> Route.SETTINGS
                            screen == Screen.STORE -> Route.STORE
                            screen == Screen.HOUSEHOLD -> Route.HOUSEHOLD
                            screen == Screen.RADIO -> Route.RADIO
                            screen == Screen.CAMERA -> Route.CAMERA
                            screen == Screen.GALLERY -> Route.GALLERY
                            screen == Screen.LYRICS -> Route.LYRICS
                            else -> Route.HOME
                        }
                        Column(Modifier.fillMaxSize()) {
                            AnimatedContent(
                                targetState = route,
                                modifier = Modifier.weight(1f),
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
                                    Route.DROP -> {
                                        androidx.activity.compose.BackHandler { screen = Screen.HOME }
                                        val installedSkills by container.connectors.installed.collectAsStateWithLifecycle()
                                        val v2 = androidx.compose.runtime.remember(installedSkills, s.deviceMode) { container.dropV2Active() }
                                        if (v2) com.aether.home.ui.home.FastDropV2Screen(onBack = if (mobile) null else ({ screen = Screen.HOME }))
                                        else MobileFastDropScreen(
                                            onOpenDevices = { screen = if (mobile) Screen.HOME else Screen.SETTINGS },
                                            onBack = if (mobile) null else ({ screen = Screen.HOME }),
                                        )
                                    }
                                    Route.HOME, Route.ASSISTANT -> if (r == Route.HOME && mobile) MobileDevicesScreen() else CommandCenterScreen(
                                        onOpenSettings = { screen = Screen.SETTINGS },
                                        onOpenLegal = { legalOpen = true },
                                        onOpenStore = { id -> storeTarget = id; screen = Screen.STORE },
                                        onOpenHousehold = { screen = Screen.HOUSEHOLD },
                                        onOpenRadio = { screen = Screen.RADIO },
                                        onOpenFastDrop = { screen = Screen.DROP },
                                    )
                                    Route.HOUSEHOLD -> HouseholdScreen(onBack = { screen = Screen.HOME })
                                    Route.RADIO -> RadioScreen(onBack = { screen = Screen.HOME })
                                    Route.CAMERA -> {
                                        val ctx = androidx.compose.ui.platform.LocalContext.current
                                        val snap = androidx.compose.runtime.remember { com.aether.home.media.CameraSnapshot(ctx.applicationContext) }
                                        com.aether.home.ui.home.AetherCameraScreen(
                                            onBack = { screen = Screen.HOME },
                                            onOpenGallery = { screen = Screen.GALLERY },
                                            saveToGallery = { snap.saveToGallery(it) },
                                        )
                                    }
                                    Route.GALLERY -> com.aether.home.ui.home.GalleryScreen(onBack = { screen = Screen.HOME })
                                    Route.LYRICS -> com.aether.home.ui.home.LyricsScreen(onBack = { screen = Screen.HOME })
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
                            if (mobile && !needsConsent && !legalOpen) {
                                val selected = when (screen) {
                                    Screen.HOME -> MobileDestination.DEVICES
                                    Screen.DROP -> MobileDestination.DROP
                                    Screen.GALLERY -> MobileDestination.PHOTOS
                                    Screen.SETTINGS, Screen.STORE -> MobileDestination.SETTINGS
                                    else -> MobileDestination.ASSISTANT
                                }
                                MobileNavigation(selected) { destination ->
                                    screen = when (destination) {
                                        MobileDestination.DEVICES -> Screen.HOME
                                        MobileDestination.ASSISTANT -> Screen.ASSISTANT
                                        MobileDestination.DROP -> Screen.DROP
                                        MobileDestination.PHOTOS -> Screen.GALLERY
                                        MobileDestination.SETTINGS -> Screen.SETTINGS
                                    }
                                }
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

                        // Antwort-Karte (Wetter, Timer, Liste, ÖPNV …) – groß, oben rechts, blendet sich selbst aus.
                        AnimatedVisibility(
                            visible = answerCard != null && !presence.sleeping && !needsConsent,
                            enter = fadeIn(profile.motion(250)),
                            exit = fadeOut(profile.motion(250)),
                            modifier = if (answerCard?.kind == com.aether.home.core.cards.CardKind.IMAGE) Modifier.align(androidx.compose.ui.Alignment.Center).padding(24.dp)
                            else Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(top = 72.dp, end = 24.dp),
                        ) {
                            answerCard?.let { card ->
                                com.aether.home.ui.home.AnswerCardView(card, onDismiss = { container.proactive.dismissCard() }, onAction = { vm.onCardAction(it) })
                            }
                        }

                        // 0.9: Fokus-Countdown, Gastprofil, Gäste-WLAN-QR, Entsperren per Displaysperre.
                        if (!needsConsent) {
                            com.aether.home.ui.home.FocusBadge(container, onStop = { vm.toggleFocus() }, modifier = Modifier.align(androidx.compose.ui.Alignment.TopEnd))
                            if (s.guestMode) com.aether.home.ui.home.GuestBadge(onTap = { vm.setGuestMode(false) }, modifier = Modifier.align(androidx.compose.ui.Alignment.TopStart))
                            val wifiQr by vm.wifiQr.collectAsStateWithLifecycle()
                            if (wifiQr && s.guestWifiSsid.isNotBlank()) com.aether.home.ui.home.GuestWifiDialog(s.guestWifiSsid, s.guestWifiPassword, s.guestWifiHidden, onDismiss = { vm.dismissGuestWifi() })
                            com.aether.home.ui.home.ProfileGate(vm)
                        }

                        // Privatsphäre-Modus: deutlich rot markiert, auf jedem Bildschirm.
                        if (s.privacyMode && !needsConsent) com.aether.home.ui.home.PrivacyIndicator(onDisable = { vm.setPrivacy(false) })

                        // Status-Lichtbalken (Zuhören · Denken · Sprechen) – auf jedem Bildschirm sichtbar.
                        val showingUpdate = !needsConsent && com.aether.home.ui.home.UpdatePresentation(container, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
                        if (!showingUpdate) com.aether.home.ui.home.AssistantLightBar(assistantStatus, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))

                        // Betriebsmodus: beim ersten Start fragen, später über das Menü.
                        if (!needsConsent && !needsBetaSetup && (s.deviceMode == null || chooserRequested)) {
                            val hw = remember { com.aether.home.ai.Hardware.info(context) }
                            val cameraLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                                androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
                            ) { granted -> if (granted) container.appScope.launch { container.deviceMode.enablePresence() } }
                            com.aether.home.ui.home.DeviceModeChooser(
                                suggested = container.deviceMode.suggestedMode(),
                                current = s.deviceMode,
                                ramText = "Erkannt: %.1f GB Arbeitsspeicher, %d CPU-Kerne".format(hw.ramGb, hw.cpuCores),
                                onChoose = { mode ->
                                    container.deviceMode.chooserRequested.value = false
                                    container.appScope.launch { container.deviceMode.apply(mode) }
                                    if (mode == com.aether.home.core.ai.DeviceMode.STATIONARY && !container.presence.hasCameraPermission()) {
                                        cameraLauncher.launch(android.Manifest.permission.CAMERA)
                                    }
                                },
                                onDismiss = if (s.deviceMode != null) ({ container.deviceMode.chooserRequested.value = false }) else null,
                            )
                        }

                        // Einmaliger Assistent für Systemfreigaben (Device Admin, Overlay, Akku …) nach der Moduswahl.
                        if (!needsConsent && !needsBetaSetup && s.deviceMode != null && !chooserRequested && !s.systemWizardDone) {
                            com.aether.home.ui.settings.SystemWizardDialog(onDone = { container.appScope.launch { container.settings.setSystemWizardDone(true) } })
                        }

                        if (needsBetaSetup && !updatingApp && !updatedLaunch) {
                            com.aether.home.ui.onboarding.BetaSetupDialog(container, s)
                        } else if (!needsConsent && !updatingApp && !updatedLaunch && !s.privacyMode && !s.guestMode) {
                            faceEnrollment?.let { name ->
                                com.aether.home.ui.onboarding.FaceEnrollmentDialog(container, name) { saved ->
                                    vm.finishFaceEnrollment(saved)
                                }
                            }
                        }
                        // Timer/Wecker/Erinnerung klingelt: über allem (auch über Schoner und Ruhemodus).
                        if (!needsConsent) RingingOverlay()

                        // Tap & Connect: ein anderes Gerät möchte sich verbinden.
                        val pair by container.link.pairPrompt.collectAsStateWithLifecycle()
                        pair?.takeUnless { updatingApp || updatedLaunch }?.let { p ->
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { container.link.answerPair(false) },
                                title = { androidx.compose.material3.Text("„${p.name}“ möchte sich verbinden") },
                                text = {
                                    androidx.compose.material3.Text(
                                        "Steht auf dem anderen Gerät dieselbe Zahl?\n\n${p.pin}\n\nDann kann es Fotos und Dateien schicken und dieses Gerät fernsteuern (Musik, Wecker, Liste).",
                                    )
                                },
                                confirmButton = { androidx.compose.material3.Button(onClick = { container.link.answerPair(true) }) { androidx.compose.material3.Text("Erlauben") } },
                                dismissButton = { androidx.compose.material3.TextButton(onClick = { container.link.answerPair(false) }) { androidx.compose.material3.Text("Ablehnen") } },
                            )
                        }
                    }
                    if (updatingApp) com.aether.home.ui.home.AetherUpgradeDialog(appUpdate)
                    else if (updatedLaunch) com.aether.home.ui.home.UpdatedLaunchDialog(
                        container = container,
                        settingsLoaded = settings != null,
                        animationsEnabled = profile.animationsEnabled,
                        onFinished = container.updater::finishUpdatedLaunch,
                    )
                }
            }
        }
    }
}
