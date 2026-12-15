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

# Plan de pulido final: modelos que serializan/deserializan JSON o XML y
# entidades de Room/Firestore. Sin estas reglas, R8 renombra sus campos y
# la deserialización (org.json manual, Moshi/Gson vía Firestore, Room)
# devuelve objetos con campos vacíos en release.
-keep class com.streamnext.app.data.room.** { *; }
-keep class com.streamnext.app.data.addons.** { *; }
-keep class com.streamnext.app.features.GitHubUpdateChecker** { *; }
-keep class com.streamnext.app.features.SubscriptionPlan { *; }
-keep class com.streamnext.app.features.SubscriptionState { *; }
-keep class com.streamnext.app.features.XmltvParser** { *; }
-keepattributes Signature, InnerClasses, EnclosingMethod
