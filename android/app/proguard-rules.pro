-keepattributes *Annotation*,InnerClasses,Signature
# Called from the ebook page by name.
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
-keep class io.legere.pdfiumandroid.** { *; }
-keep class io.socket.** { *; }
-dontwarn org.json.**
-dontwarn org.slf4j.**
# ML Kit finds its parts by name and creates them without arguments. Its own rules keep the classes, but not that constructor.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
