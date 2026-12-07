package com.traverse.storage.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Deterministic JVM `.zip` codec backed by `java.util.zip` with strict zip-slip and
 * decompression-bomb guards (ADR-003 §2.1 & §2.4).
 */
class JvmZipArchiveCodec : ZipArchiveCodec {
    override fun encode(entries: Map<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zos ->
            for (name in entries.keys.sorted()) {
                ZipEntryValidator.validateEntryPath(name)
                val entry = ZipEntry(name).apply {
                    // Fixed timestamp guarantees deterministic archive bytes for identical input.
                    time = 0L
                }
                zos.putNextEntry(entry)
                zos.write(entries.getValue(name))
                zos.closeEntry()
            }
        }
        return output.toByteArray()
    }

    override fun decode(zipBytes: ByteArray): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        var entryCount = 0
        var totalUncompressed = 0L
        val buffer = ByteArray(8_192)

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount += 1
                if (entryCount > ZipEntryValidator.MAX_ENTRY_COUNT) {
                    throw AtlasBackupSecurityException(
                        "ZIP archive exceeds maximum entry count (${ZipEntryValidator.MAX_ENTRY_COUNT})",
                    )
                }

                ZipEntryValidator.validateEntryPath(entry.name)
                if (entry.isDirectory) {
                    throw AtlasBackupSecurityException("Directory entries are not permitted in Atlas Backup: '${entry.name}'")
                }
                if (entry.name in result) {
                    throw AtlasBackupSecurityException("Duplicate ZIP entry is forbidden: '${entry.name}'")
                }

                val entryOut = ByteArrayOutputStream()
                var entryBytes = 0L
                while (true) {
                    val read = zis.read(buffer)
                    if (read <= 0) break
                    entryBytes += read
                    totalUncompressed += read
                    if (entryBytes > ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES) {
                        throw AtlasBackupSecurityException(
                            "ZIP entry '${entry.name}' exceeds single-entry decompression cap",
                        )
                    }
                    if (totalUncompressed > ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES) {
                        throw AtlasBackupSecurityException(
                            "ZIP archive exceeds total uncompressed size cap",
                        )
                    }
                    if (totalUncompressed > MIN_RATIO_CHECK_BYTES &&
                        zipBytes.isNotEmpty() &&
                        totalUncompressed > zipBytes.size.toLong() * MAX_COMPRESSION_RATIO
                    ) {
                        throw AtlasBackupSecurityException(
                            "ZIP archive exceeds maximum compression ratio (${MAX_COMPRESSION_RATIO}:1)",
                        )
                    }
                    entryOut.write(buffer, 0, read)
                }
                zis.closeEntry()
                result[entry.name] = entryOut.toByteArray()
            }
        }
        return result
    }

    companion object {
        private const val MAX_COMPRESSION_RATIO: Long = 100L
        private const val MIN_RATIO_CHECK_BYTES: Long = 1_048_576L
    }
}
