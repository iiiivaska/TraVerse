# Preserve generated token classes and Compose theme provider across R8 minification.
-keep class com.traverse.designsystem.generated.** { *; }
-keep class com.traverse.designsystem.TvSurfaceMode { *; }
-keep class com.traverse.designsystem.TvGlassSurfaceRecipe { *; }
