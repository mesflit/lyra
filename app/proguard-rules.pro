# Aggressive R8 optimization for ultra-small zero-WebView APK
-optimizationpasses 5
-allowaccessmodification
-repackageclasses 'l'

# Strip debug logs in release
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}

# Keep Android entry points declared in AndroidManifest.xml
-keep public class com.mesflit.lyra.LyraApp
-keep public class com.mesflit.lyra.ui.MainActivity
-keep public class com.mesflit.lyra.ui.PlayerActivity
-keep public class com.mesflit.lyra.ui.ShortsActivity
-keep public class com.mesflit.lyra.ui.AccountActivity
-keep public class com.mesflit.lyra.ui.GoogleSignInActivity
-keep public class com.mesflit.lyra.ui.SettingsActivity
-keep public class com.mesflit.lyra.ui.AboutActivity
-keep public class com.mesflit.lyra.player.MediaPlaybackService

# Keep @JavascriptInterface callbacks for offscreen BotGuard & EJS solver
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Media3 ExoPlayer reflection-safe rules
-dontwarn androidx.media3.**
-dontwarn com.google.common.**
-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.**
-dontwarn javax.annotation.**

