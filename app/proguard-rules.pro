# The app has no reflection-based model layer or native plugins.
# Keep the Activity entry point explicit for predictable shrinking.
-keep class com.example.repostcleaner.MainActivity { *; }
-keepattributes *Annotation*,InnerClasses,EnclosingMethod
