package com.aether.home.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.provider.MediaStore
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import android.util.Size as AndroidSize

/**
 * Einzelbild von der Kamera für den Kamera-Konnektor („Was siehst du?“, „Was steht da?“, „Mach ein Foto“).
 * Die Kamera ist nur für die Dauer der Aufnahme an; das Bild bleibt im Speicher und wird – außer bei
 * „Mach ein Foto“ – nirgends abgelegt.
 */
class CameraSnapshot(private val context: Context) {

    /** Kurzlebiger Lifecycle nur für diese Aufnahme. */
    private class OneShotOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun start() { registry.currentState = Lifecycle.State.RESUMED }
        fun stop() { registry.currentState = Lifecycle.State.DESTROYED }
    }

    /** Nimmt ein Bild auf (ca. 1280×960). null = keine Kamera / Fehler. */
    suspend fun capture(front: Boolean): Bitmap? = withContext(Dispatchers.Main) {
        val provider = suspendCancellableCoroutine<ProcessCameraProvider?> { cont ->
            val f = ProcessCameraProvider.getInstance(context)
            f.addListener({ cont.resume(runCatching { f.get() }.getOrNull()) }, ContextCompat.getMainExecutor(context))
        } ?: return@withContext null
        fun has(sel: CameraSelector) = runCatching { provider.hasCamera(sel) }.getOrDefault(false)
        val selector = when {
            front && has(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
            has(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
            has(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
            else -> return@withContext null
        }
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(AndroidSize(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                    .build(),
            )
            .build()
        val owner = OneShotOwner()
        try {
            provider.bindToLifecycle(owner, selector, capture)
            owner.start()
            delay(700) // Belichtung und Fokus einschwingen lassen
            withTimeoutOrNull(6_000) {
                suspendCancellableCoroutine<Bitmap?> { cont ->
                    capture.takePicture(
                        ContextCompat.getMainExecutor(context),
                        object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val bmp = runCatching { image.toUprightBitmap() }.getOrNull()
                                image.close()
                                if (cont.isActive) cont.resume(bmp)
                            }

                            override fun onError(exception: ImageCaptureException) {
                                if (cont.isActive) cont.resume(null)
                            }
                        },
                    )
                }
            }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { provider.unbind(capture) }
            owner.stop()
        }
    }

    private fun ImageProxy.toUprightBitmap(): Bitmap {
        val raw = toBitmap()
        val deg = imageInfo.rotationDegrees
        if (deg == 0) return raw
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
    }

    /** Texterkennung (ML Kit, Modell in der App enthalten – offline). */
    suspend fun recognizeText(bitmap: Bitmap): String? = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { cont.resume(it.text); recognizer.close() }
            .addOnFailureListener { cont.resume(null); recognizer.close() }
    }

    /** Foto in die Galerie (Bilder/Aether) – das ist Nutzer-Inhalt und bleibt bewusst auch nach einer Deinstallation erhalten. */
    suspend fun saveToGallery(bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val name = "Aether_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.GERMANY).format(Date()) + ".jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Aether")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
            context.contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) } ?: return@runCatching false
            true
        }.getOrDefault(false)
    }
}
