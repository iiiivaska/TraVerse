package com.traverse.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import com.traverse.storage.db.hk.HealthKitDatabase
import com.traverse.storage.db.main.MainDatabase
import java.util.Properties

/** Holds the three physically isolated SQLite drivers (`main.sqlite`, `hk.sqlite`, `unlocked_hexes.sqlite`). */
data class JvmStorageBundle(
    val mainDriver: SqlDriver,
    val hkDriver: SqlDriver,
    val cacheDriver: SqlDriver,
    val mainDb: MainDatabase,
    val hkDb: HealthKitDatabase,
    val cacheDb: UnlockedHexCacheDatabase,
    val repository: StorageRepository,
) : AutoCloseable {
    override fun close() {
        mainDriver.close()
        hkDriver.close()
        cacheDriver.close()
    }
}

/** Factory creating three strictly isolated real SQLite databases for JVM runtime and integration tests. */
object JvmStorageFactory {
    fun createInMemory(): JvmStorageBundle =
        create(
            mainUrl = JdbcSqliteDriver.IN_MEMORY,
            hkUrl = JdbcSqliteDriver.IN_MEMORY,
            cacheUrl = JdbcSqliteDriver.IN_MEMORY,
        )

    fun create(
        mainUrl: String,
        hkUrl: String,
        cacheUrl: String,
    ): JvmStorageBundle {
        val props = Properties().apply { put("foreign_keys", "true") }

        val mainDriver = JdbcSqliteDriver(mainUrl, props)
        initializeOrMigrate(mainDriver, MainDatabase.Schema)
        val mainDb = MainDatabase(mainDriver)

        val hkDriver = JdbcSqliteDriver(hkUrl, props)
        initializeOrMigrate(hkDriver, HealthKitDatabase.Schema)
        val hkDb = HealthKitDatabase(hkDriver)

        val cacheDriver = JdbcSqliteDriver(cacheUrl, props)
        initializeOrMigrate(cacheDriver, UnlockedHexCacheDatabase.Schema)
        val cacheDb = UnlockedHexCacheDatabase(cacheDriver)

        val repository = StorageRepository(
            mainDb = mainDb,
            hkDb = hkDb,
            cacheDb = cacheDb,
        )
        return JvmStorageBundle(
            mainDriver = mainDriver,
            hkDriver = hkDriver,
            cacheDriver = cacheDriver,
            mainDb = mainDb,
            hkDb = hkDb,
            cacheDb = cacheDb,
            repository = repository,
        )
    }

    private fun initializeOrMigrate(
        driver: SqlDriver,
        schema: SqlSchema<QueryResult.Value<Unit>>,
    ) {
        val currentVersion = driver.executeQuery(
            identifier = null,
            sql = "PRAGMA user_version;",
            mapper = { cursor ->
                val version = if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L
                QueryResult.Value(version)
            },
            parameters = 0,
        ).value

        when {
            currentVersion == 0L -> {
                schema.create(driver)
                driver.execute(null, "PRAGMA user_version = ${schema.version};", 0)
            }

            currentVersion < schema.version -> {
                schema.migrate(driver, currentVersion, schema.version)
                driver.execute(null, "PRAGMA user_version = ${schema.version};", 0)
            }
        }
    }
}
