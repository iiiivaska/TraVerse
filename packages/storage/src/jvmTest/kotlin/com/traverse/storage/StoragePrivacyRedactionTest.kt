package com.traverse.storage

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
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StoragePrivacyRedactionTest {
    @Test
    fun persistedStorageEntitiesAndBundleRedactToString() = runTest {
        val rng = Random(404)
        val rideId = UuidV7.generate(1_770_000_000_000L, rng)
        val riderId = UuidV7.generate(1_770_000_000_001L, rng)
        val hexId = HexId.fromHexString("8a1f1d48a4b7fff")

        JvmStorageFactory.createInMemory().use { bundle ->
            assertEquals("JvmStorageBundle(<redacted>)", bundle.toString())

            val bikeId = UuidV7.generate(1_770_000_000_002L, rng)
            val scheduleId = UuidV7.generate(1_770_000_000_006L, rng)
            bundle.repository.saveBike(
                Bike(
                    id = bikeId,
                    name = "HomeCommuterBike",
                    createdAtMs = 1_000L,
                ),
            )
            bundle.repository.saveMaintenanceSchedule(
                MaintenanceSchedule(
                    id = scheduleId,
                    bikeId = bikeId,
                    componentName = "SecretWaxedChain",
                    intervalMeters = 300_000.0,
                ),
            )
            bundle.repository.upsertMaintenanceScheduleMeta(
                MaintenanceScheduleMetaRecord(
                    scheduleId = scheduleId.value,
                    presetKind = "CHAIN",
                    notes = "PrivateGarageShelfNote",
                    lastAlertedCycleToken = "token-secret-42",
                    createdAtMs = 1_500L,
                ),
            )
            bundle.repository.recordMaintenanceServiceAndHistory(
                historyEntryId = UuidV7.generate(1_770_000_000_007L, rng).value,
                bikeId = bikeId.value,
                scheduleId = scheduleId.value,
                componentName = "SecretWaxedChain",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 2_000L,
                backupEligibleOdometerMeters = 12_000.0,
                notes = "PrivateServiceMechanicNote",
            )
            bundle.repository.savePrivacyZone(
                PrivacyZone(
                    id = UuidV7.generate(1_770_000_000_003L, rng),
                    name = "SecretApartment",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 52.516275,
                    centerLonDeg = 13.377704,
                    radiusMeters = 500.0,
                    jitterLatDeg = 0.001,
                    jitterLonDeg = -0.001,
                    createdAtMs = 1_000L,
                ),
            )
            bundle.repository.saveRegionPack(
                RegionPack(
                    packId = "de-berlin-brandenburg",
                    name = "Berlin",
                    packVersion = "2026.12.1",
                    graphEpochId = "epoch-1",
                    hexDenominatorVersion = 1,
                    valhallaTileIds = listOf("2/000/123"),
                    totalRideableHexCount = 100L,
                    sizeBytes = 10_000L,
                    isHomePack = true,
                ),
            )
            bundle.repository.saveRide(
                Ride(
                    id = rideId,
                    riderId = riderId,
                    startedAtMs = 1_000L,
                    endedAtMs = 2_000L,
                    distanceMeters = 5_000.0,
                    startH3Res8 = HexId.fromHexString("881f1d48a3fffff"),
                    unlockedHexIds = setOf(hexId),
                    track = Track(
                        id = UuidV7.generate(1_770_000_000_004L, rng),
                        rideId = rideId,
                        segments = listOf(
                            TrackSegment(0, listOf(TrackPoint(52.516275, 13.377704, 1_500L))),
                        ),
                    ),
                    provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
                ),
            )

            bundle.repository.saveSavedRoute(
                SavedRouteRecord(
                    id = UuidV7.generate(1_770_000_000_005L, rng).value,
                    title = "SecretMorningLoop",
                    regionPackId = "de-berlin-brandenburg",
                    encodedPolyline6 = "u{~vFvyys@fS]",
                    waypointsJson = """[{"lat":52.516275,"lon":13.377704}]""",
                    distanceMeters = 18_400.0,
                    elevationGainMeters = 145.0,
                    estimatedMinutes = 52,
                    bikeProfile = "GRAVEL",
                    roadPreference = "BALANCED",
                    routeOptimization = "UNEXPLORED",
                    isLoop = true,
                    isFavorite = true,
                    sourceKind = SavedRouteRecord.SOURCE_USER_PLANNED,
                    createdAtMs = 1_000L,
                    lastUsedAtMs = 2_000L,
                ),
            )

            val rendered = buildString {
                append(bundle.toString())
                append(bundle.repository.getAllRides().toString())
                append(bundle.repository.getAllBikes().toString())
                append(bundle.repository.getAllPrivacyZones().toString())
                append(bundle.repository.getAllRegionPacks().toString())
                append(bundle.repository.getLiveUnlockedHexes().toString())
                append(bundle.repository.listSavedRoutes().toString())
                append(bundle.repository.listMaintenanceScheduleMetaForBike(bikeId.value).toString())
                append(bundle.repository.listMaintenanceHistoryForBike(bikeId.value).toString())
            }

            for (secret in listOf(
                "52.516",
                "13.377",
                "8a1f1d48a4b7fff",
                "SecretApartment",
                "de-berlin-brandenburg",
                "HomeCommuterBike",
                "SecretMorningLoop",
                "u{~vFvyys",
                "PrivateGarageShelfNote",
                "PrivateServiceMechanicNote",
                "SecretWaxedChain",
                "token-secret-42",
            )) {
                assertFalse(rendered.contains(secret), "Storage entity toString() leaked '$secret': $rendered")
            }
        }
    }
}
