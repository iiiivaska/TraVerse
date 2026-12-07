# Preserve generated token classes, Compose theme provider, and Tier A components across R8 minification.
-keep class com.traverse.designsystem.generated.** { *; }
-keep class com.traverse.designsystem.components.** { *; }
-keep class com.traverse.designsystem.TvSurfaceMode { *; }
-keep class com.traverse.designsystem.TvGlassSurfaceRecipe { *; }
