# Keep the JavaScript bridge: R8 must not rename or strip @JavascriptInterface methods.
-keepclassmembers class com.example.aichat.bridge.NativeBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*, JavascriptInterface

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**

# Room entities are accessed through generated code only.
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# Tink (used by androidx.security:security-crypto) references annotations that
# are not on the runtime classpath.
-dontwarn com.google.errorprone.annotations.**
