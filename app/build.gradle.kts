import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.HttpURLConnection
import java.net.URI
import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/*
 * SIGNIERUNG
 *  - Liegt keystore.properties (mit signing/aether-release.jks) im Projekt, werden Debug UND Release
 *    damit signiert -> Updates behalten alle Einstellungen.
 *  - Ohne keystore.properties entsteht eine UNSIGNIERTE Release-APK (app-release-unsigned.apk).
 *    Android installiert unsignierte APKs nicht – zum Testen die Debug-APK nehmen oder später signieren.
 * keystore.properties und *.jks sind in .gitignore – NIE committen, aber unbedingt sichern!
 */
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
/**
 * Optionale Standard-Keys für die Cloud-KI (Groq / xAI Grok / Google Gemini) – NIE im Quellcode: kommen aus
 * Umgebungsvariablen (GROQ_API_KEY, XAI_API_KEY, GOOGLE_API_KEY) oder aus der lokalen, ignorierten local.properties
 * (groq.key, xai.key, google.key). Nur Testbuilds bekommen sie – Release-Builds setzen sie fest auf leer.
 * Die App übernimmt sie beim Start in ihren privaten Speicher; ändern lassen sie sich in den Einstellungen.
 */
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val publicBuild = providers.gradleProperty("aether.publicBuild").orNull == "true"
fun cloudKey(env: String, prop: String): String =
    if (publicBuild) "" else (System.getenv(env)?.takeIf { it.isNotBlank() } ?: localProps.getProperty(prop).orEmpty())
        .trim().filter { it.isLetterOrDigit() || it == '-' || it == '_' }
val accountKey = (System.getenv("AETHER_SUPABASE_PUBLISHABLE_KEY") ?: localProps.getProperty("aether.supabasePublishableKey").orEmpty())
    .trim().takeIf { it.matches(Regex("sb_publishable_[A-Za-z0-9_-]+")) }.orEmpty()
val groqDefaultKey = cloudKey("GROQ_API_KEY", "groq.key")
val xaiDefaultKey = cloudKey("XAI_API_KEY", "xai.key")
val googleDefaultKey = cloudKey("GOOGLE_API_KEY", "google.key")
/**
 * Inhaltsfilter (Auto-Moderation) nur für lokale Testbuilds abschaltbar: `aether.moderation=false` in
 * local.properties. Ohne Eintrag (z. B. auf dem Build-Server) bleibt er an; Release-Builds immer an.
 */
val moderationEnabledLocal: Boolean = publicBuild || Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}.getProperty("aether.moderation")?.trim()?.equals("false", ignoreCase = true) != true
val hasReleaseKey = keystoreProps.getProperty("storeFile")?.let { rootProject.file(it).exists() } == true

/** versionCode kommt vom Build-Server (fortlaufend), lokal aus gradle.properties bzw. Standardwert. */
val appVersionCode = providers.gradleProperty("aether.versionCode").orNull?.toIntOrNull() ?: 2
val appVersionName = providers.gradleProperty("aether.versionName").orNull ?: "0.2.0"
val supportedAbis = listOf("arm64-v8a", "armeabi-v7a")

