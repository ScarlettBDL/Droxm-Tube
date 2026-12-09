# OkHttp/Okio detectan la plataforma por reflexión; sin esto R8 puede quitarlas.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keep class okhttp3.internal.platform.** { *; }
-keep class org.conscrypt.** { *; }
-keep class org.bouncycastle.** { *; }
-keep class org.openjsse.** { *; }

# El puente JS de PoToken se llama por nombre desde el WebView.
-keepclassmembers class com.droxm.tube.data.PoToken$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Igual el puente del solver de firmas.
-keepclassmembers class com.droxm.tube.data.Solver$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
