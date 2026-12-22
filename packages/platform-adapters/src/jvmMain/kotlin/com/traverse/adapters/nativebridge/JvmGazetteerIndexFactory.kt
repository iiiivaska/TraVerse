package com.traverse.adapters.nativebridge

import com.traverse.domain.ports.RedactorPort
import java.io.File

object JvmGazetteerIndexFactory {
    fun create(
        bridge: NativeGazetteerBridge,
        redactor: RedactorPort,
        onDiagnostic: ((String) -> Unit)? = null,
    ): NativeGazetteerBuilder = NativeGazetteerBuilder(
        bridge = bridge,
        fileReader = { path ->
            val f = File(path)
            if (f.isFile && f.canRead()) runCatching { f.readBytes() }.getOrNull() else null
        },
        fileExists = { path -> File(path).isFile },
        redactor = redactor,
        onDiagnostic = onDiagnostic,
    )
}
