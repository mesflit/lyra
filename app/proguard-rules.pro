# Aggressive R8 optimization for ultra-small APK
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

# Preserve WebView JavascriptInterface bridge class & methods
-keepattributes JavascriptInterface
-keepattributes *Annotation*
-keep public class com.mesflit.lyra.ui.MainActivity$LyraJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Android entry points declared in AndroidManifest.xml
-keep public class com.mesflit.lyra.LyraApp
-keep public class com.mesflit.lyra.ui.MainActivity
-keep public class com.mesflit.lyra.ui.SettingsActivity
-keep public class com.mesflit.lyra.ui.AboutActivity
-keep public class com.mesflit.lyra.media.MediaPlaybackService
