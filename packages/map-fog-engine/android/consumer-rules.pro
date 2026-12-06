# Keep MapFogEngine JNI & GL adapter hooks under R8 minification
-keep class com.traverse.mapfog.NativeLoader { *; }
-keepclasseswithmembernames,includedescriptorclasses class com.traverse.mapfog.** {
    native <methods>;
}
