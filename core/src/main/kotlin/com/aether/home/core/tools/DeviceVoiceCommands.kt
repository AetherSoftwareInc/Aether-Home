package com.aether.home.core.tools

import com.aether.home.core.connectors.StoreSearch

object DeviceVoiceCommands {
    private val brightness = Regex(
        "(?:bitte )?(?:(?:dreh(?:e)?|stell(?:e)?|mach(?:e)?) )?(?:(?:die|den|das) )?" +
            "(?:(?:bildschirm)?helligkeit|bildschirm|display) (?:etwas |ein bisschen )?" +
            "(hoch|rauf|heller|runter|dunkler)(?: stellen| machen)?(?: bitte)?",
    )
    private val update = Regex(
        "(?:bitte )?(?:such(?:e)? (?:nach )?(?:neuen |app )?updates?|" +
            "(?:pruef(?:e)?|check(?:e)?) (?:auf |nach )?(?:neue |app )?updates?|" +
            "(?:gibt es|ist ein) (?:ein neues |neue |ein )?updates?(?: verfuegbar)?|" +
            "(?:update|updates) (?:suchen|pruefen))(?: bitte)?",
    )
    private val install = Regex(
        "(?:bitte )?(?:(?:installier(?:e)?|spiel(?:e)?) (?:das |die )?(?:neue |neuen )?(?:app )?updates?(?: ein)?(?: jetzt)?|" +
            "(?:mach(?:e)?|fuehr(?:e)?) (?:das |die )?updates?(?: jetzt)?(?: aus)?|" +
            "(?:das )?updates? installieren|aktualisier(?:e)? (?:dich|die app|aether)(?: jetzt)?)(?: bitte)?",
    )
    private val hatPhoto = Regex(
        "(?:bitte )?(?:mach(?:e)?|nimm|knips(?:e)?) (?:ein foto|ein bild|ein selfie)" +
            "(?: von mir)? und (?:setz(?:e)? mir (?:einen|nen) hut auf|" +
            "mach(?:e)? (?:mir )?(?:einen|nen) hut (?:drauf|aufs bild))(?: bitte)?",
    )

    fun brightnessDelta(command: String): Int? =
        when (brightness.matchEntire(command)?.groupValues?.get(1)) {
            "hoch", "rauf", "heller" -> 5
            "runter", "dunkler" -> -5
            else -> null
        }

    fun checksForUpdates(command: String): Boolean = update.matches(command)

    private val checkAndInstall = Regex(
        "(?:bitte )?(?:such(?:e)?|pruef(?:e)?|check(?:e)?) (?:nach )?updates? und (?:installier(?:e)?|lad(?:e)?)(?: sie| es| das update| die updates?)?(?: herunter| runter| ein)?(?: bitte)?",
    )

    fun checksAndInstallsUpdate(command: String): Boolean = checkAndInstall.matches(command)

    fun installsUpdate(command: String): Boolean = install.matches(command)

    fun takesHatPhoto(command: String): Boolean = hatPhoto.matches(command)

    private val spotifyConnect = Regex(
        "(?:bitte )?(?:(?:verbind(?:e)?|koppl?(?:e)?|verknuepf(?:e)?) (?:dich )?(?:mit )?(?:mein(?:em)? )?spotify(?: konto| account)?(?: (?:mit dir|verbinden))?|" +
            "(?:mein )?spotify(?: konto| account)? (?:verbinden|koppeln|verknuepfen|anmelden)|" +
            "(?:melde|meld) (?:mich|dich) bei spotify an|bei spotify anmelden)(?: bitte)?",
    )
    private val spotifyDisconnect = Regex(
        "(?:bitte )?(?:(?:trenn(?:e)?) (?:mein )?spotify|(?:mein )?spotify (?:trennen|abmelden)|(?:melde|meld) (?:mich|dich) bei spotify ab)(?: bitte)?",
    )

    private val displayOff = Regex(
        "(?:bitte )?(?:(?:mach(?:e)?|schalt(?:e)?) )?(?:das |den )?(?:display|bildschirm) (?:aus|ab)(?:schalten| machen)?(?: bitte)?|" +
            "(?:bitte )?(?:display|bildschirm) ausschalten(?: bitte)?",
    )

    private val playRecognized = Regex(
        "(?:bitte )?(?:spiel(?:e)?|starte?) (?:das|es|den song|das lied|den titel|ihn)(?: (?:mal|nochmal|ab))?(?: (?:auf|bei|in|mit) spotify)?(?: ab)?(?: bitte)?",
    )

    /** Nach einer Liederkennung: „Spiel das auf Spotify“, „Spiel das Lied ab“. */
    fun playsRecognizedSong(command: String): Boolean = playRecognized.matches(command)

    /** „Display aus“, „Mach den Bildschirm aus“ – schaltet das Display über den Geräte-Admin aus. */
    fun turnsDisplayOff(command: String): Boolean = displayOff.matches(command)

    /** „Verbinde mein Spotify“, „Spotify verbinden“, „Melde dich bei Spotify an“. */
    fun connectsSpotify(command: String): Boolean = spotifyConnect.matches(command)

    fun disconnectsSpotify(command: String): Boolean = spotifyDisconnect.matches(command)

    fun normalize(input: String, wakeWord: String): String =
        StoreSearch.fold(input).removePrefix(StoreSearch.fold(wakeWord) + " ")
}
