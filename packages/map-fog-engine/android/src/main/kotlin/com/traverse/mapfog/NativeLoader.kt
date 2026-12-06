package com.traverse.mapfog

/**
 * Loads the isolated Android OpenGL ES adapter (`libtraverse_mapfog_gl.so`) and
 * resolves the CPU `fog-prep` native library name for standalone vs. unified mode.
 */
public object NativeLoader {
    public const val GL_ADAPTER_LIBRARY_NAME: String = "traverse_mapfog_gl"
    public const val STANDALONE_FOG_PREP_LIBRARY_NAME: String = "traverse_fog_prep"
    public const val UNIFIED_CORE_LIBRARY_NAME: String = "traverse_native_core"

    @Volatile
    private var fogPrepLibraryName: String = STANDALONE_FOG_PREP_LIBRARY_NAME

    public fun configure(unifiedNative: Boolean) {
        fogPrepLibraryName =
            if (unifiedNative) UNIFIED_CORE_LIBRARY_NAME else STANDALONE_FOG_PREP_LIBRARY_NAME
    }

    public fun fogPrepLibrary(): String = fogPrepLibraryName
}
