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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedAtMs: Long) : UpdateState
    data class Available(val manifest: ReleaseManifest, val url: String, val notes: String) : UpdateState
    data class Downloading(val manifest: ReleaseManifest, val progress: Float) : UpdateState
    data class ReadyToInstall(val manifest: ReleaseManifest, val file: File) : UpdateState
    data object Installing : UpdateState
    /** Android verlangt die Freigabe „Unbekannte Apps installieren“ für Aether. */
    data class NeedsInstallPermission(val manifest: ReleaseManifest, val file: File) : UpdateState
    data class Error(val message: String) : UpdateState
}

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
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val dir = File(context.cacheDir, "updates")

    val installedVersion: String get() = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    suspend fun check(): UpdateState {
        if (!connectivity.currentlyOnline()) return UpdateState.Error("Offline – Update-Prüfung später").also { _state.value = it }
        _state.value = UpdateState.Checking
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
        scope.launch {
            dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, "aether-${s.manifest.versionCode}.apk")
            _state.value = UpdateState.Downloading(s.manifest, 0f)
            when (val r = http.download(s.url, target) { p -> _state.value = UpdateState.Downloading(s.manifest, p) }) {
                is NetResult.Err -> _state.value = UpdateState.Error("Download fehlgeschlagen: ${r.error.userMessage()}")
                is NetResult.Ok -> {
                    val sha = withContext(Dispatchers.IO) { sha256(target) }
                    _state.value = if (sha.equals(s.manifest.sha256, ignoreCase = true)) {
                        UpdateState.ReadyToInstall(s.manifest, target)
                    } else {
                        target.delete()
                        UpdateState.Error("Prüfsumme falsch – Update verworfen")
                    }
                }
            }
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
        _state.value = UpdateState.Installing
        scope.launch(Dispatchers.IO) {
            try {
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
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
                _state.value = UpdateState.Error("Installation fehlgeschlagen: ${e.message}")
            }
        }
    }

    internal fun onInstallResult(status: Int, message: String?) {
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.Idle
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Error("Installation abgebrochen")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                UpdateState.Error("Update passt nicht zur installierten App (anderer Signaturschlüssel?). Einmalig manuell installieren.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Error("Zu wenig Speicherplatz")
            else -> UpdateState.Error("Installation fehlgeschlagen${message?.let { ": $it" } ?: ""}")
        }
    }

    /** Hintergrund-Prüfung gemäß Einstellung: höchstens alle 12 Stunden. */
    fun startAutoCheck() = scope.launch {
        delay(30_000)
        while (true) {
            val s = settings.current()
            val due = System.currentTimeMillis() - s.lastAppUpdateCheckMs > 12 * 60 * 60_000L
            if (s.appUpdateMode != UpdateMode.OFF && due && connectivity.currentlyOnline() && _state.value !is UpdateState.Downloading) {
                val r = check()
                val wifi = !connectivity.isMetered()
                if (r is UpdateState.Available && (s.appUpdateMode == UpdateMode.DOWNLOAD_ANY || s.appUpdateMode == UpdateMode.DOWNLOAD_WIFI && wifi)) download()
            }
            delay(60 * 60_000L)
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
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT)
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { runCatching { context.startActivity(it) } }
            return
        }
        val app = context.applicationContext as? AetherApp ?: return
        app.container.updater.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
