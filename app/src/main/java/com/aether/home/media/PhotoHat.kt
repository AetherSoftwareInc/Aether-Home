package com.aether.home.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.media.FaceDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Positions a locally drawn hat above the largest detected face. */
internal suspend fun addPhotoHat(photo: Bitmap): Bitmap? = withContext(Dispatchers.Default) {
    val scale = minOf(1f, 640f / maxOf(photo.width, photo.height))
    val width = (photo.width * scale).toInt() and -2
    val height = (photo.height * scale).toInt()
    if (width < 2 || height < 2) return@withContext null
    val sample = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
    val faces = arrayOfNulls<FaceDetector.Face>(4)
    val face = try {
        Canvas(sample).drawBitmap(photo, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        FaceDetector(width, height, faces.size).findFaces(sample, faces)
        faces.filterNotNull().maxByOrNull { it.eyesDistance() }
    } finally {
        sample.recycle()
    } ?: return@withContext null

    val midpoint = PointF().also { face.getMidPoint(it) }
    val eyeDistance = face.eyesDistance()
    val hatHeight = eyeDistance * 0.95f
    val x = midpoint.x * photo.width / width
    val y = (midpoint.y - eyeDistance * 0.65f).coerceAtLeast(hatHeight) * photo.height / height
    val size = eyeDistance * photo.width / width
    val result = photo.copy(Bitmap.Config.ARGB_8888, true) ?: return@withContext null
    Canvas(result).apply {
        translate(x, y)
        rotate(face.pose(FaceDetector.Face.EULER_Z).coerceIn(-30f, 30f))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(27, 24, 34) }
        drawRoundRect(-size * 0.83f, -size, size * 0.83f, 0f, size * 0.16f, size * 0.16f, paint)
        paint.color = Color.rgb(112, 52, 141)
        drawRect(-size * 0.83f, -size * 0.30f, size * 0.83f, 0f, paint)
        paint.color = Color.rgb(27, 24, 34)
        drawOval(-size * 1.24f, -size * 0.14f, size * 1.24f, size * 0.15f, paint)
    }
    result
}
