package com.traverse.app.di

import com.traverse.presentation.imports.ImportCheckpoint
import com.traverse.presentation.imports.ImportCheckpointStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// INVARIANT: ADR-003 §2.4 — persist (archive_hash, entry_path) bulk import checkpoints across process restarts.
class FileImportCheckpointStore(
    private val file: File,
) : ImportCheckpointStore {
    private val mutex = Mutex()

    override suspend fun loadCompletedCheckpoints(): Set<ImportCheckpoint> = mutex.withLock {
        readLocked()
    }

    override suspend fun recordCheckpoint(checkpoint: ImportCheckpoint) = mutex.withLock {
        val current = readLocked().toMutableSet()
        if (current.add(checkpoint)) {
            writeAtomicLocked(current)
        }
    }

    override suspend fun clearCheckpoints() = mutex.withLock {
        if (file.exists()) {
            file.delete()
        }
    }

    private fun readLocked(): Set<ImportCheckpoint> {
        if (!file.isFile) return emptySet()
        val result = LinkedHashSet<ImportCheckpoint>()
        file.forEachLine(Charsets.UTF_8) { line ->
            val sep = line.indexOf('\t')
            if (sep > 0 && sep < line.lastIndex) {
                val hash = unescape(line.substring(0, sep))
                val entry = unescape(line.substring(sep + 1))
                if (hash.isNotEmpty() && entry.isNotEmpty()) {
                    result.add(ImportCheckpoint(archiveHash = hash, entryPath = entry))
                }
            }
        }
        return result
    }

    private fun writeAtomicLocked(checkpoints: Set<ImportCheckpoint>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            val writer = fos.bufferedWriter(Charsets.UTF_8)
            for (cp in checkpoints) {
                writer.write(escape(cp.archiveHash))
                writer.write('\t'.code)
                writer.write(escape(cp.entryPath))
                writer.write('\n'.code)
            }
            writer.flush()
            fos.fd.sync()
        }
        try {
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun escape(raw: String): String =
        raw.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

    private fun unescape(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (raw[i + 1]) {
                    '\\' -> sb.append('\\')
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    else -> sb.append(raw[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i += 1
            }
        }
        return sb.toString()
    }
}
