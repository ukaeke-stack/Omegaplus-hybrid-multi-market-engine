# OMEGAPLUS HYBRID release R8 / ProGuard rules

# Preserve line numbers for crash stack traces
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Kotlin metadata & coroutines
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# Retrofit & OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}

# Moshi
-keepclassmembers class * {
    @com.squareup.moshi.* <fields>;
}

# Room Database & Migrations
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep class com.example.data.room.** { *; }

# Keep WorkManager workers invoked via reflection
-keep class com.example.worker.** {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Strip debug logs in minified release builds
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
