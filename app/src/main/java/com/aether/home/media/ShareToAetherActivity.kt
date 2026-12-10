package com.aether.home.media

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.aether.home.AetherApp
import com.aether.home.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Teilen-Menü → „Aether: Bild erklären“. Das Bild wird verkleinert in den App-Cache kopiert
 * (die Leseberechtigung des Absenders gilt nur kurz) und dann vom Assistenten analysiert.
 */
class ShareToAetherActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = imageUri(intent)
        if (uri == null) { finish(); return }
        val question = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.length in 3..200 && !it.startsWith("http") }
        val c = (application as AetherApp).container
        lifecycleScope.launch {
            val bmp = c.vision.load(uri)
            if (bmp != null) {
                val f = withContext(Dispatchers.IO) {
                    runCatching {
                        File(cacheDir, "share").apply { mkdirs() }.let { d ->
                            File(d, "geteiltes_bild.jpg").also { out -> out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
                        }
                    }.getOrNull()
                }
                bmp.recycle()
                if (f != null) {
                    c.fileShare.setRecentImage(f)
                    startActivity(Intent(this@ShareToAetherActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                    c.sharedImages.tryEmit(question.orEmpty())
                }
            }
            finish()
        }
    }

    @Suppress("DEPRECATION")
    private fun imageUri(i: Intent): Uri? {
        if (i.action != Intent.ACTION_SEND) return null
        if (i.type?.startsWith("image/") != true) return null
        return if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM)
    }
}
