package com.traverse.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import app.cash.sqldelight.driver.native.inMemoryDriver
import com.traverse.domain.model.Ride
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import com.traverse.storage.db.hk.HealthKitDatabase
import com.traverse.storage.db.main.MainDatabase
import kotlinx.serialization.json.Json

class IosAtlasStorage @Throws(Exception::class) constructor(mainPath: String, hkPath: String, cachePath: String) {
    private val drivers = mutableListOf<NativeSqliteDriver>()
    private val cacheDb: UnlockedHexCacheDatabase
    private val repository: StorageRepository

    init {
        try {
            val main = open(MainDatabase.Schema, mainPath).also(drivers::add)
            val hk = open(HealthKitDatabase.Schema, hkPath).also(drivers::add)
            val cache = open(UnlockedHexCacheDatabase.Schema, cachePath).also(drivers::add)
            cacheDb = UnlockedHexCacheDatabase(cache)
            repository = StorageRepository(MainDatabase(main), HealthKitDatabase(hk), cacheDb)
            repository.rebuildUnlockedHexesBlocking()
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    @Throws(Exception::class)
    fun unlockedCellIds(): List<Long> = cacheDb.unlockedHexCacheDatabaseQueries.selectUnlockedCellIds().executeAsList()

    @Throws(Exception::class)
    fun importHealthKitRide(json: String): Int =
        repository.importHealthKitRide(Json.decodeFromString<Ride>(json))?.size ?: -1

    @Throws(Exception::class)
    fun restoreMainSnapshot(snapshotPath: String): Int =
        open(MainDatabase.Schema, snapshotPath).using { snapshot ->
            inMemoryDriver(HealthKitDatabase.Schema).using { hk ->
                inMemoryDriver(UnlockedHexCacheDatabase.Schema).using { cache ->
                    repository.mergeMainSnapshot(StorageRepository(MainDatabase(snapshot), HealthKitDatabase(hk), UnlockedHexCacheDatabase(cache)))
                }
            }
        }

    fun close() {
        drivers.asReversed().forEach { it.close() }
        drivers.clear()
    }

    private fun open(schema: SqlSchema<QueryResult.Value<Unit>>, path: String): NativeSqliteDriver {
        require(path.startsWith('/') && path.substringAfterLast('/').isNotEmpty())
        return NativeSqliteDriver(schema, path.substringAfterLast('/'), onConfiguration = {
            it.copy(extendedConfig = it.extendedConfig.copy(basePath = path.substringBeforeLast('/'), foreignKeyConstraints = true))
        })
    }
}


private inline fun <T> NativeSqliteDriver.using(block: (NativeSqliteDriver) -> T): T =
    try { block(this) } finally { close() }
