package com.traverse.storage.backup

import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.Bike
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.ports.StoragePort
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Thrown when an Atlas Backup archive fails security validation (zip-slip, bomb caps, or forged HealthKit PHI). */
class AtlasBackupSecurityException(message: String) : IllegalArgumentException(message)

/** Platform-neutral ZIP codec contract (JVM implementation uses `java.util.zip`). */
interface ZipArchiveCodec {
    fun encode(entries: Map<String, ByteArray>): ByteArray

    fun decode(zipBytes: ByteArray): Map<String, ByteArray>
}

/** Hardened path-traversal and decompression-cap validator for untrusted `.zip` archives (ADR-003 §2.1 & §2.4). */
object ZipEntryValidator {
    const val MAX_ENTRY_COUNT: Int = 64
    const val MAX_SINGLE_ENTRY_BYTES: Long = 64L * 1024L * 1024L
    const val MAX_TOTAL_UNCOMPRESSED_BYTES: Long = 256L * 1024L * 1024L

    /**
     * Rejects any zip-slip or path-traversal attempt (`../`, `..\`, leading `/` or `\`,
     * Windows drive prefixes, null bytes, or backslashes).
     */
    fun validateEntryPath(rawPath: String) {
        if (rawPath.isBlank()) {
            throw AtlasBackupSecurityException("Blank ZIP entry path is forbidden")
        }
        if ('\u0000' in rawPath) {
            throw AtlasBackupSecurityException("Null byte in ZIP entry path: '$rawPath'")
        }
        if (rawPath.startsWith("/") || rawPath.startsWith("\\")) {
            throw AtlasBackupSecurityException("Absolute ZIP entry path is forbidden: '$rawPath'")
        }
        if ('\\' in rawPath) {
            throw AtlasBackupSecurityException("Backslash in ZIP entry path is forbidden: '$rawPath'")
        }
        if (rawPath.length >= 2 && rawPath[1] == ':') {
            throw AtlasBackupSecurityException("Drive-letter ZIP entry path is forbidden: '$rawPath'")
        }
        val segments = rawPath.split('/')
        for (segment in segments) {
            if (segment == ".." || segment == ".") {
                throw AtlasBackupSecurityException("Path traversal segment in ZIP entry: '$rawPath'")
            }
        }
    }
}

@Serializable
data class AtlasBackupManifest(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val exportedAtMs: Long,
    val includesHealthKitData: Boolean = false,
    val rideCount: Int,
    val bikeCount: Int,
    val privacyZoneCount: Int,
    val regionPackCount: Int,
) {
    init {
        require(formatVersion == CURRENT_FORMAT_VERSION) {
            "Unsupported Atlas Backup formatVersion: $formatVersion"
        }
        if (includesHealthKitData) {
            throw AtlasBackupSecurityException("Atlas Backup manifest MUST NOT include HealthKit PHI")
        }
    }

    companion object {
        const val CURRENT_FORMAT_VERSION: Int = 1
    }
}

data class AtlasRestoreSummary(
    val restoredRides: Int,
    val restoredBikes: Int,
    val restoredPrivacyZones: Int,
    val restoredRegionPacks: Int,
    val rebuiltUnlockedHexCount: Int,
)

/**
 * Manual `.zip` Atlas Backup/Restore service (`D-47 A`, ADR-003 §2.1).
 *
 * Guarantees:
 * - Exports strictly from `main.sqlite` (`NATIVE_GPS` + `FILE_IMPORT_*` Rides, Tracks, Bikes,
 *   Privacy Zones, Region Packs, Entitlement & Quota metadata) with **0** `APPLE_HEALTHKIT` records.
 * - Restores idempotently (repeating restore yields identical state with 0 duplicates) while
 *   rejecting zip-slip paths and forged HealthKit records.
 */
