# Firestore maps documents via reflection on these model classes.
-keep class com.onsite.app.data.remote.model.** { *; }
-keepattributes Signature, *Annotation*
# MapLibre
-keep class org.maplibre.** { *; }
-dontwarn org.maplibre.**
# Crashlytics: keep line numbers for readable stack traces
-keepattributes SourceFile,LineNumberTable