android {
    namespace = "com.aether.home"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aether.home"
        minSdk = 26
        // Hinweis: Ab targetSdk 36 ignoriert Android 16 auf großen Displays (sw >= 600dp)
        // Orientierungs-Sperren. Siehe README, Abschnitt "Landscape-Lock".
        targetSdk = 35
        // Muss bei JEDEM Update steigen (Android verweigert Downgrades). Der Build-Server zählt automatisch hoch.
        versionCode = appVersionCode
        versionName = appVersionName

        // Nur ARM: das sind praktisch alle Tablets/Displays; spart viel APK-Größe (native KI-Bibliotheken).
        ndk { abiFilters += supportedAbis }

        // Lokale KI (llama.cpp): nur 64-Bit-ARM, immer optimiert gebaut – auch in der Test-APK,
        // sonst wäre die KI um ein Vielfaches langsamer.
        externalNativeBuild {
            cmake {
                abiFilters("arm64-v8a")
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_ARM_NEON=ON")
                cppFlags += listOf("-O3", "-fvisibility=hidden")
            }
        }

        // Auto-Update-Quelle (GitHub Releases) und Konnektor-Store-Quellen (die erste erreichbare gewinnt).
        buildConfigField("String", "UPDATE_REPO", "\"AetherSoftwareInc/Aether-Home\"")
        buildConfigField("String", "AETHER_PUBLISHABLE_KEY", "\"$accountKey\"")
        buildConfigField("String", "GROQ_DEFAULT_KEY", "\"$groqDefaultKey\"")
        buildConfigField("String", "XAI_DEFAULT_KEY", "\"$xaiDefaultKey\"")
        buildConfigField("String", "GOOGLE_DEFAULT_KEY", "\"$googleDefaultKey\"")
        buildConfigField("boolean", "MODERATION_ENABLED", "$moderationEnabledLocal")
        buildConfigField("boolean", "PRIVATE_SPOTIFY", "false")
        buildConfigField("boolean", "DEV_TOOLS", "false")
        manifestPlaceholders["privateSpotify"] = "false"
        buildConfigField(
            "String[]", "STORE_INDEX_URLS",
            "new String[]{" +
                "\"https://raw.githubusercontent.com/AetherSoftwareInc/Aether-Home/main/store/index.json\"," +
                "\"https://raw.githubusercontent.com/AetherSoftwareInc/Aether-Home/ccr-49447db3-wkhic5/store/index.json\"}",
        )
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("aether") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            val privateSpotify = providers.gradleProperty("aether.privateSpotify").orNull == "true"
            buildConfigField("boolean", "PRIVATE_SPOTIFY", "$privateSpotify")
            // Wake-Word-Mitschnitt + Trainings-Aufnahme: nur in lokalen Testbuilds mit -Paether.devTools=true,
            // NIE in der Test-APK, die der Build-Server veröffentlicht.
            buildConfigField("boolean", "DEV_TOOLS", "${providers.gradleProperty("aether.devTools").orNull == "true"}")
            manifestPlaceholders["privateSpotify"] = privateSpotify.toString()
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("aether")
        }
        release {
            // R8 + Ressourcen-Shrinking: kleinere APK, schnellerer Start, mehr RAM für On-Device-KI.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Ohne eigenen Schlüssel bewusst UNSIGNIERT (kein zufälliger Debug-Schlüssel in Release-Builds).
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("aether") else null
            // Die Cloud-Standard-Keys sind nur für lokale Testbuilds gedacht: nie in eine Release-APK.
            buildConfigField("String", "GROQ_DEFAULT_KEY", "\"\"")
            buildConfigField("String", "XAI_DEFAULT_KEY", "\"\"")
            buildConfigField("String", "GOOGLE_DEFAULT_KEY", "\"\"")
            buildConfigField("boolean", "MODERATION_ENABLED", "true")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    // Build-Server: vorinstalliertes NDK verwenden (spart den Download).
    (System.getenv("ANDROID_NDK_LATEST_HOME") ?: System.getenv("ANDROID_NDK_HOME"))
        ?.takeIf { File(it).isDirectory }
        ?.let { dir ->
            ndkPath = dir
            // ndkVersion muss zur Version des vorinstallierten NDK passen.
            File(dir, "source.properties").takeIf { it.isFile }?.readLines()
                ?.firstOrNull { it.startsWith("Pkg.Revision") }
                ?.substringAfter("=")?.trim()
                ?.let { ndkVersion = it }
        }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES", "/META-INF/LICENSE*", "/META-INF/NOTICE*")
        }
        // sherpa-onnx und MediaPipe bringen evtl. beide die C++-Laufzeit mit.
        jniLibs {
            pickFirsts += setOf("**/libc++_shared.so")
            // Native Bibliotheken komprimiert in der APK: deutlich kleinerer Download (llama.cpp, sherpa-onnx).
            useLegacyPackaging = true
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

/* ════════════════════════════════════════════════════════════════════════════════════════
 * NEURONALE STIMMEN: sherpa-onnx (Apache-2.0, https://github.com/k2-fsa/sherpa-onnx)
 * Lädt beim Build die Android-Bibliotheken (.so) und die passende Kotlin-API (Tts.kt) der
 * angegebenen Version. Ohne Internet beim Build wird ein Platzhalter eingebaut – die App
 * nutzt dann automatisch die System-Stimme und zeigt das in den Einstellungen an.
 * Version: gradle.properties -> sherpaOnnxVersion
 * ════════════════════════════════════════════════════════════════════════════════════════ */
abstract class PrepareSherpaOnnx : DefaultTask() {
    @get:Input abstract val version: Property<String>
    @get:Input abstract val abis: ListProperty<String>
    @get:InputFile abstract val stubSource: RegularFileProperty
    @get:InputFile abstract val kwsStubSource: RegularFileProperty
    @get:Input abstract val kwsModel: Property<String>
    @get:Input abstract val kwsKeywords: Property<String>
    @get:Internal abstract val workDir: DirectoryProperty
    @get:OutputDirectory abstract val jniDir: DirectoryProperty
    @get:OutputDirectory abstract val srcDir: DirectoryProperty
    @get:OutputDirectory abstract val assetsDir: DirectoryProperty
    @get:Inject abstract val archives: ArchiveOperations
    @get:Inject abstract val fs: FileSystemOperations

    @TaskAction
    fun run() {
        val jni = jniDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val src = srcDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val target = File(src, "com/k2fsa/sherpa/onnx/Tts.kt").apply { parentFile.mkdirs() }
        val kwsTarget = File(target.parentFile, "Kws.kt")
        val assets = assetsDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val work = workDir.get().asFile.apply { mkdirs() }
        val v = version.get().removePrefix("v")
        try {
            val archive = File(work, "sherpa-onnx-v$v-android.tar.bz2")
            if (!archive.exists() || archive.length() < 1_000_000) {
                download("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$v/sherpa-onnx-v$v-android.tar.bz2", archive)
            }
            val unpacked = File(work, "unpacked-$v")
            if (!unpacked.exists()) {
                fs.copy {
                    from(archives.tarTree(archives.bzip2(archive)))
                    include("**/*.so")
                    into(unpacked)
                }
            }
            var copied = 0
            for (abi in abis.get()) {
                val libs = unpacked.walkTopDown().filter { it.isFile && it.name.endsWith(".so") && it.parentFile.name == abi }.toList()
                if (libs.none { it.name == "libsherpa-onnx-jni.so" }) throw GradleException("libsherpa-onnx-jni.so für $abi fehlt im Archiv")
                val dir = File(jni, abi).apply { mkdirs() }
                libs.forEach { it.copyTo(File(dir, it.name), overwrite = true); copied++ }
            }
            val tts = listOf(
                "https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v$v/sherpa-onnx/kotlin-api/Tts.kt",
                "https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v$v/android/SherpaOnnxTts/app/src/main/java/com/k2fsa/sherpa/onnx/Tts.kt",
            ).firstNotNullOfOrNull { url -> runCatching { File(work, "Tts-$v.kt").also { download(url, it) } }.getOrNull() }
                ?: throw GradleException("Tts.kt für v$v nicht gefunden")
            tts.copyTo(target, overwrite = true)
            logger.lifecycle("sherpa-onnx v$v eingebunden ($copied native Bibliotheken für ${abis.get()})")
            prepareKeywordSpotter(v, work, src, assets, kwsTarget)
        } catch (e: Exception) {
            jni.deleteRecursively()
            jni.mkdirs()
            stubSource.get().asFile.copyTo(target, overwrite = true)
            useKwsStub(src, assets, kwsTarget)
            logger.warn("WARNUNG: sherpa-onnx v$v konnte nicht geladen werden (${e.message}). Platzhalter eingebaut – neuronale Stimmen sind deaktiviert.")
        }
    }

    /**
     * Offline-Wake-Word: Kotlin-API des Keyword-Spotters + kleines Modell (int8, ca. 5 MB) als Asset.
     * Schlägt das fehl, bleibt die App funktionsfähig (Platzhalter, Wake-Word über die System-Spracherkennung).
     */
    private fun prepareKeywordSpotter(v: String, work: File, src: File, assets: File, kwsTarget: File) {
        try {
            val pkg = File(src, "com/k2fsa/sherpa/onnx")
            for (name in listOf("KeywordSpotter", "OnlineRecognizer", "OnlineStream", "FeatureConfig", "HomophoneReplacerConfig")) {
                val cached = File(work, "$name-$v.kt")
                if (!cached.exists() || cached.length() < 50) {
                    download("https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v$v/sherpa-onnx/kotlin-api/$name.kt", cached)
                }
                cached.copyTo(File(pkg, "$name.kt"), overwrite = true)
            }
            val model = kwsModel.get()
            val archive = File(work, "$model.tar.bz2")
            if (!archive.exists() || archive.length() < 1_000_000) {
                download("https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/$model.tar.bz2", archive)
            }
            val out = File(assets, "kws").apply { mkdirs() }
            val unpacked = File(work, "kws-unpacked")
            if (!unpacked.exists()) {
                fs.copy {
                    from(archives.tarTree(archives.bzip2(archive)))
                    include("**/*.int8.onnx", "**/tokens.txt")
                    into(unpacked)
                }
            }
            val files = unpacked.walkTopDown().filter { it.isFile }.toList()
            fun pick(prefix: String) = files.firstOrNull { it.name.startsWith(prefix) && it.name.endsWith(".int8.onnx") }
                ?: throw GradleException("$prefix*.int8.onnx fehlt im KWS-Modell")
            pick("encoder").copyTo(File(out, "encoder.onnx"), overwrite = true)
            pick("decoder").copyTo(File(out, "decoder.onnx"), overwrite = true)
            pick("joiner").copyTo(File(out, "joiner.onnx"), overwrite = true)
            (files.firstOrNull { it.name == "tokens.txt" } ?: throw GradleException("tokens.txt fehlt im KWS-Modell"))
                .copyTo(File(out, "tokens.txt"), overwrite = true)
            File(out, "keywords.txt").writeText(kwsKeywords.get().split("/").joinToString("\n", postfix = "\n"))
            kwsTarget.delete()
            logger.lifecycle("Offline-Wake-Word eingebunden ($model)")
        } catch (e: Exception) {
            useKwsStub(src, assets, kwsTarget)
            logger.warn("WARNUNG: Offline-Wake-Word konnte nicht geladen werden (${e.message}). Platzhalter eingebaut.")
        }
    }

    private fun useKwsStub(src: File, assets: File, kwsTarget: File) {
        val pkg = File(src, "com/k2fsa/sherpa/onnx")
        listOf("KeywordSpotter", "OnlineRecognizer", "OnlineStream", "FeatureConfig", "HomophoneReplacerConfig").forEach { File(pkg, "$it.kt").delete() }
        File(assets, "kws").deleteRecursively()
        kwsStubSource.get().asFile.copyTo(kwsTarget, overwrite = true)
    }

    private fun download(url: String, out: File) {
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 30_000
        conn.readTimeout = 120_000
        conn.setRequestProperty("User-Agent", "AetherHome-Build")
        val code = conn.responseCode
        if (code !in 200..299) throw GradleException("HTTP $code für $url")
        val tmp = File(out.parentFile, out.name + ".part")
        conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        if (!tmp.renameTo(out)) {
            tmp.copyTo(out, overwrite = true)
            tmp.delete()
        }
    }
}

/** Kopiert /store (Konnektor-Manifeste + Index) als eingebaute Offline-Kopie nach assets/store. */
abstract class SyncStoreAssets : DefaultTask() {
    @get:InputDirectory abstract val storeDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val fs: FileSystemOperations

    @TaskAction
    fun run() {
        val out = outputDir.get().dir("store")
        fs.sync {
            from(storeDir) { include("index.json", "models.json", "connectors/**/manifest.json") }
            into(out)
        }
    }
}

val prepareSherpaOnnx = tasks.register<PrepareSherpaOnnx>("prepareSherpaOnnx") {
    version.set(providers.gradleProperty("sherpaOnnxVersion").orElse("1.12.10"))
    abis.set(supportedAbis)
    stubSource.set(layout.projectDirectory.file("sherpa/TtsStub.kt.txt"))
    kwsStubSource.set(layout.projectDirectory.file("sherpa/KwsStub.kt.txt"))
    kwsModel.set("sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01")
    // Schreibweisen von „Aether“ als BPE-Token des englischen Modells (deutsch „Äther“ klingt wie ETHER/ETER).
    kwsKeywords.set(
        run {
            val aether = listOf("▁A E THER", "▁E THER", "▁E A THER", "▁A I THER", "▁A Y THER", "▁E E THER", "▁A E TER", "▁E TER", "▁E A TER", "▁A Y TER")
            aether.map { "$it @AETHER" } +
                aether.map { "▁HE Y $it @HEY_AETHER" } +
                listOf("▁JA R V IS @JARVIS", "▁JA R VI S @JARVIS", "▁JA V IS @JARVIS") +
                listOf("▁COMP U TER @COMPUTER", "▁COM P U TER @COMPUTER", "▁COMP U T ER @COMPUTER", "▁COMP Y U TER @COMPUTER")
        }.joinToString("/"),
    )
    workDir.set(layout.buildDirectory.dir("sherpa-cache"))
    jniDir.set(layout.buildDirectory.dir("generated/sherpa/jniLibs"))
    srcDir.set(layout.buildDirectory.dir("generated/sherpa/kotlin"))
    assetsDir.set(layout.buildDirectory.dir("generated/sherpa/assets"))
}

val syncStoreAssets = tasks.register<SyncStoreAssets>("syncStoreAssets") {
    storeDir.set(rootProject.layout.projectDirectory.dir("store"))
    outputDir.set(layout.buildDirectory.dir("generated/storeAssets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.java?.addGeneratedSourceDirectory(prepareSherpaOnnx, PrepareSherpaOnnx::srcDir)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(prepareSherpaOnnx, PrepareSherpaOnnx::jniDir)
        variant.sources.assets?.addGeneratedSourceDirectory(syncStoreAssets, SyncStoreAssets::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(prepareSherpaOnnx, PrepareSherpaOnnx::assetsDir)
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    // Vollständiger Material-Icon-Satz (abgerundeter Stil). R8 entfernt in Release-Builds alle ungenutzten Icons.
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Anwesenheitserkennung (App-Starter-Konnektor): CameraX – ausgewertet werden nur Helligkeitswerte, nichts wird gespeichert.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view) // Aethers eigene Kamera (Live-Vorschau)

    // Stimmpakete von sherpa-onnx sind .tar.bz2-Archive.
    implementation(libs.commons.compress)

    // Lokale Bildersuche: TensorFlow Lite (läuft komplett auf dem Gerät, keine Telemetrie).
    implementation(libs.litert)
    // Texterkennung für den Kamera-Konnektor („Was steht da?“) – Modell in der App, offline
    implementation(libs.mlkit.text.recognition)
    // Offline-Bildanalyse (Fallback ohne Internet): gebündelte Modelle, je nur bei Bedarf geladen.
    implementation(libs.mlkit.image.labeling)
    implementation(libs.mlkit.barcode.scanning)
    // 0.9: Offline-Übersetzung (Sprachpakete werden erst bei Bedarf geladen), QR-Code fürs Gäste-WLAN, SSH für die PC-Remote.
    implementation(libs.mlkit.translate)
    implementation(libs.zxing.core)
    implementation(libs.jsch)

    // Lokale KI: MediaPipe LLM Inference (Modelle werden erst bei Bedarf heruntergeladen, laufen komplett auf dem Gerät).
    implementation(libs.mediapipe.tasks.genai)

    // Internetradio & „Läuft gerade“: Media3 (Wiedergabe, Sperrbildschirm-Steuerung, Medientasten).
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)

    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
}