class AtlasBackupService(
    private val storage: StoragePort,
    private val zipCodec: ZipArchiveCodec,
    private val deduplicator: MultiSourceDeduplicator = MultiSourceDeduplicator(),
    private val json: Json = BACKUP_JSON,
) {
    suspend fun exportBackupZip(exportedAtMs: Long): ByteArray {
        val mainRides = storage.getMainRidesOnly()
        if (mainRides.any { it.provenance.sourceProvider.isHealthKit }) {
            throw AtlasBackupSecurityException("Refusing to export APPLE_HEALTHKIT PHI in Atlas Backup")
        }

        val bikes = storage.getAllBikes()
        val privacyZones = storage.getAllPrivacyZones()
        val regionPacks = storage.getAllRegionPacks()
        val entitlementState = storage.getEntitlementState()
        val quotaState = storage.getQuotaState()

        val manifest = AtlasBackupManifest(
            formatVersion = AtlasBackupManifest.CURRENT_FORMAT_VERSION,
            exportedAtMs = exportedAtMs,
            includesHealthKitData = false,
            rideCount = mainRides.size,
            bikeCount = bikes.size,
            privacyZoneCount = privacyZones.size,
            regionPackCount = regionPacks.size,
        )

        val entries = linkedMapOf(
            ENTRY_MANIFEST to json.encodeToString(manifest).encodeToByteArray(),
            ENTRY_BIKES to json.encodeToString(bikes).encodeToByteArray(),
            ENTRY_PRIVACY_ZONES to json.encodeToString(privacyZones).encodeToByteArray(),
            ENTRY_REGION_PACKS to json.encodeToString(regionPacks).encodeToByteArray(),
            ENTRY_RIDES to json.encodeToString(mainRides).encodeToByteArray(),
            ENTRY_ENTITLEMENT_STATE to json.encodeToString(entitlementState).encodeToByteArray(),
            ENTRY_QUOTA_STATE to json.encodeToString(quotaState).encodeToByteArray(),
        )
        return zipCodec.encode(entries)
    }

    suspend fun restoreBackupZip(zipBytes: ByteArray): AtlasRestoreSummary {
        val rawEntries = zipCodec.decode(zipBytes)
        if (rawEntries.size > ZipEntryValidator.MAX_ENTRY_COUNT) {
            throw AtlasBackupSecurityException("Archive exceeds max entry count (${rawEntries.size})")
        }
        for (entryName in rawEntries.keys) {
            ZipEntryValidator.validateEntryPath(entryName)
            if (entryName !in ALLOWED_ENTRIES) {
                throw AtlasBackupSecurityException("Unexpected entry in Atlas Backup archive: '$entryName'")
            }
        }

        val manifestBytes = rawEntries[ENTRY_MANIFEST]
            ?: throw AtlasBackupSecurityException("Atlas Backup archive is missing $ENTRY_MANIFEST")
        val manifest = json.decodeFromString<AtlasBackupManifest>(manifestBytes.decodeToString())

        val bikes = rawEntries[ENTRY_BIKES]?.let { json.decodeFromString<List<Bike>>(it.decodeToString()) }
            ?: emptyList()
        val privacyZones =
            rawEntries[ENTRY_PRIVACY_ZONES]?.let { json.decodeFromString<List<PrivacyZone>>(it.decodeToString()) }
                ?: emptyList()
        val regionPacks =
            rawEntries[ENTRY_REGION_PACKS]?.let { json.decodeFromString<List<RegionPack>>(it.decodeToString()) }
                ?: emptyList()
        val rides = rawEntries[ENTRY_RIDES]?.let { json.decodeFromString<List<Ride>>(it.decodeToString()) }
            ?: emptyList()
        val entitlementState =
            rawEntries[ENTRY_ENTITLEMENT_STATE]?.let {
                json.decodeFromString<PersistedEntitlementState>(it.decodeToString())
            }
        val quotaState =
            rawEntries[ENTRY_QUOTA_STATE]?.let { json.decodeFromString<QuotaState>(it.decodeToString()) }

        // Defense-in-depth: never allow HealthKit PHI to sneak into main.sqlite via crafted backup.
        if (rides.any { it.provenance.sourceProvider.isHealthKit }) {
            throw AtlasBackupSecurityException("Backup archive contains forbidden APPLE_HEALTHKIT Ride records")
        }
        if (rides.size != manifest.rideCount ||
            bikes.size != manifest.bikeCount ||
            privacyZones.size != manifest.privacyZoneCount ||
            regionPacks.size != manifest.regionPackCount
        ) {
            throw AtlasBackupSecurityException("Atlas Backup manifest counts do not match archive contents")
        }

        // Idempotent upsert of all main-database entities, reconciling Bike cumulative distance
        // against the full merged non-HK Ride set while preserving any pre-existing base odometer offset.
        val existingMainRidesBeforeRestore = storage.getMainRidesOnly()
        val existingBikesBeforeRestore = storage.getAllBikes().associateBy { it.id }

        privacyZones.forEach { storage.savePrivacyZone(it) }
        regionPacks.forEach { storage.saveRegionPack(it) }

        // Deduplicate restored main rides against existing main rides so restoring an older GPX backup
        // never re-introduces a duplicate alongside a higher-priority FIT/NATIVE_GPS ride.
        val currentMainRides = storage.getMainRidesOnly().toMutableList()
        var restoredRideCount = 0
        for (ride in rides) {
            when (val decision = deduplicator.evaluate(ride, currentMainRides)) {
                is DeduplicationDecision.SkipSelfWrite -> Unit
                is DeduplicationDecision.IdempotentUpdate -> {
                    storage.saveRide(ride)
                    val idx = currentMainRides.indexOfFirst { it.id == ride.id }
                    if (idx >= 0) currentMainRides[idx] = ride
                    restoredRideCount += 1
                }

                is DeduplicationDecision.KeepAsDistinct -> {
                    storage.saveRide(ride)
                    currentMainRides += ride
                    restoredRideCount += 1
                }

                is DeduplicationDecision.MergeDuplicate -> {
                    if (decision.upgradedExistingRide) {
                        storage.saveRide(decision.winner)
                        storage.deleteRide(decision.loser.id)
                        currentMainRides.removeAll { it.id == decision.loser.id }
                        currentMainRides += decision.winner
                        restoredRideCount += 1
                    }
                }
            }
        }

        val mergedMainRides = storage.getMainRidesOnly()
        bikes.forEach { backupBike ->
            val backupBikeRidesMeters = rides
                .filter { it.bikeId == backupBike.id }
                .sumOf { it.distanceMeters }
            val backupBaseOdometer = (backupBike.cumulativeDistanceMeters - backupBikeRidesMeters).coerceAtLeast(0.0)

            val existingBike = existingBikesBeforeRestore[backupBike.id]
            val existingBaseOdometer = if (existingBike != null) {
                val existingBikeRidesMeters = existingMainRidesBeforeRestore
                    .filter { it.bikeId == backupBike.id }
                    .sumOf { it.distanceMeters }
                (existingBike.cumulativeDistanceMeters - existingBikeRidesMeters).coerceAtLeast(0.0)
            } else {
                0.0
            }

            val mergedBikeRidesMeters = mergedMainRides
                .filter { it.bikeId == backupBike.id }
                .sumOf { it.distanceMeters }
            val reconciledDistance = maxOf(backupBaseOdometer, existingBaseOdometer) + mergedBikeRidesMeters
            storage.saveBike(backupBike.copy(cumulativeDistanceMeters = reconciledDistance))
        }

        entitlementState?.let { storage.saveEntitlementState(it) }
        quotaState?.let { storage.saveQuotaState(it) }

        val rebuilt = storage.rebuildUnlockedHexes()
        return AtlasRestoreSummary(
            restoredRides = restoredRideCount,
            restoredBikes = bikes.size,
            restoredPrivacyZones = privacyZones.size,
            restoredRegionPacks = regionPacks.size,
            rebuiltUnlockedHexCount = rebuilt.size,
        )
    }

    companion object {
        const val ENTRY_MANIFEST: String = "manifest.json"
        const val ENTRY_BIKES: String = "bikes.json"
        const val ENTRY_PRIVACY_ZONES: String = "privacy_zones.json"
        const val ENTRY_REGION_PACKS: String = "region_packs.json"
        const val ENTRY_RIDES: String = "rides.json"
        const val ENTRY_ENTITLEMENT_STATE: String = "entitlement_state.json"
        const val ENTRY_QUOTA_STATE: String = "quota_state.json"

        val ALLOWED_ENTRIES: Set<String> = setOf(
            ENTRY_MANIFEST,
            ENTRY_BIKES,
            ENTRY_PRIVACY_ZONES,
            ENTRY_REGION_PACKS,
            ENTRY_RIDES,
            ENTRY_ENTITLEMENT_STATE,
            ENTRY_QUOTA_STATE,
        )

        val BACKUP_JSON: Json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = false
            prettyPrint = false
        }
    }
}
