package com.aether.home.core.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * AUTO-UPDATE ÜBER GITHUB RELEASES
 * Jede Release enthält neben der APK eine kleine Datei `update.json` ([ReleaseManifest]).
 * Die App fragt https://api.github.com/repos/<owner>/<repo>/releases/latest ab, liest
 * update.json, vergleicht versionCode und lädt bei Bedarf die APK (SHA-256-geprüft).
 */

@Serializable
data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url") val downloadUrl: String,
    val size: Long = 0,
)

@Serializable
data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String? = null,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
data class ReleaseManifest(
    val versionCode: Int,
    val versionName: String,
    /** Dateiname der installierbaren APK in den Release-Assets. */
    val apk: String,
    val sha256: String,
    val sizeBytes: Long = 0,
    val minSdk: Int = 26,
    /** "release" = eigener Schlüssel, "test" = Test-Schlüssel des Build-Servers. */
    val signing: String = "release",
    val notes: List<String> = emptyList(),
)

sealed interface UpdateCheck {
    data object UpToDate : UpdateCheck
    data class Available(val release: GitHubRelease, val manifest: ReleaseManifest, val apkUrl: String) : UpdateCheck
    data class Incompatible(val reason: String) : UpdateCheck
    data class Failed(val reason: String) : UpdateCheck
}

object UpdateLogic {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    const val MANIFEST_ASSET = "update.json"

    fun parseRelease(text: String): GitHubRelease = json.decodeFromString(GitHubRelease.serializer(), text)
    fun parseManifest(text: String): ReleaseManifest = json.decodeFromString(ReleaseManifest.serializer(), text)

    fun manifestUrl(release: GitHubRelease): String? = release.assets.firstOrNull { it.name == MANIFEST_ASSET }?.downloadUrl

    fun evaluate(installedVersionCode: Int, deviceSdk: Int, release: GitHubRelease, manifest: ReleaseManifest): UpdateCheck {
        if (release.draft) return UpdateCheck.UpToDate
        if (manifest.versionCode <= installedVersionCode) return UpdateCheck.UpToDate
        if (deviceSdk < manifest.minSdk) return UpdateCheck.Incompatible("Version ${manifest.versionName} benötigt Android-API ${manifest.minSdk}")
        if (!Regex("^[0-9a-fA-F]{64}$").matches(manifest.sha256)) return UpdateCheck.Failed("Update ohne gültige Prüfsumme – wird aus Sicherheitsgründen ignoriert")
        val asset = release.assets.firstOrNull { it.name == manifest.apk }
            ?: return UpdateCheck.Failed("APK „${manifest.apk}“ fehlt in der Release")
        if (!asset.downloadUrl.startsWith("https://")) return UpdateCheck.Failed("Unsichere Download-Adresse")
        return UpdateCheck.Available(release, manifest, asset.downloadUrl)
    }
}
