package com.aether.home.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.AddTask
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FilterDrama
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.PictureInPicture
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.SensorsOff
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbCloudy
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.ui.graphics.vector.ImageVector
import com.aether.home.data.content.WeatherKind

/**
 * Echte Vektor-Icons (Material Symbols, abgerundet) statt Emojis.
 * Manifeste nennen Icons symbolisch („chat“, „lightbulb“) – hier werden sie aufgelöst;
 * unbekannte Namen fallen auf ein neutrales Puzzle-Icon zurück, damit neue Konnektoren nie „kaputt“ aussehen.
 */
@Suppress("DEPRECATION") // ältere Icon-Namen ohne AutoMirrored bleiben für minSdk 26 einwandfrei
object AetherIcons {
    private val byName: Map<String, ImageVector> = mapOf(
        "chat" to Icons.Rounded.Chat,
        "forum" to Icons.Rounded.Forum,
        "send" to Icons.Rounded.Send,
        "share" to Icons.Rounded.Share,
        "sms" to Icons.Rounded.Sms,
        "mail" to Icons.Rounded.Mail,
        "edit" to Icons.Rounded.Edit,
        "image" to Icons.Rounded.Image,
        "image_search" to Icons.Rounded.ImageSearch,
        "auto_awesome" to Icons.Rounded.AutoAwesome,
        "search" to Icons.Rounded.Search,
        "event" to Icons.Rounded.Event,
        "event_add" to Icons.Rounded.EventAvailable,
        "calendar" to Icons.Rounded.CalendarMonth,
        "today" to Icons.Rounded.Today,
        "partly_cloudy" to Icons.Rounded.WbCloudy,
        "location" to Icons.Rounded.LocationOn,
        "thermostat" to Icons.Rounded.Thermostat,
        "local_fire" to Icons.Rounded.LocalFireDepartment,
        "power" to Icons.Rounded.PowerSettingsNew,
        "info" to Icons.Rounded.Info,
        "lightbulb" to Icons.Rounded.Lightbulb,
        "lightbulb_off" to Icons.Rounded.Lightbulb,
        "brightness" to Icons.Rounded.BrightnessMedium,
        "music" to Icons.Rounded.MusicNote,
        "play_pause" to Icons.Rounded.PlayArrow,
        "skip_next" to Icons.Rounded.SkipNext,
        "skip_previous" to Icons.Rounded.SkipPrevious,
        "volume_up" to Icons.Rounded.VolumeUp,
        "volume_down" to Icons.Rounded.VolumeDown,
        "apps" to Icons.Rounded.Apps,
        "open_in_new" to Icons.Rounded.OpenInNew,
        "picture_in_picture" to Icons.Rounded.PictureInPicture,
        "dashboard" to Icons.Rounded.Dashboard,
        "sensors" to Icons.Rounded.Sensors,
        "sensors_off" to Icons.Rounded.SensorsOff,
        "bedtime" to Icons.Rounded.Bedtime,
        "perm_media" to Icons.Rounded.PermMedia,
        "home" to Icons.Rounded.Home,
        "tune" to Icons.Rounded.Tune,
        "extension" to Icons.Rounded.Extension,
        "photo_camera" to Icons.Rounded.PhotoCamera,
        "visibility" to Icons.Rounded.Visibility,
        "text_fields" to Icons.Rounded.TextFields,
        "attach_file" to Icons.Rounded.AttachFile,
        "checklist" to Icons.Rounded.Checklist,
        "sticky_note" to Icons.Rounded.EditNote,
        "monitor_heart" to Icons.Rounded.MonitorHeart,
        "lan" to Icons.Rounded.Lan,
        "directions_bus" to Icons.Rounded.DirectionsBus,
        "schedule" to Icons.Rounded.Schedule,
        "memory" to Icons.Rounded.Memory,
        "add_task" to Icons.Rounded.AddTask,
        "delete" to Icons.Rounded.Delete,
        "phone_android" to Icons.Rounded.PhoneAndroid,
        "palette" to Icons.Rounded.Palette,
        "image" to Icons.Rounded.Image,
        "image_search" to Icons.Rounded.ImageSearch,
        "lightbulb" to Icons.Rounded.Lightbulb,
        "search" to Icons.Rounded.Search,
        "screenshot_monitor" to Icons.Rounded.Screenshot,
        "text_snippet" to Icons.Rounded.TextFields,
        "refresh" to Icons.Rounded.Refresh,
        "cloud" to Icons.Rounded.Cloud,
        "computer" to Icons.Rounded.Computer,
        "power_settings_new" to Icons.Rounded.PowerSettingsNew,
        "terminal" to Icons.Rounded.Terminal,
        "queue_music" to Icons.Rounded.QueueMusic,
        "pause" to Icons.Rounded.Pause,
        "radio" to Icons.Rounded.Radio,
        "translate" to Icons.Rounded.Translate,
        "bolt" to Icons.Rounded.Bolt,
        "wifi" to Icons.Rounded.Wifi,
        "focus" to Icons.Rounded.CenterFocusStrong,
        "guest" to Icons.Rounded.PersonOutline,
        "nfc" to Icons.Rounded.Nfc,
    )

    fun named(name: String?): ImageVector = byName[name ?: ""] ?: Icons.Rounded.Extension

    fun weather(kind: WeatherKind): ImageVector = when (kind) {
        WeatherKind.CLEAR, WeatherKind.MOSTLY_CLEAR -> Icons.Rounded.WbSunny
        WeatherKind.PARTLY_CLOUDY -> Icons.Rounded.FilterDrama
        WeatherKind.CLOUDY -> Icons.Rounded.Cloud
        WeatherKind.FOG -> Icons.Rounded.Grain
        WeatherKind.DRIZZLE, WeatherKind.RAIN, WeatherKind.SHOWERS -> Icons.Rounded.WaterDrop
        WeatherKind.SNOW, WeatherKind.SNOW_SHOWERS -> Icons.Rounded.AcUnit
        WeatherKind.THUNDER -> Icons.Rounded.Thunderstorm
        WeatherKind.UNKNOWN -> Icons.Rounded.Thermostat
    }
}
