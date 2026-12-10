# Aether Home – R8-Regeln

# sherpa-onnx (neuronale Stimmen) liest Konfigurationsfelder per JNI über ihre Namen -> nichts umbenennen/entfernen.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# TensorFlow Lite (lokale Bildersuche): JNI-Klassen erhalten; GPU-Delegate wird nicht genutzt.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.gpu.**

# commons-compress: optionale Kompressionsformate, die Aether nicht nutzt.
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn org.osgi.**
-dontwarn javax.annotation.**

# kotlinx.serialization bringt eigene Regeln mit. Unsere @Serializable-Klassen zur Sicherheit erhalten:
-keep,includedescriptorclasses class com.aether.home.**$$serializer { *; }
-keepclassmembers class com.aether.home.** { *** Companion; }
-keepclasseswithmembers class com.aether.home.** { kotlinx.serialization.KSerializer serializer(...); }

# Lokale KI (MediaPipe LLM Inference): JNI greift per Reflexion auf diese Klassen zu.
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.protobuf.**
-dontwarn com.google.auto.value.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**

# llama.cpp-Brücke (JNI): Klassen- und Methodennamen müssen erhalten bleiben.
-keep class com.aether.home.ai.LlamaNative { *; }
-keep interface com.aether.home.ai.LlamaNative$TokenListener { *; }
-keep class * implements com.aether.home.ai.LlamaNative$TokenListener { void onBytes(byte[]); }
