# Regole R8 per la release.

# Assistente (LiteRT-LM 0.21): l'AAR non porta regole sue, ma il codice nativo (JNI) cerca per nome
# classi, campi e metodi Kotlin (callback dei messaggi, configurazioni, eccezioni). Se R8 li
# rinomina o li toglie, il modello non si carica o l'app si chiude alla prima risposta.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
-dontwarn com.google.ai.edge.litert.**
