import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Reines Kotlin/JVM-Modul ohne Android-Abhängigkeiten:
// Moderation, Wake-Word-Matching, Energieprofile, Bildschirmschoner-Rotation, TTS-Textaufbereitung,
// Konnektor-Manifeste, Store-Suche, Befehlserkennung, Update-Logik, Anwesenheitserkennung.
// Vorteil: schnell, auf dem Desktop unit-testbar und ohne Emulator verifizierbar.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

// Die Tests prüfen auch die echten Store-Manifeste im Ordner /store.
tasks.test {
    systemProperty("aether.storeDir", rootProject.file("store").absolutePath)
    inputs.dir(rootProject.file("store"))
}
