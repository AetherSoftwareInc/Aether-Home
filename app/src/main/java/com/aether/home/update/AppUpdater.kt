package com.aether.home.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.aether.home.AetherApp
import com.aether.home.BuildConfig
import com.aether.home.core.settings.UpdateMode
import com.aether.home.core.update.ReleaseManifest
import com.aether.home.core.update.UpdateCheck
import com.aether.home.core.update.UpdateLogic
import com.aether.home.data.SettingsRepository
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedAtMs: Long) : UpdateState
    data class Available(val manifest: ReleaseManifest, val url: String, val notes: String) : UpdateState
    data class Downloading(val manifest: ReleaseManifest, val progress: Float, val phase: String = "Wird heruntergeladen", val secondsLeft: Long? = null) : UpdateState
    data class ReadyToInstall(val manifest: ReleaseManifest, val file: File) : UpdateState
    data class Installing(val manifest: ReleaseManifest) : UpdateState
    data object Finished : UpdateState
    /** Android verlangt die Freigabe „Unbekannte Apps installieren“ für Aether. */
    data class NeedsInstallPermission(val manifest: ReleaseManifest, val file: File) : UpdateState
    data class Error(val message: String) : UpdateState
}

val UpdateState.blocksInteraction: Boolean
    get() = this is UpdateState.Installing // Beim Herunterladen bleibt das Gerät nutzbar

/**
 * AUTO-UPDATE der Haupt-App über GitHub Releases.
 *  1. Versionscheck: api.github.com/repos/<repo>/releases/latest + Asset „update.json“
 *  2. Download der APK (nur HTTPS, SHA-256 aus update.json wird geprüft)
 *  3. Installation über PackageInstaller – Android zeigt immer einen Bestätigungsdialog.
 * Einstellungen bleiben erhalten, solange die neue APK mit demselben Schlüssel signiert ist.
 */
