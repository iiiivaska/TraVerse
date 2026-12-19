package com.traverse.storage

import com.traverse.domain.model.Bike
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue

class RideHistoryStorageTest {
    private val rng = Random(20261220)
    private val riderId = UuidV7.generate(1_765_000_000_000L, rng)
    private val startCell = HexId(0x881f1d4a89fffffL)
    private val res7Cell = HexId(0x871f1d4a8ffffffL)

    private fun id(ts: Long, seq: Int? = null): UuidV7 = UuidV7.generate(ts, rng, sequence12Bit = seq)

    private fun bike(
        ts: Long,
        name: String,
        distanceMeters: Double = 0.0,
        primary: Boolean = false,
    ): Bike = Bike(
        id = id(ts),
        name = name,
        brand = "LIGHT_GRAVEL",
        model = "Grizl",
        isPrimary = primary,
        cumulativeDistanceMeters = distanceMeters,
        createdAtMs = ts,
    )

    private fun sampleRide(
        provider: SourceProvider,
        startMs: Long,
        endMs: Long = startMs + 1_800_000L,
        distanceMeters: Double = 12_500.0,
        hexes: Set<HexId> = setOf(HexId(0x8a1f1d48a4b7fffL)),
        bikeId: UuidV7? = null,
        title: String? = "${provider.name} Ride",
        seq: Int? = null,
        externalBundleId: String? = if (provider.isHealthKit) "com.apple.workout" else null,
    ): Ride {
        val rideId = id(startMs, seq)
        return Ride(
            id = rideId,
            riderId = riderId,
            bikeId = bikeId,
            title = title,
            startedAtMs = startMs,
            endedAtMs = endMs,
            distanceMeters = distanceMeters,
            startH3Res8 = startCell,
            unlockedHexIds = hexes,
            res7FilterHexIds = setOf(res7Cell),
            track = Track(
                id = id(startMs + 1L),
                rideId = rideId,
                segments = listOf(
                    TrackSegment(
                        index = 0,
                        points = listOf(
                            TrackPoint(55.7512, 37.6184, startMs, altitudeMeters = 140.0),
                            TrackPoint(55.7600, 37.6300, endMs, altitudeMeters = 155.0),
                        ),
                    ),
                ),
            ),
            provenance = RideProvenance(
                sourceProvider = provider,
                externalSourceBundleId = externalBundleId,
            ),
        )
    }

    @Test
    fun getAllRideSummariesMergesNonSupersededRidesSortedDescAndRestoresAfterHealthKitPurge() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bikeA = bike(1_765_000_000_000L, "Gravel A", primary = true)
            repo.saveBike(bikeA)

            val sameTs = 1_765_000_100_000L
            val lowId = sampleRide(
                provider = SourceProvider.NATIVE_GPS,
                startMs = sameTs,
                hexes = setOf(HexId(101L), HexId(102L)),
                bikeId = bikeA.id,
                title = "Tie Low",
                seq = 1,
            )
            val highId = sampleRide(
                provider = SourceProvider.FILE_IMPORT_FIT,
                startMs = sameTs,
                hexes = setOf(HexId(103L), HexId(104L), HexId(105L)),
                bikeId = bikeA.id,
                title = "Tie High",
                seq = 200,
            )
            val olderGpx = sampleRide(
                provider = SourceProvider.FILE_IMPORT_GPX,
                startMs = 1_765_000_050_000L,
                endMs = 1_765_000_050_000L + 1_800_000L,
                distanceMeters = 15_000.0,
                hexes = setOf(HexId(201L)),
                bikeId = bikeA.id,
                title = "GPX Superseded",
            )
            val supersedingHk = sampleRide(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 1_765_000_050_000L + 15_000L,
                endMs = 1_765_000_050_000L + 1_815_000L,
                distanceMeters = 15_050.0,
                hexes = setOf(HexId(201L), HexId(202L)),
                bikeId = bikeA.id,
                title = "HK Canonical",
            )
            val newestTcx = sampleRide(
                provider = SourceProvider.FILE_IMPORT_TCX,
                startMs = 1_765_000_500_000L,
                hexes = emptySet(),
                title = "Newest TCX",
            )

