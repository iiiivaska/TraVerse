package com.traverse.storage

import app.cash.sqldelight.db.QueryResult
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.Bike
import com.traverse.domain.model.HexId
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.storage.backup.AtlasBackupManifest
import com.traverse.storage.backup.AtlasBackupSecurityException
import com.traverse.storage.backup.AtlasBackupService
import com.traverse.storage.backup.JvmZipArchiveCodec
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SavedRoutesAndBackupV3Test {
    private val rng = Random(20262103)
    private val codec = JvmZipArchiveCodec()
    private val riderId = UuidV7.generate(1_765_000_000_000L, rng)
    private val startCell = HexId(0x881f1d4a89fffffL)
    private val res7Cell = HexId(0x871f1d4a8ffffffL)

    private fun id(ts: Long): UuidV7 = UuidV7.generate(ts, rng)

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun rawZip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.encodeToByteArray())
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun sampleRoute(
        id: String = id(1_765_001_000_000L).value,
        title: String = "Krylatskoye Gravel Loop",
        regionPackId: String = "ru-mow-moscow",
        encodedPolyline6: String = "y~_tI_~cdF_pR~qS",
        waypointsJson: String = """[{"lat":55.7558,"lon":37.6173},{"lat":55.7620,"lon":37.4300}]""",
        distanceMeters: Double = 32_450.0,
        elevationGainMeters: Double = 380.0,
        estimatedMinutes: Int = 94,
        bikeProfile: String = "GRAVEL",
        roadPreference: String = "QUIET_ROADS",
        routeOptimization: String = "MAX_NEW_HEXES",
        isLoop: Boolean = true,
        isFavorite: Boolean = false,
        sourceKind: String = SavedRouteRecord.SOURCE_USER_PLANNED,
        createdAtMs: Long = 1_765_001_000_000L,
        lastUsedAtMs: Long = createdAtMs,
    ): SavedRouteRecord = SavedRouteRecord(
        id = id,
        title = title,
        regionPackId = regionPackId,
        encodedPolyline6 = encodedPolyline6,
        waypointsJson = waypointsJson,
        distanceMeters = distanceMeters,
        elevationGainMeters = elevationGainMeters,
        estimatedMinutes = estimatedMinutes,
        bikeProfile = bikeProfile,
        roadPreference = roadPreference,
        routeOptimization = routeOptimization,
        isLoop = isLoop,
        isFavorite = isFavorite,
        sourceKind = sourceKind,
        createdAtMs = createdAtMs,
        lastUsedAtMs = lastUsedAtMs,
    )

    private fun sampleRide(
        provider: SourceProvider,
        startMs: Long,
        bikeId: UuidV7? = null,
        title: String? = "Initial Title",
        distanceMeters: Double = 14_200.0,
    ): Ride {
        val rideId = id(startMs)
        return Ride(
            id = rideId,
            riderId = riderId,
            bikeId = bikeId,
            title = title,
            startedAtMs = startMs,
            endedAtMs = startMs + 2_400_000L,
            distanceMeters = distanceMeters,
            startH3Res8 = startCell,
            unlockedHexIds = setOf(HexId(0x8a1f1d48a4b7fffL)),
            res7FilterHexIds = setOf(res7Cell),
            track = Track(
                id = id(startMs + 1L),
                rideId = rideId,
                segments = listOf(
                    TrackSegment(
                        index = 0,
                        points = listOf(
                            TrackPoint(55.7512, 37.6184, startMs, altitudeMeters = 145.0),
                            TrackPoint(55.7610, 37.6280, startMs + 2_400_000L, altitudeMeters = 160.0),
                        ),
                    ),
                ),
            ),
            provenance = RideProvenance(
                sourceProvider = provider,
                externalSourceBundleId = if (provider.isHealthKit) "com.apple.health" else null,
            ),
        )
    }

    @Test
    fun liveMigrationFromV2DatabaseUpgradesToV3PreservesDataAndSupportsSavedRoutes() = runTest {
        val v2SchemaDb = Paths.get("src/commonMain/sqldelight/main/databases/2.db")
        assertTrue(Files.exists(v2SchemaDb), "Expected checked-in 2.db at $v2SchemaDb")

        val tmpDir = Files.createTempDirectory("traverse-sqldelight-v2-to-v3")
        try {
            val mainDbFile = tmpDir.resolve("main.sqlite")
            Files.copy(v2SchemaDb, mainDbFile, StandardCopyOption.REPLACE_EXISTING)
            val mainUrl = "jdbc:sqlite:$mainDbFile"
            val hkUrl = "jdbc:sqlite:${tmpDir.resolve("hk.sqlite")}"
            val cacheUrl = "jdbc:sqlite:${tmpDir.resolve("cache.sqlite")}"

            val existingBikeId = id(1_765_000_000_100L).value
            val existingRideId = id(1_765_000_000_200L).value
            val existingScheduleId = id(1_765_000_000_300L).value

            // Populate real v2 rows and stamp PRAGMA user_version = 2 before opening v3 storage.
            java.sql.DriverManager.getConnection(mainUrl).use { conn ->
                conn.createStatement().use { st ->
                    st.execute("PRAGMA foreign_keys = ON;")
                    st.execute("PRAGMA user_version = 2;")
                    st.execute(
                        """
                        INSERT INTO bikes(id, name, brand, model, is_primary, cumulative_distance_meters, created_at_ms)
                        VALUES ('$existingBikeId', 'Migrated Gravel', 'Canyon', 'Grizl', 1, 42000.0, 1765000000100);
                        """.trimIndent(),
                    )
                    st.execute(
                        """
                        INSERT INTO maintenance_schedules(
                            id, bike_id, component_name, interval_meters, interval_days,
                            last_serviced_at_ms, last_serviced_odometer_meters
                        ) VALUES ('$existingScheduleId', '$existingBikeId', 'Chain', 300000.0, 30, 1765000000150, 10000.0);
                        """.trimIndent(),
                    )
                    st.execute(
                        """
                        INSERT INTO rides(
                            id, rider_id, bike_id, quest_id, title, started_at_ms, ended_at_ms, distance_meters,
                            start_h3_res8, h3_library_version, hex_set_format_version, track_json, source_provider,
                            device_manufacturer, device_model, external_source_id, external_source_bundle_id,
                            integrity_flag, social_visibility_eligible, imported_at_ms
                        ) VALUES (
                            '$existingRideId', '${riderId.value}', '$existingBikeId', NULL, 'Pre-Migration Ride',
                            1765000000200, 1765000001200, 12500.0, ${startCell.raw}, 4, 1, NULL, 'NATIVE_GPS',
                            NULL, NULL, NULL, NULL, 'CLEAN', 1, NULL
                        );
                        """.trimIndent(),
                    )
                }
            }

            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { bundle ->
                val userVersion = bundle.mainDriver.executeQuery(
                    identifier = null,
                    sql = "PRAGMA user_version;",
                    mapper = { cursor ->
                        assertTrue(cursor.next().value)
                        QueryResult.Value(cursor.getLong(0))
                    },
                    parameters = 0,
                ).value
                assertEquals(3L, userVersion)

                // Existing v2 rows survived migration with 0 data loss.
                assertEquals("Migrated Gravel", bundle.repository.getBikeById(UuidV7(existingBikeId))?.name)
                assertEquals(1, bundle.repository.getAllMaintenanceSchedules().size)
                assertEquals("Pre-Migration Ride", bundle.repository.getRideById(UuidV7(existingRideId))?.title)

                // Post-migration saved_routes + idx_saved_routes_pack_used + updateRideTitle work cleanly.
                val route = sampleRoute(id = id(1_765_000_000_400L).value, title = "Post-Migration Route")
                bundle.repository.saveSavedRoute(route)
                assertEquals(listOf(route), bundle.repository.listSavedRoutes())

                assertTrue(bundle.repository.updateRideTitle(existingRideId, "Renamed After Migration"))
                assertEquals("Renamed After Migration", bundle.repository.getRideById(UuidV7(existingRideId))?.title)

                val indexExists = bundle.mainDriver.executeQuery(
                    identifier = null,
                    sql = "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'idx_saved_routes_pack_used';",
                    mapper = { cursor ->
                        assertTrue(cursor.next().value)
                        QueryResult.Value((cursor.getLong(0) ?: 0L) == 1L)
                    },
                    parameters = 0,
                ).value
                assertTrue(indexExists, "Expected idx_saved_routes_pack_used after v2 -> v3 migration")
            }
        } finally {
            tmpDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun savedRoutesCrudOrderingPackFilterAndEdgeCases() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            assertTrue(repo.listSavedRoutes().isEmpty())
            assertNull(repo.getSavedRoute("missing-id"))

            val rOld = sampleRoute(
                id = "route-old",
                title = "Old Moscow Route",
                regionPackId = "ru-mow-moscow",
                isFavorite = false,
                createdAtMs = 1_000L,
                lastUsedAtMs = 2_000L,
            )
            val rRecent = sampleRoute(
                id = "route-recent",
                title = "Recent Moscow Route",
                regionPackId = "ru-mow-moscow",
                isFavorite = false,
                createdAtMs = 3_000L,
                lastUsedAtMs = 5_000L,
            )
            val rFav = sampleRoute(
                id = "route-fav",
                title = "Favorite SPb Route",
                regionPackId = "ru-spe-spb",
                isFavorite = true,
                isLoop = false,
                sourceKind = "GPX_IMPORT",
                createdAtMs = 500L,
                lastUsedAtMs = 1_000L,
            )

            repo.saveSavedRoute(rOld)
            repo.saveSavedRoute(rRecent)
            repo.saveSavedRoute(rFav)

            // Ordering: is_favorite DESC, last_used_at_ms DESC, created_at_ms DESC
            assertEquals(listOf(rFav, rRecent, rOld), repo.listSavedRoutes())
            assertEquals(listOf(rRecent, rOld), repo.listSavedRoutes(regionPackId = "ru-mow-moscow"))
            assertEquals(listOf(rFav), repo.listSavedRoutes(regionPackId = "ru-spe-spb"))
            assertTrue(repo.listSavedRoutes(regionPackId = "de-berlin").isEmpty())
            assertEquals(rFav, repo.getSavedRoute("route-fav"))

            // Favorite toggle moves rOld ahead of rRecent (and ahead of rFav because lastUsedAtMs 2000 > 1000)
            assertTrue(repo.setSavedRouteFavorite("route-old", isFavorite = true))
            assertFalse(repo.setSavedRouteFavorite("nonexistent", isFavorite = true))
            assertEquals(listOf("route-old", "route-fav", "route-recent"), repo.listSavedRoutes().map { it.id })

            // Touching rFav bumps it to #1 among favorites
            assertTrue(repo.touchSavedRouteUsed("route-fav", usedAtMs = 9_999L))
            assertFalse(repo.touchSavedRouteUsed("nonexistent", usedAtMs = 9_999L))
            assertFailsWith<IllegalArgumentException> { repo.touchSavedRouteUsed("route-fav", usedAtMs = -1L) }
            assertEquals(listOf("route-fav", "route-old", "route-recent"), repo.listSavedRoutes().map { it.id })
            assertEquals(9_999L, repo.getSavedRoute("route-fav")?.lastUsedAtMs)

            // Rename trims whitespace and rejects blank titles
            assertTrue(repo.renameSavedRoute("route-old", "  Krylatskoye Sunset  "))
            assertEquals("Krylatskoye Sunset", repo.getSavedRoute("route-old")?.title)
            assertFalse(repo.renameSavedRoute("nonexistent", "Valid Title"))
            assertFailsWith<IllegalArgumentException> { repo.renameSavedRoute("route-old", "   ") }

            // Upsert updates existing route cleanly without duplicating rows
            val upserted = rRecent.copy(distanceMeters = 41_000.0, elevationGainMeters = 520.0, estimatedMinutes = 120)
            repo.saveSavedRoute(upserted)
            assertEquals(3, repo.listSavedRoutes().size)
            assertEquals(41_000.0, repo.getSavedRoute("route-recent")?.distanceMeters)

            // Delete removes once, then returns false
            assertTrue(repo.deleteSavedRoute("route-recent"))
            assertFalse(repo.deleteSavedRoute("route-recent"))
            assertNull(repo.getSavedRoute("route-recent"))
            assertEquals(2, repo.listSavedRoutes().size)
        }
    }

    @Test
    fun apple513IsolationRejectsHealthKitRoutesAtAllLayersAndKeepsHkDbUntouched() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val validRoute = sampleRoute(id = "route-clean", title = "Clean Route")

            // 1. Repository boundary strictly rejects APPLE_HEALTHKIT originSource (case/whitespace insensitive)
            for (forbiddenOrigin in listOf("APPLE_HEALTHKIT", "apple_healthkit", " APPLE_HEALTHKIT ", "HEALTHKIT", "com.apple.healthkit")) {
                assertFailsWith<IllegalArgumentException>(
                    message = "Expected Apple 5.1.3 rejection for originSource='$forbiddenOrigin'",
                ) {
                    repo.saveSavedRoute(validRoute, originSource = forbiddenOrigin)
                }
            }
            assertTrue(repo.listSavedRoutes().isEmpty(), "Rejected HealthKit route must not be persisted")

            // 2. SavedRouteRecord model itself rejects APPLE_HEALTHKIT sourceKind
            assertFailsWith<IllegalArgumentException> {
                sampleRoute(id = "route-hk-kind", sourceKind = "APPLE_HEALTHKIT")
            }

            // 3. SQLite schema CHECK constraint rejects raw SQL APPLE_HEALTHKIT insert into main.sqlite
            assertFails {
                bundle.mainDriver.execute(
                    identifier = null,
                    sql = """
                        INSERT INTO saved_routes(
                            id, title, region_pack_id, encoded_polyline6, waypoints_json,
                            distance_meters, elevation_gain_meters, estimated_minutes,
                            bike_profile, road_preference, route_optimization,
                            is_loop, is_favorite, source_kind, created_at_ms, last_used_at_ms
                        ) VALUES (
                            'raw-hk', 'Forged', 'ru-mow', 'abc', '[]',
                            1000.0, 10.0, 5, 'GRAVEL', 'QUIET', 'LOOP',
                            0, 0, 'APPLE_HEALTHKIT', 1000, 1000
                        );
                    """.trimIndent(),
                    parameters = 0,
                )
            }

            // 4. hk.sqlite stays completely isolated (user_version == 1, no saved_routes table)
            val hkVersion = bundle.hkDriver.executeQuery(
                identifier = null,
                sql = "PRAGMA user_version;",
                mapper = { cursor ->
                    assertTrue(cursor.next().value)
                    QueryResult.Value(cursor.getLong(0))
                },
                parameters = 0,
            ).value
            assertEquals(1L, hkVersion)
            val hkHasSavedRoutes = bundle.hkDriver.executeQuery(
                identifier = null,
                sql = "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'saved_routes';",
                mapper = { cursor ->
                    assertTrue(cursor.next().value)
                    QueryResult.Value((cursor.getLong(0) ?: 0L) > 0L)
                },
                parameters = 0,
            ).value
            assertFalse(hkHasSavedRoutes, "hk.sqlite must NEVER contain saved_routes")

            // 5. Deleting HealthKit data never touches saved_routes in main.sqlite
            repo.saveSavedRoute(validRoute)
            repo.saveRide(sampleRide(SourceProvider.APPLE_HEALTHKIT, startMs = 1_765_002_000_000L))
            repo.deleteAllHealthKitData()
            assertEquals(listOf(validRoute), repo.listSavedRoutes())
        }
    }

    @Test
    fun updateRideTitleUpdatesMainAndHkRidesWithoutMutatingOdometerOrDeserializingTrack() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bike = Bike(
                id = id(1_765_003_000_000L),
                name = "Explorer Gravel",
                isPrimary = true,
                cumulativeDistanceMeters = 20_000.0,
                createdAtMs = 1_765_003_000_000L,
            )
            repo.saveBike(bike)

            val mainRide = sampleRide(
                provider = SourceProvider.NATIVE_GPS,
                startMs = 1_765_003_100_000L,
                bikeId = bike.id,
                title = "Morning Spin",
                distanceMeters = 15_000.0,
            )
            val hkRide = sampleRide(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 1_765_008_200_000L,
                bikeId = bike.id,
                title = "Watch Ride",
                distanceMeters = 9_000.0,
            )
            repo.ingestRideWithDeduplication(mainRide)
            repo.ingestRideWithDeduplication(hkRide)
            assertEquals(35_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // Corrupt track_json directly to verify updateRideTitle never deserializes track_json.
            bundle.mainDriver.execute(
                identifier = null,
                sql = "UPDATE rides SET track_json = '{CORRUPT_SENTINEL' WHERE id = '${mainRide.id.value}';",
                parameters = 0,
            )
            bundle.hkDriver.execute(
                identifier = null,
                sql = "UPDATE hk_rides SET track_json = '{CORRUPT_HK_SENTINEL' WHERE id = '${hkRide.id.value}';",
                parameters = 0,
            )

            assertTrue(repo.updateRideTitle(mainRide.id.value, "  Sunset Gravel Epic  "))
            assertTrue(repo.updateRideTitle(hkRide.id.value, "Watch Sunset"))
            assertFalse(repo.updateRideTitle("not-a-uuid", "Invalid"))
            assertFalse(repo.updateRideTitle(id(1_765_999_000_000L).value, "Missing"))

            val summaries = repo.getAllRideSummaries().associateBy { it.id }
            assertEquals("Sunset Gravel Epic", summaries.getValue(mainRide.id).title)
            assertEquals(bike.id, summaries.getValue(mainRide.id).bikeId)
            assertEquals("Watch Sunset", summaries.getValue(hkRide.id).title)
            assertEquals(bike.id, summaries.getValue(hkRide.id).bikeId)
            assertEquals(35_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // Clearing title with blank string sets title to null cleanly.
            assertTrue(repo.updateRideTitle(mainRide.id.value, "   "))
            assertNull(repo.getAllRideSummaries().single { it.id == mainRide.id }.title)
        }
    }

    @Test
    fun backupNMinus1V2ArchiveRestoresCleanlyOntoV3WithZeroDataLoss() = runTest {
        val bike = Bike(
            id = id(1_765_004_000_000L),
            name = "Legacy V2 Bike",
            brand = "Canyon",
            model = "Endurace",
            isPrimary = true,
            cumulativeDistanceMeters = 14_200.0,
            createdAtMs = 1_765_004_000_000L,
        )
        val schedule = MaintenanceSchedule(
            id = id(1_765_004_000_100L),
            bikeId = bike.id,
            componentName = "Цепь",
            intervalMeters = 300_000.0,
            lastServicedOdometerMeters = 0.0,
        )
        val zone = PrivacyZone(
            id = id(1_765_004_000_200L),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 55.7558,
            centerLonDeg = 37.6173,
            radiusMeters = 500.0,
            jitterLatDeg = 0.001,
            jitterLonDeg = -0.001,
            createdAtMs = 1_765_004_000_200L,
            active = true,
        )
        val pack = RegionPack(
            packId = "ru-mow-moscow",
            name = "Москва",
            packVersion = "2026.12.1",
            graphEpochId = "epoch-1",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/123"),
            totalRideableHexCount = 50_000L,
            sizeBytes = 94_000_000L,
            isDownloaded = false,
            isHomePack = true,
        )
        val ride = sampleRide(
            provider = SourceProvider.NATIVE_GPS,
            startMs = 1_765_004_100_000L,
            bikeId = bike.id,
            title = "V2 Named Ride",
            distanceMeters = 14_200.0,
        )
        val entitlement = PersistedEntitlementState(
            planType = PlanType.PRO_ANNUAL,
            paidThroughEpochMs = 1_796_536_000_000L,
            maxSeenWallClockMs = 1_765_004_500_000L,
        )
        val quota = QuotaState(
            onboardingFirstQuestUsed = true,
            homeRegionPackId = "ru-mow-moscow",
            maxSeenWallClockMs = 1_765_004_500_000L,
        )

        // Authentic v2 backup archive: formatVersion = 2, NO saved_routes.json and NO savedRouteCount field.
        val v2ManifestJson =
            """{"formatVersion":2,"exportedAtMs":1765004600000,"includesHealthKitData":false,"rideCount":1,"rideChunkCount":1,"bikeCount":1,"privacyZoneCount":1,"regionPackCount":1,"maintenanceScheduleCount":1}"""
        val v2Archive = rawZip(
            AtlasBackupService.ENTRY_MANIFEST to v2ManifestJson,
            AtlasBackupService.ENTRY_BIKES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(bike)),
            AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(schedule)),
            AtlasBackupService.ENTRY_PRIVACY_ZONES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(zone)),
            AtlasBackupService.ENTRY_REGION_PACKS to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(pack)),
            AtlasBackupService.ENTRY_RIDES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(ride)),
            AtlasBackupService.ENTRY_ENTITLEMENT_STATE to AtlasBackupService.BACKUP_JSON.encodeToString(entitlement),
            AtlasBackupService.ENTRY_QUOTA_STATE to AtlasBackupService.BACKUP_JSON.encodeToString(quota),
        )

        JvmStorageFactory.createInMemory().use { target ->
            val service = AtlasBackupService(target.repository, codec)
            val summary = service.restoreBackupZip(v2Archive)

            assertEquals(1, summary.restoredRides)
            assertEquals(1, summary.restoredBikes)
            assertEquals(1, summary.restoredMaintenanceSchedules)
            assertEquals(1, summary.restoredPrivacyZones)
            assertEquals(1, summary.restoredRegionPacks)
            assertEquals(0, summary.restoredSavedRoutes)

            assertEquals(listOf(ride), target.repository.getMainRidesOnly())
            assertEquals("V2 Named Ride", target.repository.getRideById(ride.id)?.title)
            assertEquals(listOf(bike), target.repository.getAllBikes())
            assertEquals(listOf(schedule), target.repository.getAllMaintenanceSchedules())
            assertEquals(listOf(zone), target.repository.getAllPrivacyZones())
            assertEquals(listOf(pack), target.repository.getAllRegionPacks())
            assertEquals(entitlement, target.repository.getEntitlementState())
            assertEquals(quota, target.repository.getQuotaState())
            assertTrue(target.repository.listSavedRoutes().isEmpty())
            assertTrue(target.repository.getHealthKitRidesOnly().isEmpty())
        }
    }

    @Test
    fun backupV3RoundTripsSavedRoutesAndRideTitlesWithSha256VerificationAndPreserveLocal() = runTest {
        val bike = Bike(
            id = id(1_765_005_000_000L),
            name = "Backup V3 Bike",
            isPrimary = true,
            cumulativeDistanceMeters = 0.0,
            createdAtMs = 1_765_005_000_000L,
        )
        val ride = sampleRide(
            provider = SourceProvider.NATIVE_GPS,
            startMs = 1_765_005_100_000L,
            bikeId = bike.id,
            title = "Original Ride Name",
            distanceMeters = 18_000.0,
        )
        val hkRide = sampleRide(
            provider = SourceProvider.APPLE_HEALTHKIT,
            startMs = 1_765_009_200_000L,
            bikeId = bike.id,
            title = "HK PHI Ride Must Not Export",
            distanceMeters = 11_000.0,
        )
        val routeA = sampleRoute(
            id = "route-v3-a",
            title = "Park Gorkogo Loop",
            isFavorite = true,
            createdAtMs = 1_765_005_300_000L,
            lastUsedAtMs = 1_765_005_400_000L,
        )
        val routeB = sampleRoute(
            id = "route-v3-b",
            title = "Imported GPX Gravel",
            regionPackId = "ru-spe-spb",
            isLoop = false,
            isFavorite = false,
            sourceKind = "GPX_IMPORT",
            createdAtMs = 1_765_005_350_000L,
            lastUsedAtMs = 1_765_005_380_000L,
        )

        val exportTimestamp = 1_765_005_900_000L
        val originalZip: ByteArray
        val originalSha256: String

        JvmStorageFactory.createInMemory().use { src ->
            val repo = src.repository
            repo.saveBike(bike)
            repo.ingestRideWithDeduplication(ride)
            repo.ingestRideWithDeduplication(hkRide)
            assertEquals(1, repo.getHealthKitRidesOnly().size)
            assertTrue(repo.updateRideTitle(ride.id.value, "Post-Ride Custom Name"))
            repo.saveSavedRoute(routeA)
            repo.saveSavedRoute(routeB)

            val service = AtlasBackupService(repo, codec)
            originalZip = service.exportBackupZip(exportedAtMs = exportTimestamp)
            val repeatZip = service.exportBackupZip(exportedAtMs = exportTimestamp)
            assertContentEquals(originalZip, repeatZip, "v3 backup export must be byte-for-byte deterministic")
            originalSha256 = sha256Hex(originalZip)
            assertEquals(originalSha256, sha256Hex(repeatZip))
        }

        // Verify manifest v3, saved_routes.json, and 0 HealthKit PHI
        val decoded = codec.decode(originalZip)
        assertTrue(AtlasBackupService.ENTRY_SAVED_ROUTES in decoded)
        val manifest = AtlasBackupService.BACKUP_JSON.decodeFromString<AtlasBackupManifest>(
            decoded.getValue(AtlasBackupService.ENTRY_MANIFEST).decodeToString(),
        )
        assertEquals(3, manifest.formatVersion)
        assertEquals(2, manifest.savedRouteCount)
        val allPayload = decoded.values.joinToString("\n") { it.decodeToString() }
        assertFalse("APPLE_HEALTHKIT" in allPayload)
        assertFalse(hkRide.id.value in allPayload)

        // Restore into empty v3 DB, verify round-trip + idempotency + matching re-export SHA-256!
        JvmStorageFactory.createInMemory().use { target ->
            val service = AtlasBackupService(target.repository, codec)
            val s1 = service.restoreBackupZip(originalZip)
            assertEquals(1, s1.restoredRides)
            assertEquals(2, s1.restoredSavedRoutes)
            assertEquals(listOf(routeA, routeB), target.repository.listSavedRoutes())
            assertEquals("Post-Ride Custom Name", target.repository.getRideById(ride.id)?.title)
            assertTrue(target.repository.getHealthKitRidesOnly().isEmpty())

            val s2 = service.restoreBackupZip(originalZip)
            assertEquals(s1, s2)
            assertEquals(listOf(routeA, routeB), target.repository.listSavedRoutes())

            val reExportedZip = service.exportBackupZip(exportedAtMs = exportTimestamp)
            assertEquals(
                originalSha256,
                sha256Hex(reExportedZip),
                "Round-tripped v3 DB must re-export an identical SHA-256 backup archive",
            )
        }

        // Restore with preserveLocal = true preserves locally modified routeA while restoring missing routeB
        JvmStorageFactory.createInMemory().use { localTarget ->
            val localRepo = localTarget.repository
            val localRouteA = routeA.copy(title = "Locally Edited Title", isFavorite = false)
            localRepo.saveSavedRoute(localRouteA)

            val summary = AtlasBackupService(localRepo, codec).restoreBackupZip(originalZip, preserveLocal = true)
            assertEquals(1, summary.restoredSavedRoutes)
            val restoredById = localRepo.listSavedRoutes().associateBy { it.id }
            assertEquals(setOf(routeA.id, routeB.id), restoredById.keys)
            assertEquals(localRouteA, restoredById.getValue(routeA.id))
            assertEquals(routeB, restoredById.getValue(routeB.id))
        }
    }

    @Test
    fun backupV3RejectsSavedRouteSmugglingCountMismatchAndHealthKitForgery() = runTest {
        val route = sampleRoute(id = "route-valid")
        JvmStorageFactory.createInMemory().use { bundle ->
            val service = AtlasBackupService(bundle.repository, codec)

            // v2 archive smuggling saved_routes.json must be rejected
            val v2SmuggleZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to
                    """{"formatVersion":2,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":0,"privacyZoneCount":0,"regionPackCount":0,"maintenanceScheduleCount":0}""",
                AtlasBackupService.ENTRY_SAVED_ROUTES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(route)),
                AtlasBackupService.ENTRY_RIDES to "[]",
            )
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(v2SmuggleZip)
            }

            // v3 archive with savedRouteCount mismatch must be rejected
            val v3CountMismatchZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to
                    """{"formatVersion":3,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":0,"privacyZoneCount":0,"regionPackCount":0,"maintenanceScheduleCount":0,"savedRouteCount":2}""",
                AtlasBackupService.ENTRY_SAVED_ROUTES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(route)),
                AtlasBackupService.ENTRY_RIDES to "[]",
            )
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(v3CountMismatchZip)
            }

            // v3 archive missing saved_routes.json when savedRouteCount == 1 must be rejected
            val v3MissingEntryZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to
                    """{"formatVersion":3,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":0,"privacyZoneCount":0,"regionPackCount":0,"maintenanceScheduleCount":0,"savedRouteCount":1}""",
                AtlasBackupService.ENTRY_RIDES to "[]",
            )
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(v3MissingEntryZip)
            }

            // v3 archive forging APPLE_HEALTHKIT inside saved_routes.json must be rejected
            val forgedHkRouteJson = """[{"id":"hk-forged","title":"HK Route","regionPackId":"ru-mow","encodedPolyline6":"abc","waypointsJson":"[]","distanceMeters":1000.0,"elevationGainMeters":10.0,"estimatedMinutes":5,"bikeProfile":"GRAVEL","roadPreference":"QUIET","routeOptimization":"LOOP","isLoop":false,"isFavorite":false,"sourceKind":"APPLE_HEALTHKIT","createdAtMs":1000,"lastUsedAtMs":1000}]"""
            val v3ForgedHkZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to
                    """{"formatVersion":3,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":0,"privacyZoneCount":0,"regionPackCount":0,"maintenanceScheduleCount":0,"savedRouteCount":1}""",
                AtlasBackupService.ENTRY_SAVED_ROUTES to forgedHkRouteJson,
                AtlasBackupService.ENTRY_RIDES to "[]",
            )
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(v3ForgedHkZip)
            }
            assertTrue(bundle.repository.listSavedRoutes().isEmpty())
        }
    }

    @Test
    fun iosBridgeBlockingHelpersRoundTripSavedRoutesAndRideTitle() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val route = sampleRoute(id = "bridge-route-1", title = "Bridge Route")

            repo.saveSavedRouteBlocking(route)
            assertFailsWith<IllegalArgumentException> {
                repo.saveSavedRouteBlocking(route.copy(id = "bridge-hk"), originSource = "APPLE_HEALTHKIT")
            }

            val decodedList = StorageRepository.BRIDGE_JSON.decodeFromString<List<SavedRouteRecord>>(
                repo.savedRoutesJsonBlocking(),
            )
            assertEquals(listOf(route), decodedList)

            val decodedSingle = StorageRepository.BRIDGE_JSON.decodeFromString<SavedRouteRecord>(
                requireNotNull(repo.savedRouteByIdJsonBlocking(route.id)),
            )
            assertEquals(route, decodedSingle)
            assertNull(repo.savedRouteByIdJsonBlocking("missing"))

            assertTrue(repo.setSavedRouteFavoriteBlocking(route.id, isFavorite = true))
            assertTrue(repo.touchSavedRouteUsedBlocking(route.id, usedAtMs = 9_000_000L))
            assertTrue(repo.renameSavedRouteBlocking(route.id, "Bridge Renamed"))
            val updated = assertNotNull(repo.getSavedRouteBlocking(route.id))
            assertTrue(updated.isFavorite)
            assertEquals(9_000_000L, updated.lastUsedAtMs)
            assertEquals("Bridge Renamed", updated.title)

            assertTrue(repo.deleteSavedRouteBlocking(route.id))
            assertFalse(repo.deleteSavedRouteBlocking(route.id))

            val ride = sampleRide(SourceProvider.NATIVE_GPS, startMs = 1_765_006_000_000L, title = "Before")
            repo.saveRideBlocking(ride)
            assertTrue(repo.updateRideTitleBlocking(ride.id.value, "After Bridge Title"))
            assertEquals("After Bridge Title", repo.getRideById(ride.id)?.title)
        }
    }
}
