package com.traverse.adapters.observability

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

actual fun createPlatformLock(): PlatformLock = object : PlatformLock {
    private val delegate = ReentrantLock()

    override fun lock() = delegate.lock()

    override fun unlock() = delegate.unlock()
}

// INVARIANT: ADR-006 §4.1–§4.3 — single dedicated daemon consumer thread; producer threads never block on disk/network I/O.
actual fun createDefaultDrainDispatcher(): DrainDispatcher {
    val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "traverse-obs-drainer").apply { isDaemon = true }
    }
    return DrainDispatcher { task ->
        executor.execute(task)
    }
}

object JvmMonotonicClock : MonotonicClock {
    override fun nowNanos(): Long = System.nanoTime().coerceAtLeast(0L)
}

object JvmDiagnosticZipCodec : DiagnosticZipCodec {
    override fun encode(entries: Map<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zos ->
            for (name in entries.keys.sorted()) {
                val entry = ZipEntry(name).apply { time = 0L }
                zos.putNextEntry(entry)
                zos.write(entries.getValue(name))
                zos.closeEntry()
            }
        }
        return output.toByteArray()
    }
}

class JvmDiagnosticFileSystem(
    private val directory: File,
) : DiagnosticFileSystem {
    override fun freeSpaceBytes(): Long {
        directory.mkdirs()
        return directory.usableSpace
    }

    override fun listDiagnosticFiles(): List<DiagnosticFileEntry> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles()
            ?.filter { it.isFile }
            ?.map { DiagnosticFileEntry(it.name, it.length(), it.lastModified()) }
            ?: emptyList()
    }

    override fun writeFile(name: String, bytes: ByteArray): Boolean {
        val safeName = sanitizeName(name) ?: return false
        directory.mkdirs()
        val target = File(directory, safeName)
        target.writeBytes(bytes)
        return true
    }

    override fun readFile(name: String): ByteArray? {
        val safeName = sanitizeName(name) ?: return null
        val target = File(directory, safeName)
        return if (target.isFile) target.readBytes() else null
    }

    override fun deleteFile(name: String): Boolean {
        val safeName = sanitizeName(name) ?: return false
        val target = File(directory, safeName)
        return if (target.exists()) target.delete() else false
    }

    private fun sanitizeName(name: String): String? {
        if (name.isBlank() || '/' in name || '\\' in name || ".." in name || '\u0000' in name) return null
        return name
    }
}
