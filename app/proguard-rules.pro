# Rules on top of proguard-android-optimize.txt.

# No crash reporting reads a mapping file, so keep class and method names readable in stack traces.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# The app calls nothing by reflection today. If it ever adds addJavascriptInterface, the page calls
# these methods by name, so R8 must not remove or rename them.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
