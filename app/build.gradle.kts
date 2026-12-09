import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.aether.home"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aether.home"
        minSdk = 26
        // Hinweis: Ab targetSdk 36 ignoriert Android 16 auf großen Displays (sw >= 600dp)
        // Orientierungs-Sperren. Siehe README, Abschnitt "Landscape-Lock".
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            // R8 + Ressourcen-Shrinking: kleinere APK, schnellerer Start, mehr RAM für On-Device-KI.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // PLATZHALTER: eigene Signing-Config für Releases hinterlegen.
            signingConfig = signingConfigs.getByName("debug")
        }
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
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    // Nur der kleine Core-Icon-Satz – "material-icons-extended" (~30 MB) bewusst NICHT.
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    // PLATZHALTER – externe KI-/Audio-Libraries (erst bei Bedarf aktivieren):
    // implementation(files("libs/sherpa-onnx.aar"))                       // neuronale TTS (Piper/VITS) + Keyword-Spotting
    // implementation("com.google.mediapipe:tasks-genai:<version>")       // lokales LLM (MediaPipe LLM Inference)
    // implementation("com.google.mediapipe:tasks-text:<version>")        // On-Device-Textklassifikation (Toxizität)

    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
}
