package com.traverse.storage

import com.traverse.domain.StoragePort

/**
 * Layer-2 storage scaffold (ADR-003: dual SQLite main.sqlite + isolated hk.sqlite).
 */
public class InMemorySmokeStoragePort : StoragePort {
    override suspend fun countUnlockedHexes(): Int = 0
}
