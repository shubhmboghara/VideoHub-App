# VideoHub ProGuard / R8 keep rules for release builds

# Preserve line numbers for crash diagnostics
-keepattributes SourceFile,LineNumberTable

# NewPipeExtractor & Rhino JS engine (reflection-heavy stream signature decoding)
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.schabi.newpipe.extractor.**

# Media3 / ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Room entities and DAOs
-keep class com.videhub.data.entity.** { *; }
-keep class com.videhub.data.AppDatabase { *; }

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
