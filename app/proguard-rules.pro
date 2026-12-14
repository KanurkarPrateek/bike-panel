# The display page calls these through window.Android.
-keepclassmembers class dev.bikepanel.MainActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
