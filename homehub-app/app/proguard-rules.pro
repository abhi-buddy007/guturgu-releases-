# Keep app models, Media3, LibVLC, ZXing, and OkHttp
-keep class com.homehub.app.** { *; }
-keep class org.videolan.** { *; }
-dontwarn org.videolan.**
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-keep class com.google.zxing.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
