# Preserve GeckoView classes and JNI entry points
-keep class org.mozilla.gecko.** { *; }
-keep class org.mozilla.geckoview.** { *; }
-dontwarn org.mozilla.gecko.**
-dontwarn org.mozilla.geckoview.**

# Preserve Kotlin metadata annotations used by AndroidX / reflection if needed
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
