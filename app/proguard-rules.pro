# Musify Release ProGuard / R8 Keep Rules

# Keep all model classes & Gson-serialized data classes across packages
-keep class com.ajayrajesh.musify.model.** { *; }
-keep class com.ajayrajesh.musify.data.**$* { *; }
-keep class com.ajayrajesh.musify.player.SavedPlaybackSession { *; }
-keep class com.ajayrajesh.musify.security.LocalCrashReport { *; }
-keep class com.ajayrajesh.musify.audio.reconstruction.InstalledModelInfo { *; }
-keep class com.ajayrajesh.musify.data.DevNotification { *; }

# Gson generic signatures and annotations
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# OkHttp3 & Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**

# Media3 / ExoPlayer & NewPipeExtractor
-keep class androidx.media3.** { *; }
-dontwarn org.schabi.newpipe.**
-keep class org.schabi.newpipe.** { *; }

# LiteRT / TensorFlow Lite JNI
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.litert.**

# Keep Kotlin Metadata for reflection/Compose
-keep class kotlin.Metadata { *; }
