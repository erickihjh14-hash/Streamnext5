# Keep WebView JS interfaces and Media3 reflection targets
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Preserve Firestore data models used via DocumentSnapshot.toObject()
-keep class com.streamnext.app.data.model.** { *; }

# Preserve Jsoup, OkHttp, and Media3 dynamic classes
-dontwarn org.jsoup.nodes.**
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class androidx.media3.exoplayer.video.VideoFrameReleaseHelper { *; }
-keep class androidx.media3.effect.** { *; }

# Preserve Rhino JS sandbox
-dontwarn org.mozilla.javascript.**
-keep class org.mozilla.javascript.** { *; }
