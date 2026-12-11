package com.aether.home.connectors

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.aether.home.core.connectors.GermanDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Kontakte: Name -> Telefonnummer bzw. E-Mail-Adresse (nur lesen, nur bei Bedarf, nur mit Freigabe). */
class ContactResolver(private val context: Context) {
    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    suspend fun phone(name: String): String? = lookup(name, ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, ContactsContract.CommonDataKinds.Phone.NUMBER)

    suspend fun email(name: String): String? = lookup(name, ContactsContract.CommonDataKinds.Email.CONTENT_FILTER_URI, ContactsContract.CommonDataKinds.Email.ADDRESS)

    private suspend fun lookup(name: String, base: Uri, column: String): String? = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext null
        runCatching {
            context.contentResolver.query(Uri.withAppendedPath(base, Uri.encode(name.trim())), arrayOf(column), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    companion object {
        fun looksLikePhone(s: String) = s.count { it.isDigit() } >= 5 && s.all { it.isDigit() || it in "+ -/()" }
        fun looksLikeEmail(s: String) = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(s.trim())
    }
}

/** Kalender: Termine lesen (mit Freigabe) und neue Termine über die Kalender-App anlegen (ohne Freigabe). */
class CalendarAccess(private val context: Context) {
    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    data class Event(val title: String, val begin: LocalDateTime, val allDay: Boolean, val location: String)

    suspend fun upcoming(days: Int): List<Event> = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext emptyList()
        val zone = ZoneId.systemDefault()
        val start = System.currentTimeMillis()
        val end = LocalDate.now().plusDays(days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, start)
            android.content.ContentUris.appendId(it, end)
        }.build()
        val out = mutableListOf<Event>()
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION),
                null, null, "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { c ->
                while (c.moveToNext() && out.size < 12) {
                    val allDay = c.getInt(2) == 1
                    val beginZone = if (allDay) ZoneId.of("UTC") else zone
                    out += Event(
                        c.getString(0).orEmpty().ifBlank { "(ohne Titel)" },
                        LocalDateTime.ofInstant(Instant.ofEpochMilli(c.getLong(1)), beginZone),
                        allDay,
                        c.getString(3).orEmpty(),
                    )
                }
            }
        }
        out
    }

    /** Öffnet einen vorausgefüllten Termin in der Kalender-App. @return Beschreibung oder null bei Fehler. */
    fun create(text: String): String? {
        val parsed = GermanDateTime.parse(text, LocalDateTime.now())
        val title = GermanDateTime.stripDateWords(text).ifBlank { "Termin" }
        val zone = ZoneId.systemDefault()
        val begin = parsed?.dateTime ?: LocalDateTime.now().plusHours(1).withMinute(0)
        val allDay = parsed != null && !parsed.hasTime
        val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin.atZone(zone).toInstant().toEpochMilli())
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin.plusHours(1).atZone(zone).toInstant().toEpochMilli())
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            val fmt = if (allDay) DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN) else DateTimeFormatter.ofPattern("EEEE, d. MMMM 'um' HH:mm 'Uhr'", Locale.GERMAN)
            "„$title“ am ${begin.format(fmt)}"
        } catch (e: Exception) {
            null
        }
    }
}

/** Medien-Steuerung über Medientasten – funktioniert mit jeder App, die gerade abspielt. Keine Berechtigung nötig. */
class MediaControl(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)

    fun key(name: String): Boolean {
        val code = when (name) {
            "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return false
        }
        val t = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
        return true
    }

    fun volume(direction: String, steps: Int = 1): Boolean {
        val dir = when (direction) {
            "up" -> AudioManager.ADJUST_RAISE
            "down" -> AudioManager.ADJUST_LOWER
            "mute" -> AudioManager.ADJUST_TOGGLE_MUTE
            else -> AudioManager.ADJUST_SAME
        }
        if (audio.isVolumeFixed) return false
        return try {
            if (dir != AudioManager.ADJUST_RAISE && dir != AudioManager.ADJUST_LOWER) {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
                return true
            }
            val stream = AudioManager.STREAM_MUSIC
            val up = dir == AudioManager.ADJUST_RAISE
            if (up && audio.isStreamMute(stream)) audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
            // Ein Sprung auf die Zielstufe statt vieler Einzelschritte: kein Stottern, auch über Bluetooth.
            // Feine Stufen (z. B. 150 bei Samsung/Bluetooth) werden auf die übliche 15er-Skala umgerechnet.
            val max = audio.getStreamMaxVolume(stream)
            val current = audio.getStreamVolume(stream)
            val target = com.aether.home.core.media.VolumeMath.stepTarget(
                current, max, com.aether.home.core.media.VolumeMath.scaledSteps(steps.coerceIn(1, 10), max), up,
            )
            if (target != current) audio.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
            // Gehörschutz-Grenze (Kopfhörer): setStreamVolume wird dann still ignoriert, adjust zeigt die Android-Warnung.
            if (up && target > current && audio.getStreamVolume(stream) <= current) {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            }
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun isMusicActive(): Boolean = audio.isMusicActive
}

/** E-Mail mit Anhängen vorbereiten – gesendet wird bewusst in der Mail-App (Kontrolle beim Nutzer). */
class EmailComposer(private val context: Context) {
    fun compose(to: String?, subject: String, body: String, attachments: List<Uri>): Boolean {
        val mailto = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        val intent = when {
            attachments.isEmpty() -> Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            attachments.size == 1 -> Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, attachments.first())
            else -> Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(attachments))
        }
        if (attachments.isNotEmpty()) {
            intent.type = "*/*"
            intent.selector = mailto // nur E-Mail-Apps anbieten
            val clip = ClipData.newRawUri("attachment", attachments.first())
            attachments.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            intent.clipData = clip
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (!to.isNullOrBlank()) intent.putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
        if (subject.isNotBlank()) intent.putExtra(Intent.EXTRA_SUBJECT, subject)
        if (body.isNotBlank()) intent.putExtra(Intent.EXTRA_TEXT, body)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }
}
