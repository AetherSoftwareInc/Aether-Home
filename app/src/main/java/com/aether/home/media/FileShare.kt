package com.aether.home.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.aether.home.core.messaging.FileKind
import com.aether.home.core.messaging.FileRequests
import com.aether.home.core.sync.LinkProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Eine zum Teilen bereite Datei (content://-URI über den FileProvider oder vom System). */
data class SharedFile(val uri: Uri, val name: String, val mime: String, val size: Long)

/**
 * Dateien für WhatsApp/Messenger/Aether Fast Drop bereitstellen.
 *  - Auswahl über den System-Dateiauswähler ([FilePickerActivity]) – keine Speicher-Berechtigung nötig.
 *  - „das letzte Foto“: MediaStore (Bilder-Berechtigung).
 *  - Aether Fast Drop-Eingang: filesDir/drop/ (App-privat).
 * Geteilt wird immer über content://-URIs mit befristeter Leseberechtigung (FLAG_GRANT_READ_URI_PERMISSION).
 */
class FileShare(private val context: Context) {

    val authority = "${context.packageName}.files"

    private val shareDir get() = File(context.cacheDir, "share").apply { mkdirs() }

    @Volatile private var recent: Pair<File, Long>? = null

    /** Merkt sich das zuletzt von Aether erzeugte/gezeigte Bild („Schick das Bild an …“, „Analysiere das Bild“). */
    fun setRecentImage(file: File) { recent = file to System.currentTimeMillis() }

    /** Zuletzt erzeugtes/gezeigtes Bild, sofern noch vorhanden und nicht älter als [maxAgeMs]. */
    fun recentImage(maxAgeMs: Long = 60 * 60_000L): File? =
        recent?.takeIf { (f, t) -> f.exists() && System.currentTimeMillis() - t <= maxAgeMs }?.first

    /** Öffnet die Dateiauswahl (auch aus dem Hintergrund-Dashboard) und wartet höchstens 3 Minuten. */
    suspend fun pick(kind: FileKind): SharedFile? {
        val deferred = CompletableDeferred<Uri?>()
        FilePickerActivity.pending = deferred
        val intent = Intent(context, FilePickerActivity::class.java)
            .putExtra(FilePickerActivity.EXTRA_MIME, kind.mimeTypes.toTypedArray())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { return null }
        val uri = withTimeoutOrNull(180_000) { deferred.await() } ?: return null
        return describe(uri)
    }

    fun describe(uri: Uri): SharedFile? = runCatching {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "datei"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: FileRequests.mimeForName(name)
        SharedFile(uri, LinkProtocol.safeFileName(name), mime, size)
    }.getOrNull()

    fun hasImagePermission(): Boolean {
        val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    }

    /** Neuestes Foto der Galerie. */
    suspend fun latestImage(): SharedFile? = withContext(Dispatchers.IO) {
        if (!hasImagePermission()) return@withContext null
        val cols = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.SIZE)
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, null, null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                SharedFile(uri, c.getString(1) ?: "foto.jpg", c.getString(2) ?: "image/jpeg", c.getLong(3))
            }
        }.getOrNull()
    }

    /** Datei aus dem App-privaten Speicher teilbar machen. */
    fun fromPrivateFile(file: File, mime: String = FileRequests.mimeForName(file.name)): SharedFile =
        SharedFile(FileProvider.getUriForFile(context, authority, file), file.name, mime, file.length())

    /** Bitmap (z. B. „Mach ein Foto und schick es …“) als JPEG in den Teilen-Ordner. */
    suspend fun fromBitmap(bmp: android.graphics.Bitmap, name: String = "aether_foto.jpg"): SharedFile? = withContext(Dispatchers.IO) {
        cleanup()
        val f = File(shareDir, LinkProtocol.safeFileName(name))
        runCatching { f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) } }.getOrNull() ?: return@withContext null
        fromPrivateFile(f, "image/jpeg")
    }

    /** Alte Teilen-Kopien löschen (älter als 1 Tag) – hält den Cache klein. */
    fun cleanup() {
        val limit = System.currentTimeMillis() - 24 * 3600_000L
        shareDir.listFiles()?.forEach { if (it.lastModified() < limit) it.delete() }
    }

    /** Intent zum Senden einer Datei (+ optional Text) an eine bestimmte App. */
    fun sendIntent(file: SharedFile, pkg: String?, text: String?, jid: String? = null): Intent =
        Intent(Intent.ACTION_SEND).apply {
            type = file.mime
            putExtra(Intent.EXTRA_STREAM, file.uri)
            if (!text.isNullOrBlank()) putExtra(Intent.EXTRA_TEXT, text)
            // WhatsApp öffnet mit „jid“ direkt den Chat des Kontakts (sonst Chat-Auswahl).
            if (jid != null) putExtra("jid", jid)
            if (!pkg.isNullOrBlank()) setPackage(pkg)
            clipData = android.content.ClipData.newRawUri(file.name, file.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}

/** Unsichtbare Activity: öffnet den System-Dateiauswähler und gibt das Ergebnis an [FileShare.pick] zurück. */
class FilePickerActivity : ComponentActivity() {

    private val launcher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pending?.complete(uri)
        pending = null
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val types = intent.getStringArrayExtra(EXTRA_MIME)?.takeIf { it.isNotEmpty() } ?: arrayOf("*/*")
            runCatching { launcher.launch(types) }.onFailure {
                pending?.complete(null)
                pending = null
                finish()
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) { pending?.complete(null); pending = null }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_MIME = "mime"
        @Volatile var pending: CompletableDeferred<Uri?>? = null
    }
}