            repo.ingestRideWithDeduplication(lowId)
            repo.ingestRideWithDeduplication(highId)
            repo.ingestRideWithDeduplication(olderGpx)
            repo.ingestRideWithDeduplication(supersedingHk)
            repo.ingestRideWithDeduplication(newestTcx)

            val summaries = repo.getAllRideSummaries()
            assertEquals(
                listOf(newestTcx.id, highId.id, lowId.id, supersedingHk.id),
                summaries.map { it.id },
            )
            assertEquals(listOf(0, 3, 2, 2), summaries.map { it.unlockedHexCount })
            assertTrue(summaries.none { it.id == olderGpx.id }, "Superseded GPX ride must be hidden")

            // Purging HealthKit restores the preserved GPX ride in summaries (ADR-003 §2.2 Graduation Rule)
            repo.deleteAllHealthKitData()
            val afterPurge = repo.getAllRideSummaries()
            assertEquals(
                listOf(newestTcx.id, highId.id, lowId.id, olderGpx.id),
                afterPurge.map { it.id },
            )
            assertEquals(1, afterPurge.last().unlockedHexCount)
        }
    }

    @Test
    fun sentinelCorruptTrackJsonNeverBreaksGetAllRideSummariesOrUpdateRideMetadata() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bikeA = bike(1_765_000_000_000L, "Sentinel Bike", distanceMeters = 10_000.0, primary = true)
            repo.saveBike(bikeA)

            val mainRide = sampleRide(
                provider = SourceProvider.NATIVE_GPS,
                startMs = 1_765_001_000_000L,
                distanceMeters = 8_000.0,
                hexes = setOf(HexId(301L), HexId(302L)),
                bikeId = null,
                title = "Main Sentinel",
            )
            val hkRide = sampleRide(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 1_765_002_000_000L,
                distanceMeters = 6_000.0,
                hexes = setOf(HexId(401L), HexId(402L), HexId(403L)),
                bikeId = null,
                title = "HK Sentinel",
            )
            repo.saveRide(mainRide)
            repo.saveRide(hkRide)

            // Corrupt track_json directly in both SQLite databases to prove summary/metadata queries NEVER touch it.
            bundle.mainDriver.execute(
                identifier = null,
                sql = "UPDATE rides SET track_json = '{CORRUPT_NON_JSON_SENTINEL' WHERE id = '${mainRide.id.value}';",
                parameters = 0,
            )
            bundle.hkDriver.execute(
                identifier = null,
                sql = "UPDATE hk_rides SET track_json = '<<<CORRUPT_HK_SENTINEL>>>' WHERE id = '${hkRide.id.value}';",
                parameters = 0,
            )

            // Full Ride loading fails on corrupt track_json (proving the sentinel is genuinely invalid).
            assertFails { repo.getRideById(mainRide.id) }
            assertFails { repo.getRideById(hkRide.id) }

            // Summary queries succeed with zero track_json deserialization.
            val summaries = repo.getAllRideSummaries()
            assertEquals(listOf(hkRide.id, mainRide.id), summaries.map { it.id })
            assertEquals(listOf(3, 2), summaries.map { it.unlockedHexCount })

            // Metadata updates also succeed without touching track_json.
            assertTrue(repo.updateRideMetadata(mainRide.id, "Renamed Main", bikeA.id))
            assertTrue(repo.updateRideMetadata(hkRide.id, "Renamed HK", bikeA.id))
            val updated = repo.getAllRideSummaries().associateBy { it.id }
            assertEquals("Renamed Main", updated.getValue(mainRide.id).title)
            assertEquals(bikeA.id, updated.getValue(mainRide.id).bikeId)
            assertEquals("Renamed HK", updated.getValue(hkRide.id).title)
            assertEquals(bikeA.id, updated.getValue(hkRide.id).bikeId)
        }
    }

    @Test
    fun scaleTest1200RidesWithLargeTracksLoadsSummariesAccuratelyAndFast() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val mainCount = 1_000
            val hkCount = 200
            val totalCount = mainCount + hkCount
            val bigTrackJson = buildString(8_192) {
                append("""{"id":"01940000-0000-7000-8000-000000000000","rideId":"01940000-0000-7000-8000-000000000001","formatVersion":1,"segments":[{"index":0,"points":[""")
                repeat(90) { idx ->
                    if (idx > 0) append(',')
                    append("""{"latDeg":55.75,"lonDeg":37.61,"timestampMs":${1_765_000_000_000L + idx * 1000L},"altitudeMeters":150.5}""")
                }
                append("""]}]}""")
            }

            val baseTs = 1_765_000_000_000L
            val expectedHexCounts = HashMap<String, Int>(totalCount)

            bundle.mainDb.transaction {
                val queries = bundle.mainDb.mainDatabaseQueries
                for (i in 0 until mainCount) {
                    val startMs = baseTs + i * 60_000L
                    val rideId = id(startMs, seq = i % 4096).value
                    val hexCount = i % 5
                    expectedHexCounts[rideId] = hexCount
                    queries.upsertRide(
                        id = rideId,
                        rider_id = riderId.value,
                        bike_id = null,
                        quest_id = null,
                        title = "Main Ride #$i",
                        started_at_ms = startMs,
                        ended_at_ms = startMs + 1_200_000L,
                        distance_meters = 10_000.0 + i,
                        start_h3_res8 = startCell.raw,
                        h3_library_version = 4L,
                        hex_set_format_version = 1L,
                        track_json = bigTrackJson,
                        source_provider = if (i % 2 == 0) SourceProvider.NATIVE_GPS.name else SourceProvider.FILE_IMPORT_FIT.name,
                        device_manufacturer = null,
                        device_model = null,
                        external_source_id = null,
                        external_source_bundle_id = null,
                        integrity_flag = "CLEAN",
                        social_visibility_eligible = 1L,
                        imported_at_ms = null,
                    )
                    for (h in 0 until hexCount) {
                        queries.insertRideHexWitness(
                            ride_id = rideId,
                            h3_res10 = 1_000_000L + i * 10L + h,
                            provenance_bit = 1L,
                            unlocked_at_ms = startMs,
                        )
                    }
                }
            }

            bundle.hkDb.transaction {
                val queries = bundle.hkDb.healthKitDatabaseQueries
                for (i in 0 until hkCount) {
                    val startMs = baseTs + (mainCount + i) * 60_000L
                    val rideId = id(startMs, seq = i % 4096).value
                    val hexCount = (i % 4) + 1
                    expectedHexCounts[rideId] = hexCount
                    queries.upsertHkRide(
                        id = rideId,
                        rider_id = riderId.value,
                        bike_id = null,
                        quest_id = null,
                        title = "HK Ride #$i",
                        started_at_ms = startMs,
                        ended_at_ms = startMs + 900_000L,
                        distance_meters = 8_000.0 + i,
                        start_h3_res8 = startCell.raw,
                        h3_library_version = 4L,
                        hex_set_format_version = 1L,
                        track_json = bigTrackJson,
                        source_provider = SourceProvider.APPLE_HEALTHKIT.name,
                        device_manufacturer = "Apple",
                        device_model = "Watch",
                        external_source_id = "hk-$i",
                        external_source_bundle_id = "com.apple.workout",
                        integrity_flag = "CLEAN",
                        social_visibility_eligible = 0L,
                        imported_at_ms = startMs,
                    )
                    for (h in 0 until hexCount) {
                        queries.insertHkHexWitness(
                            ride_id = rideId,
                            h3_res10 = 9_000_000L + i * 10L + h,
                            unlocked_at_ms = startMs,
                        )
                    }
                }
            }

            // Warm-up call followed by measured run.
            repo.getAllRideSummaries()
            val (summaries, elapsed) = measureTimedValue { repo.getAllRideSummaries() }
            println("[RideHistoryStorageTest] Loaded ${summaries.size} RideSummaries (skipping ~${(bigTrackJson.length * totalCount) / (1024 * 1024)} MiB track_json) in ${elapsed.inWholeMilliseconds} ms")

            assertEquals(totalCount, summaries.size)
            for (idx in 1 until summaries.size) {
                val prev = summaries[idx - 1]
                val curr = summaries[idx]
                assertTrue(
                    prev.startedAtMs > curr.startedAtMs ||
                        (prev.startedAtMs == curr.startedAtMs && prev.id > curr.id),
                    "Summaries must be ordered startedAtMs DESC, id DESC at index $idx",
                )
            }
            for (summary in summaries) {
                assertEquals(
                    expectedHexCounts.getValue(summary.id.value),
                    summary.unlockedHexCount,
                    "Hex count mismatch for ride ${summary.id.value}",
                )
            }
        }
    }

    @Test
    fun updateRideMetadataAdjustsMainBikeOdometerWithFloorAndRejectsMissingBikeAtomically() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bikeA = bike(1_765_000_000_000L, "Gravel A", distanceMeters = 20_000.0, primary = true)
            val bikeB = bike(1_765_000_000_100L, "Road B", distanceMeters = 5_000.0)
            repo.saveBike(bikeA)
            repo.saveBike(bikeB)

            val mainRide = sampleRide(
                provider = SourceProvider.NATIVE_GPS,
                startMs = 1_765_000_200_000L,
                distanceMeters = 15_000.0,
                bikeId = bikeA.id,
                title = "Initial Ride",
            )
            repo.ingestRideWithDeduplication(mainRide)
            assertEquals(35_000.0, repo.getBikeById(bikeA.id)!!.cumulativeDistanceMeters, 1e-6)

            // Title-only edit keeps bike odometers untouched.
            assertTrue(repo.updateRideMetadata(mainRide.id, "Morning Gravel", bikeA.id))
            assertEquals(35_000.0, repo.getBikeById(bikeA.id)!!.cumulativeDistanceMeters, 1e-6)
            assertEquals("Morning Gravel", repo.getRideById(mainRide.id)!!.title)

            // Reassign bikeA -> bikeB transfers distance atomically.
            assertTrue(repo.updateRideMetadata(mainRide.id, "Moved To Road", bikeB.id))
            assertEquals(20_000.0, repo.getBikeById(bikeA.id)!!.cumulativeDistanceMeters, 1e-6)
            assertEquals(20_000.0, repo.getBikeById(bikeB.id)!!.cumulativeDistanceMeters, 1e-6)
            assertEquals(bikeB.id, repo.getRideById(mainRide.id)!!.bikeId)

            // Missing target bike returns false without mutating title, bike_id, or old bike odometer.
            val missingBikeId = id(1_765_000_999_000L)
            assertFalse(repo.updateRideMetadata(mainRide.id, "Should Rollback", missingBikeId))
            assertEquals("Moved To Road", repo.getRideById(mainRide.id)!!.title)
            assertEquals(bikeB.id, repo.getRideById(mainRide.id)!!.bikeId)
            assertEquals(20_000.0, repo.getBikeById(bikeB.id)!!.cumulativeDistanceMeters, 1e-6)

            // Floor at 0.0: even if bikeB odometer is lower than ride distance, subtracting never goes negative.
            repo.saveBike(repo.getBikeById(bikeB.id)!!.copy(cumulativeDistanceMeters = 4_000.0))
            assertTrue(repo.updateRideMetadata(mainRide.id, "Unassigned Ride", null))
            assertEquals(0.0, repo.getBikeById(bikeB.id)!!.cumulativeDistanceMeters, 1e-6)
            assertNull(repo.getRideById(mainRide.id)!!.bikeId)

            // Reassign null -> bikeA adds ride distance to bikeA.
            assertTrue(repo.updateRideMetadata(mainRide.id, "Back To Gravel", bikeA.id))
            assertEquals(35_000.0, repo.getBikeById(bikeA.id)!!.cumulativeDistanceMeters, 1e-6)

            // Non-existent ride returns false.
            assertFalse(repo.updateRideMetadata(id(1_765_009_999_000L), "Ghost", bikeA.id))
        }
    }

    @Test
    fun updateRideMetadataOnHealthKitRideStrictlyIsolatesMainSqliteAndBikeOdometer() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bikeA = bike(1_765_000_000_000L, "Bike A", distanceMeters = 10_000.0, primary = true)
            val bikeB = bike(1_765_000_000_100L, "Bike B", distanceMeters = 20_000.0)
            repo.saveBike(bikeA)
            repo.saveBike(bikeB)

            val hkRide = sampleRide(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 1_765_000_300_000L,
                distanceMeters = 12_000.0,
                bikeId = bikeA.id,
                title = "HK Original",
            )
            repo.ingestRideWithDeduplication(hkRide)

            assertTrue(repo.updateRideMetadata(hkRide.id, "HK Renamed", bikeB.id))

            val reloadedHk = repo.getRideById(hkRide.id)
            assertNotNull(reloadedHk)
            assertEquals("HK Renamed", reloadedHk.title)
            assertEquals(bikeB.id, reloadedHk.bikeId)

            // Apple 5.1.3 / ADR-003 §2.1: main.sqlite bikes.cumulative_distance_meters MUST NOT change.
            assertEquals(10_000.0, repo.getBikeById(bikeA.id)!!.cumulativeDistanceMeters, 1e-6)
            assertEquals(20_000.0, repo.getBikeById(bikeB.id)!!.cumulativeDistanceMeters, 1e-6)

            // Dynamic display distance reflects HK assignment without persisting HK mileage into main.sqlite.
            assertEquals(10_000.0, repo.getBikeDisplayDistanceMeters(bikeA.id), 1e-6)
            assertEquals(32_000.0, repo.getBikeDisplayDistanceMeters(bikeB.id), 1e-6)
        }
    }

    @Test
    fun iosBridgeBlockingHelpersRoundTripSummariesDetailsMetadataAndDelete() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bikeA = bike(1_765_000_000_000L, "Bridge Bike", distanceMeters = 1_000.0, primary = true)
            repo.saveBike(bikeA)

            val ride1 = sampleRide(
                provider = SourceProvider.NATIVE_GPS,
                startMs = 1_765_000_100_000L,
                distanceMeters = 5_000.0,
                hexes = setOf(HexId(501L), HexId(502L)),
                bikeId = bikeA.id,
                title = "Bridge Ride 1",
            )
            val hkRide = sampleRide(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 1_765_000_200_000L,
                distanceMeters = 7_000.0,
                hexes = setOf(HexId(503L)),
                title = "Bridge HK Ride",
            )
            repo.ingestRideWithDeduplication(ride1)
            repo.ingestRideWithDeduplication(hkRide)

            val json = Json { ignoreUnknownKeys = true }
            val decodedSummaries = json.decodeFromString<List<RideSummary>>(repo.allRideSummariesJsonBlocking())
            assertEquals(listOf(hkRide.id, ride1.id), decodedSummaries.map { it.id })
            assertEquals(listOf(1, 2), decodedSummaries.map { it.unlockedHexCount })

            val decodedRide = json.decodeFromString<Ride>(requireNotNull(repo.rideByIdJsonBlocking(ride1.id.value)))
            assertEquals(ride1.id, decodedRide.id)
            assertEquals(2, decodedRide.track?.allPoints?.size)
            assertNull(repo.rideByIdJsonBlocking("not-a-valid-uuid"))
            assertNull(repo.rideByIdJsonBlocking(id(1_765_999_000_000L).value))

            assertFalse(repo.updateRideMetadataBlocking("bad-uuid", "Title", null))
            assertFalse(repo.updateRideMetadataBlocking(ride1.id.value, "Title", "bad-bike-uuid"))
            assertTrue(repo.updateRideMetadataBlocking(ride1.id.value, "Updated Via Bridge", null))
            assertEquals(1_000.0, repo.getBikeById(bikeA.id)!!.cumulativeDistanceMeters, 1e-6)

            assertFalse(repo.deleteRideBlocking("bad-uuid"))
            assertTrue(repo.deleteRideBlocking(ride1.id.value))
            assertFalse(repo.deleteRideBlocking(ride1.id.value))
            assertEquals(listOf(hkRide.id), repo.getAllRideSummaries().map { it.id })
        }
    }
}
