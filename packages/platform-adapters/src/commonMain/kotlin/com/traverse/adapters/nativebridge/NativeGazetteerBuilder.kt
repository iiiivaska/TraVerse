package com.traverse.adapters.nativebridge

import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.search.GazetteerEntry
import com.traverse.domain.search.OfflineGazetteerParser

enum class TvGazetteerStatus(val code: Int) {
    OK(0),
    ERR_INVALID_ARG(1),
    ERR_IO(2),
    ERR_FORMAT(3),
    ERR_DECOMPRESS(4),
    ERR_OOM(5),
    ERR_UNSUPPORTED(6),
    ;

    companion object {
        fun fromCode(code: Int): TvGazetteerStatus =
            entries.firstOrNull { it.code == code } ?: ERR_IO
    }
}

data class GazetteerBuildStats(
    val tilesScanned: Int,
    val entriesWritten: Int,
    val elapsedMs: Long,
) {
    init {
        require(tilesScanned >= 0) { "tilesScanned must be non-negative" }
        require(entriesWritten >= 0) { "entriesWritten must be non-negative" }
        require(elapsedMs >= 0L) { "elapsedMs must be non-negative" }
    }
}

data class NativeGazetteerBuildOutcome(
    val status: TvGazetteerStatus,
    val stats: GazetteerBuildStats = GazetteerBuildStats(0, 0, 0L),
)

interface NativeGazetteerBridge {
    fun buildFromPmtiles(
        pmtilesPath: String,
        outputBinPath: String,
    ): NativeGazetteerBuildOutcome
}

interface GazetteerIndexPort {
    suspend fun buildFromPmtiles(
        pmtilesPath: String,
        outputBinPath: String,
    ): GazetteerBuildStats?

    suspend fun ensureBuilt(
        packDir: String,
        pmtilesPath: String,
    ): GazetteerBuildStats?

    suspend fun loadEntries(packDir: String): List<GazetteerEntry>
}

class NativeGazetteerBuilder(
    private val bridge: NativeGazetteerBridge,
    private val fileReader: (String) -> ByteArray?,
    private val fileExists: (String) -> Boolean,
    private val redactor: RedactorPort,
    private val onDiagnostic: ((String) -> Unit)? = null,
) : GazetteerIndexPort {

    override suspend fun buildFromPmtiles(
        pmtilesPath: String,
        outputBinPath: String,
    ): GazetteerBuildStats? {
        if (pmtilesPath.isBlank() || outputBinPath.isBlank()) {
            emitDiagnostic("Gazetteer build rejected: blank path")
            return null
        }
        val outcome = bridge.buildFromPmtiles(pmtilesPath = pmtilesPath, outputBinPath = outputBinPath)
        if (outcome.status != TvGazetteerStatus.OK) {
            emitDiagnostic("Gazetteer build failed: status=${outcome.status}")
            return null
        }
        return outcome.stats
    }

    override suspend fun ensureBuilt(
        packDir: String,
        pmtilesPath: String,
    ): GazetteerBuildStats? {
        if (packDir.isBlank() || pmtilesPath.isBlank()) {
            emitDiagnostic("Gazetteer ensureBuilt rejected: blank path")
            return null
        }
        val binPath = gazetteerBinPath(packDir)
        if (fileExists(binPath)) {
            val existing = fileReader(binPath)
            if (existing != null) {
                val parsed = OfflineGazetteerParser.parse(existing)
                if (parsed.isNotEmpty()) {
                    return GazetteerBuildStats(
                        tilesScanned = 0,
                        entriesWritten = parsed.size,
                        elapsedMs = 0L,
                    )
                }
            }
        }
        return buildFromPmtiles(pmtilesPath = pmtilesPath, outputBinPath = binPath)
    }

    override suspend fun loadEntries(packDir: String): List<GazetteerEntry> {
        if (packDir.isBlank()) return emptyList()
        val binPath = gazetteerBinPath(packDir)
        val bytes = fileReader(binPath) ?: return emptyList()
        return OfflineGazetteerParser.parse(bytes)
    }

    private fun emitDiagnostic(message: String) {
        onDiagnostic?.invoke(redactor.redactMessage(message))
    }

    companion object {
        const val GAZETTEER_FILENAME: String = "gazetteer_v1.bin"

        fun gazetteerBinPath(packDir: String): String {
            val trimmed = packDir.trimEnd('/', '\\')
            return "$trimmed/$GAZETTEER_FILENAME"
        }
    }
}
