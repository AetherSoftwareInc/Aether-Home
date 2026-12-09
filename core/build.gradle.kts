import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Reines Kotlin/JVM-Modul ohne Android-Abhängigkeiten:
// Moderation, Wake-Word-Matching, Energieprofile, Bildschirmschoner-Rotation, TTS-Textaufbereitung.
// Vorteil: schnell, auf dem Desktop unit-testbar und ohne Emulator verifizierbar.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation(libs.junit)
}