class AppUpdater(
    private val context: Context,
    private val http: HttpClient,
    private val connectivity: ConnectivityMonitor,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val announceInstall: suspend () -> Unit,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _downloadOffer = MutableStateFlow<Int?>(null)
    val downloadOffer: StateFlow<Int?> = _downloadOffer.asStateFlow()

    private val dir = File(context.cacheDir, "updates")

    private val launchPreferences = context.getSharedPreferences("app_update_launch", Context.MODE_PRIVATE)
    private val _updatedLaunch = MutableStateFlow(needsUpdatedLaunch())
    val updatedLaunch: StateFlow<Boolean> = _updatedLaunch.asStateFlow()
    val interactionBlocked: Boolean get() = state.value.blocksInteraction || updatedLaunch.value

    private fun needsUpdatedLaunch(): Boolean {
        val installed = BuildConfig.VERSION_CODE
        val shown = launchPreferences.getInt("version", 0)
        if (shown != 0) return installed > shown
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (info.lastUpdateTime > info.firstInstallTime) return true
        launchPreferences.edit().putInt("version", installed).apply()
        return false
    }

    fun finishUpdatedLaunch() {
        launchPreferences.edit().putInt("version", BuildConfig.VERSION_CODE).apply()
        _updatedLaunch.value = false
    }

    val installedVersion: String get() = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    suspend fun check(): UpdateState {
        val previous = _state.value
        if (previous.blocksInteraction || previous is UpdateState.Downloading || previous is UpdateState.Checking ||
            previous is UpdateState.ReadyToInstall || previous is UpdateState.NeedsInstallPermission ||
            !_state.compareAndSet(previous, UpdateState.Checking)) return _state.value
        if (!connectivity.currentlyOnline()) return UpdateState.Error("Offline – Update-Prüfung später").also { _state.value = it }
        val api = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest"
        val result = when (val r = http.getText(api, timeoutMs = 10_000, headers = mapOf("Accept" to "application/vnd.github+json"))) {
            is NetResult.Err -> UpdateState.Error(if (r.detail?.contains("404") == true) "Noch keine Veröffentlichung vorhanden" else "Update-Server: ${r.error.userMessage()}")
            is NetResult.Ok -> try {
                val release = UpdateLogic.parseRelease(r.value)
                val manifestUrl = UpdateLogic.manifestUrl(release) ?: throw IllegalStateException("Release ohne update.json")
                when (val m = http.getText(manifestUrl, timeoutMs = 10_000)) {
                    is NetResult.Err -> UpdateState.Error("update.json nicht ladbar: ${m.error.userMessage()}")
                    is NetResult.Ok -> when (val e = UpdateLogic.evaluate(BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT, release, UpdateLogic.parseManifest(m.value))) {
                        UpdateCheck.UpToDate -> UpdateState.UpToDate(System.currentTimeMillis())
                        is UpdateCheck.Available -> UpdateState.Available(e.manifest, e.apkUrl, e.manifest.notes.joinToString("\n").ifBlank { release.body.orEmpty().take(600) })
                        is UpdateCheck.Incompatible -> UpdateState.Error(e.reason)
                        is UpdateCheck.Failed -> UpdateState.Error(e.reason)
                    }
                }
            } catch (e: Exception) {
                UpdateState.Error("Update-Info unlesbar: ${e.message}")
            }
        }
        settings.markAppUpdateCheck(System.currentTimeMillis())
        _state.value = result
        return result
    }

    fun download() {
        val s = _state.value as? UpdateState.Available ?: return
        if (!_state.compareAndSet(s, UpdateState.Downloading(s.manifest, 0f))) return
        _downloadOffer.value = null
        scope.launch(Dispatchers.IO) {
            val network = context.getSystemService(android.net.ConnectivityManager::class.java)
            val speed = network.getNetworkCapabilities(network.activeNetwork)?.linkDownstreamBandwidthKbps ?: 0
            val duration = when {
                speed >= 30_000 -> 120_000L
                speed >= 10_000 -> 180_000L
                else -> 300_000L
            }
            val started = android.os.SystemClock.elapsedRealtime()
            val actual = MutableStateFlow(0f)
            val phase = MutableStateFlow("Wird heruntergeladen")
            val animation = launch {
                while (true) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - started
                    val fraction = (elapsed.toFloat() / duration).coerceIn(0f, 1f)
                    val progress = if (elapsed < duration) minOf(fraction, actual.value) else actual.value
                    val left = (duration - elapsed).coerceAtLeast(0)
                    _state.value = UpdateState.Downloading(s.manifest, progress.coerceIn(0f, 0.99f), phase.value,
                        if (left > 0) (left + 999) / 1000 else null)
                    delay(200)
                }
            }
            val result = try {
                dir.mkdirs()
                val target = File(dir, "aether-${s.manifest.versionCode}.apk")
                when (val response = http.download(s.url, target) { actual.value = it.coerceIn(0f, 0.94f) }) {
                    is NetResult.Err -> UpdateState.Error("Download fehlgeschlagen: ${response.error.userMessage()}")
                    is NetResult.Ok -> {
                        phase.value = "Wird geprüft"
                        actual.value = 0.96f
                        if (!sha256(target).equals(s.manifest.sha256, ignoreCase = true)) {
                            target.delete()
                            UpdateState.Error("Prüfsumme falsch – Update verworfen")
                        } else {
                            actual.value = 0.99f
                            phase.value = "Geprüft · Installation wird vorbereitet"
                            delay((duration - (android.os.SystemClock.elapsedRealtime() - started)).coerceAtLeast(0))
                            UpdateState.ReadyToInstall(s.manifest, target)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                UpdateState.Error("Update konnte nicht vorbereitet werden.")
            } finally {
                animation.cancel()
                animation.join()
            }
            _state.value = result
        }
    }

    fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun install() {
        val s = _state.value
        val (manifest, file) = when (s) {
            is UpdateState.ReadyToInstall -> s.manifest to s.file
            is UpdateState.NeedsInstallPermission -> s.manifest to s.file
            else -> return
        }
        if (!canInstallPackages()) {
            _state.value = UpdateState.NeedsInstallPermission(manifest, file)
            return
        }
        if (!_state.compareAndSet(s, UpdateState.Installing(manifest))) return
        scope.launch(Dispatchers.IO) {
            var sessionId: Int? = null
            val installer = context.packageManager.packageInstaller
            try {
                announceInstall()
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
                val id = installer.createSession(params).also { sessionId = it }
                installer.openSession(id).use { session ->
                    session.openWrite("aether.apk", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                    val pi = PendingIntent.getBroadcast(context, id, Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName), flags)
                    session.commit(pi.intentSender)
                }
            } catch (e: Exception) {
                sessionId?.let { runCatching { installer.abandonSession(it) } }
                _state.value = UpdateState.Error("Installation fehlgeschlagen: ${e.message}")
            }
        }
    }

    internal fun onInstallResult(status: Int, message: String?) {
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.Finished
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Error("Installation abgebrochen")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                UpdateState.Error("Update passt nicht zur installierten App (anderer Signaturschlüssel?). Einmalig manuell installieren.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Error("Zu wenig Speicherplatz")
            else -> UpdateState.Error("Installation fehlgeschlagen${message?.let { ": $it" } ?: ""}")
        }
        if (status == PackageInstaller.STATUS_SUCCESS) scope.launch {
            delay(8_000)
            _state.compareAndSet(UpdateState.Finished, UpdateState.Idle)
        }
    }

    /**
     * Sprachbefehl „installiere das Update“ (optional mit vorheriger Prüfung): lädt bei Bedarf herunter,
     * prüft SHA-256 wie gewohnt und führt bei vorhandener Freigabe zur Android-Bestätigung (die bleibt per Tipp).
     * Gibt eine kurze Antwort für die Sprachausgabe zurück.
     */
    suspend fun installFromVoice(checkFirst: Boolean): String {
        if (checkFirst || _state.value is UpdateState.Idle || _state.value is UpdateState.UpToDate ||
            _state.value is UpdateState.Error || _state.value == UpdateState.Finished) {
            when (val r = check()) {
                is UpdateState.UpToDate, UpdateState.Finished -> return "Aether ist auf dem neuesten Stand. Es gibt nichts zu installieren."
                is UpdateState.Error -> return r.message
                else -> Unit
            }
        }
        if (_state.value is UpdateState.Available) download()
        val ready = _state.first {
            it is UpdateState.ReadyToInstall || it is UpdateState.NeedsInstallPermission || it is UpdateState.Error ||
                it is UpdateState.Installing || it is UpdateState.Idle || it is UpdateState.UpToDate
        }
        if (ready is UpdateState.Error) return ready.message
        if (ready is UpdateState.Installing) return "Die Installation läuft bereits. Bitte bestätige sie auf dem Bildschirm."
        if (ready !is UpdateState.ReadyToInstall && ready !is UpdateState.NeedsInstallPermission) return "Gerade ist kein Update zum Installieren da."
        if (!canInstallPackages()) {
            install() // setzt NeedsInstallPermission, damit die Update-Ansicht den Freigabe-Knopf zeigt
            return "Das Update ist geladen und geprüft. Erlaube Aether einmalig unter Einstellungen, Apps, Aether, Unbekannte Apps installieren. Sag danach noch mal: installiere das Update."
        }
        install()
        return "Das Update ist geprüft. Bitte bestätige die Installation auf dem Bildschirm."
    }

    fun answerDownloadOffer(version: Int, accepted: Boolean): Boolean {
        val available = _state.value as? UpdateState.Available ?: return false
        if (available.manifest.versionCode != version || !_downloadOffer.compareAndSet(version, null)) return false
        if (accepted) download()
        else launchPreferences.edit().putInt("declined_download", version).apply()
        return true
    }

    /** Die Hintergrundprüfung lädt höchstens herunter. Installieren bleibt eine separate Aktion. */
    fun startAutoCheck(presence: () -> Pair<Boolean, Boolean>) = scope.launch {
        delay(30_000)
        while (true) {
            val mode = settings.current().appUpdateMode
            val previous = _state.value
            if (mode == UpdateMode.OFF) {
                _downloadOffer.value = null
            } else if (connectivity.currentlyOnline()) {
                val update = if (previous is UpdateState.Available) previous else check() as? UpdateState.Available
                if (update != null) {
                    val version = update.manifest.versionCode
                    val (present, sleeping) = presence()
                    val declined = launchPreferences.getInt("declined_download", 0) == version
                    if (!declined && sleeping && !present &&
                        (mode == UpdateMode.DOWNLOAD_ANY || !connectivity.isMetered())
                    ) {
                        download()
                    } else {
                        _downloadOffer.value = version.takeIf { present && !sleeping && !declined }
                    }
                }
            }
            delay(120_000L)
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Empfängt das Ergebnis von PackageInstaller (inkl. „Nutzer muss bestätigen“). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val app = context.applicationContext as? AetherApp ?: return
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT)
            if (confirm == null || runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) {
                app.container.updater.onInstallResult(PackageInstaller.STATUS_FAILURE, "Android-Bestätigung konnte nicht geöffnet werden")
            }
            return
        }
        app.container.updater.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
