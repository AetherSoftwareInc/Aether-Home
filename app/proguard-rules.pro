# Aether Home – R8-Regeln
# Die App nutzt keine Reflection-basierten Serializer, daher sind kaum Regeln nötig.

# PLATZHALTER: sherpa-onnx nutzt JNI – Klassen/Felder müssen erhalten bleiben.
#-keep class com.k2fsa.sherpa.onnx.** { *; }

# PLATZHALTER: MediaPipe Tasks (falls eingebunden)
#-keep class com.google.mediapipe.** { *; }
#-dontwarn com.google.mediapipe.**
