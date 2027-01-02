package com.traverse.storage.backup

import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.Bike
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.ports.updateQuota
import com.traverse.storage.MaintenanceHistoryRecord
import com.traverse.storage.MaintenanceScheduleMetaRecord
import com.traverse.storage.SavedRouteRecord
import com.traverse.storage.SavedRouteStorage
import com.traverse.storage.SmartGarageStorage
import com.traverse.storage.StorageRepository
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
    const val MAX_ENTRY_COUNT: Int = 256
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
    val rideChunkCount: Int = 1,
    val bikeCount: Int,
    val privacyZoneCount: Int,
    val regionPackCount: Int,
    val maintenanceScheduleCount: Int = 0,
    val savedRouteCount: Int = 0,
    val maintenanceScheduleMetaCount: Int = 0,
    val maintenanceHistoryCount: Int = 0,
    val checksums: Map<String, String> = emptyMap(),
) {
    init {
        require(formatVersion in MIN_SUPPORTED_FORMAT_VERSION..CURRENT_FORMAT_VERSION) {
            "Unsupported Atlas Backup formatVersion: $formatVersion"
        }
        require(rideChunkCount >= 1) {
            "Atlas Backup rideChunkCount must be >= 1"
        }
        require(
            rideCount >= 0 &&
                bikeCount >= 0 &&
                privacyZoneCount >= 0 &&
                regionPackCount >= 0 &&
                maintenanceScheduleCount >= 0 &&
                savedRouteCount >= 0 &&
                maintenanceScheduleMetaCount >= 0 &&
                maintenanceHistoryCount >= 0,
        ) {
            "Atlas Backup counts must be non-negative"
        }
        if (includesHealthKitData) {
            throw AtlasBackupSecurityException("Atlas Backup manifest MUST NOT include HealthKit PHI")
        }
    }

    companion object {
        const val MIN_SUPPORTED_FORMAT_VERSION: Int = 1
        const val CURRENT_FORMAT_VERSION: Int = 4
    }
}

data class AtlasRestoreSummary(
    val restoredRides: Int,
    val restoredBikes: Int,
    val restoredPrivacyZones: Int,
    val restoredRegionPacks: Int,
    val rebuiltUnlockedHexCount: Int,
    val restoredMaintenanceSchedules: Int = 0,
    val restoredSavedRoutes: Int = 0,
    val restoredMaintenanceScheduleMeta: Int = 0,
    val restoredMaintenanceHistory: Int = 0,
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
    deduplicator: MultiSourceDeduplicator = MultiSourceDeduplicator(),
    maxRideChunkBytes: Int = DEFAULT_MAX_RIDE_CHUNK_BYTES,
    json: Json = BACKUP_JSON,
) {
    private val contents = Contents(storage, deduplicator, maxRideChunkBytes, json)

    suspend fun exportBackupZip(exportedAtMs: Long): ByteArray {
        val entries = if (storage is StorageRepository) {
            storage.inMainTransaction { contents.exportEntries(exportedAtMs) }
        } else {
            contents.exportEntries(exportedAtMs)
        }
        return zipCodec.encode(entries)
    }

    suspend fun restoreBackupZip(zipBytes: ByteArray): AtlasRestoreSummary =
        restoreBackupZip(zipBytes, preserveLocal = false)

    suspend fun restoreBackupZip(zipBytes: ByteArray, preserveLocal: Boolean): AtlasRestoreSummary {
        val entries = zipCodec.decode(zipBytes)
        return if (storage is StorageRepository) {
            storage.inStorageTransaction {
                contents.restoreEntries(entries, preserveLocal = preserveLocal)
            }
        } else {
            contents.restoreEntries(entries, preserveLocal = preserveLocal)
        }
    }

    internal class Contents(
        private val storage: StoragePort,
        private val deduplicator: MultiSourceDeduplicator = MultiSourceDeduplicator(),
        private val maxRideChunkBytes: Int = DEFAULT_MAX_RIDE_CHUNK_BYTES,
        private val json: Json = BACKUP_JSON,
    ) {
        private val savedRouteStorage: SavedRouteStorage? = storage as? SavedRouteStorage
        private val smartGarageStorage: SmartGarageStorage? = storage as? SmartGarageStorage

        init {
            require(maxRideChunkBytes in 1024..ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES.toInt()) {
                "maxRideChunkBytes must be between 1024 and ${ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES}"
            }
        }

        suspend fun exportEntries(exportedAtMs: Long): Map<String, ByteArray> {
            val mainRides = storage.getMainRidesOnly()
            if (mainRides.any { it.provenance.sourceProvider.isHealthKit }) {
                throw AtlasBackupSecurityException("Refusing to export APPLE_HEALTHKIT PHI in Atlas Backup")
            }

            val savedRoutes = savedRouteStorage?.listSavedRoutes().orEmpty()
            if (savedRoutes.any { SavedRouteRecord.isForbiddenHealthKitSource(it.sourceKind) }) {
                throw AtlasBackupSecurityException("Refusing to export APPLE_HEALTHKIT PHI in Saved Routes backup")
            }

            val bikes = storage.getAllBikes()
            val exportedBikeIds = bikes.mapTo(HashSet()) { it.id }
            val exportedBikeIdStrings = bikes.mapTo(HashSet()) { it.id.value }
            val maintenanceSchedules = storage.getAllMaintenanceSchedules()
                .filter { it.bikeId in exportedBikeIds }
            val exportedScheduleIdStrings = maintenanceSchedules.mapTo(HashSet()) { it.id.value }
            val exportedScheduleBikeById = maintenanceSchedules.associate { it.id.value to it.bikeId.value }
            val maintenanceScheduleMeta = smartGarageStorage?.listAllMaintenanceScheduleMeta().orEmpty()
                .filter { it.scheduleId in exportedScheduleIdStrings }
            if (maintenanceScheduleMeta.any { SavedRouteRecord.isForbiddenHealthKitSource(it.presetKind) }) {
                throw AtlasBackupSecurityException("Refusing to export APPLE_HEALTHKIT PHI in maintenance schedule meta")
            }
            val maintenanceHistory = smartGarageStorage?.listAllMaintenanceHistory().orEmpty()
                .filter { it.bikeId in exportedBikeIdStrings }
                .map { entry ->
                    if (entry.scheduleId != null && exportedScheduleBikeById[entry.scheduleId] != entry.bikeId) {
                        entry.copy(scheduleId = null)
                    } else {
                        entry
                    }
                }
            if (maintenanceHistory.any { SavedRouteRecord.isForbiddenHealthKitSource(it.presetKind) }) {
                throw AtlasBackupSecurityException("Refusing to export APPLE_HEALTHKIT PHI in maintenance history")
            }
            val privacyZones = storage.getAllPrivacyZones()
            // Region Pack binary map/routing files are excluded from backup (ADR-003 §2.1);
            // export catalog/home-pack metadata with isDownloaded = false so a new device never assumes missing files exist.
            val regionPacksForExport = storage.getAllRegionPacks().map { pack ->
                pack.copy(isDownloaded = false, downloadedAtMs = null)
            }
            val entitlementState = storage.getEntitlementState()
            val quotaState = storage.getQuotaState()

            val rideChunks = chunkRidesForExport(mainRides)
            val payloadEntries = LinkedHashMap<String, ByteArray>()
            payloadEntries[ENTRY_BIKES] = json.encodeToString(bikes).encodeToByteArray()
            payloadEntries[ENTRY_MAINTENANCE_SCHEDULES] = json.encodeToString(maintenanceSchedules).encodeToByteArray()
            payloadEntries[ENTRY_MAINTENANCE_SCHEDULE_META] =
                json.encodeToString(maintenanceScheduleMeta).encodeToByteArray()
            payloadEntries[ENTRY_MAINTENANCE_HISTORY] = json.encodeToString(maintenanceHistory).encodeToByteArray()
            payloadEntries[ENTRY_PRIVACY_ZONES] = json.encodeToString(privacyZones).encodeToByteArray()
            payloadEntries[ENTRY_REGION_PACKS] = json.encodeToString(regionPacksForExport).encodeToByteArray()
            payloadEntries[ENTRY_SAVED_ROUTES] = json.encodeToString(savedRoutes).encodeToByteArray()
            payloadEntries[ENTRY_ENTITLEMENT_STATE] = json.encodeToString(entitlementState).encodeToByteArray()
            payloadEntries[ENTRY_QUOTA_STATE] = json.encodeToString(quotaState).encodeToByteArray()
            if (rideChunks.size == 1) {
                payloadEntries[ENTRY_RIDES] = rideChunks.single()
            } else {
                rideChunks.forEachIndexed { index, chunkBytes ->
                    payloadEntries[rideChunkEntryName(index)] = chunkBytes
                }
            }

            val checksums = LinkedHashMap<String, String>()
            for (name in payloadEntries.keys.sorted()) {
                checksums[name] = Sha256.hex(payloadEntries.getValue(name))
            }

            val manifest = AtlasBackupManifest(
                formatVersion = AtlasBackupManifest.CURRENT_FORMAT_VERSION,
                exportedAtMs = exportedAtMs,
                includesHealthKitData = false,
                rideCount = mainRides.size,
                rideChunkCount = rideChunks.size,
                bikeCount = bikes.size,
                privacyZoneCount = privacyZones.size,
                regionPackCount = regionPacksForExport.size,
                maintenanceScheduleCount = maintenanceSchedules.size,
                savedRouteCount = savedRoutes.size,
                maintenanceScheduleMetaCount = maintenanceScheduleMeta.size,
                maintenanceHistoryCount = maintenanceHistory.size,
                checksums = checksums,
            )

            val entries = LinkedHashMap<String, ByteArray>()
            entries[ENTRY_MANIFEST] = json.encodeToString(manifest).encodeToByteArray()
            entries.putAll(payloadEntries)

            // Enforce restore limits at export time so export NEVER emits an unrestorable archive.
            if (entries.size > ZipEntryValidator.MAX_ENTRY_COUNT) {
                throw AtlasBackupSecurityException(
                    "Exported backup exceeds maximum entry count (${entries.size} > ${ZipEntryValidator.MAX_ENTRY_COUNT})",
                )
            }
            var totalBytes = 0L
            for ((name, payload) in entries) {
                if (payload.size.toLong() > ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES) {
                    throw AtlasBackupSecurityException(
                        "Exported backup entry '$name' exceeds single-entry limit (${ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES} bytes)",
                    )
                }
                totalBytes += payload.size.toLong()
            }
            if (totalBytes > ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES) {
                throw AtlasBackupSecurityException(
                    "Exported backup exceeds maximum total uncompressed size (${ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES} bytes)",
                )
            }

            return entries
        }

        suspend fun restoreEntries(
            rawEntries: Map<String, ByteArray>,
            preserveLocal: Boolean = false,
            hasLocalEntitlement: Boolean = false,
            hasLocalQuota: Boolean = false,
        ): AtlasRestoreSummary {
            if (rawEntries.size > ZipEntryValidator.MAX_ENTRY_COUNT) {
                throw AtlasBackupSecurityException("Archive exceeds max entry count (${rawEntries.size})")
            }
            for (entryName in rawEntries.keys) {
                ZipEntryValidator.validateEntryPath(entryName)
                if (!isAllowedEntryName(entryName)) {
                    throw AtlasBackupSecurityException("Unexpected entry in Atlas Backup archive: '$entryName'")
                }
            }

            val manifestBytes = rawEntries[ENTRY_MANIFEST]
                ?: throw AtlasBackupSecurityException("Atlas Backup archive is missing $ENTRY_MANIFEST")
            val manifest = json.decodeFromString<AtlasBackupManifest>(manifestBytes.decodeToString())
            verifyChecksums(rawEntries, manifest)

            val bikes = rawEntries[ENTRY_BIKES]?.let { json.decodeFromString<List<Bike>>(it.decodeToString()) }
                ?: emptyList()
            val maintenanceSchedules = if (manifest.formatVersion == 1) {
                if (ENTRY_MAINTENANCE_SCHEDULES in rawEntries || manifest.maintenanceScheduleCount != 0) {
                    throw AtlasBackupSecurityException("Atlas Backup v1 archive must not contain maintenance schedules")
                }
                emptyList()
            } else {
                rawEntries[ENTRY_MAINTENANCE_SCHEDULES]
                    ?.let { json.decodeFromString<List<MaintenanceSchedule>>(it.decodeToString()) }
                    ?: emptyList()
            }
            val savedRoutes = if (manifest.formatVersion < 3) {
                if (ENTRY_SAVED_ROUTES in rawEntries || manifest.savedRouteCount != 0) {
                    throw AtlasBackupSecurityException(
                        "Atlas Backup v${manifest.formatVersion} archive must not contain saved routes",
                    )
                }
                emptyList()
            } else {
                rawEntries[ENTRY_SAVED_ROUTES]?.let { raw ->
                    try {
                        json.decodeFromString<List<SavedRouteRecord>>(raw.decodeToString())
                    } catch (e: IllegalArgumentException) {
                        throw AtlasBackupSecurityException(
                            "Invalid or forbidden SavedRouteRecord in $ENTRY_SAVED_ROUTES: ${e.message}",
                        )
                    }
                } ?: emptyList()
            }
            val maintenanceScheduleMeta = if (manifest.formatVersion < 4) {
                if (ENTRY_MAINTENANCE_SCHEDULE_META in rawEntries || manifest.maintenanceScheduleMetaCount != 0) {
                    throw AtlasBackupSecurityException(
                        "Atlas Backup v${manifest.formatVersion} archive must not contain maintenance schedule metadata",
                    )
                }
                emptyList()
            } else {
                rawEntries[ENTRY_MAINTENANCE_SCHEDULE_META]?.let { raw ->
                    try {
                        json.decodeFromString<List<MaintenanceScheduleMetaRecord>>(raw.decodeToString())
                    } catch (e: IllegalArgumentException) {
                        throw AtlasBackupSecurityException(
                            "Invalid or forbidden MaintenanceScheduleMetaRecord in $ENTRY_MAINTENANCE_SCHEDULE_META: ${e.message}",
                        )
                    }
                } ?: emptyList()
            }
            val maintenanceHistory = if (manifest.formatVersion < 4) {
                if (ENTRY_MAINTENANCE_HISTORY in rawEntries || manifest.maintenanceHistoryCount != 0) {
                    throw AtlasBackupSecurityException(
                        "Atlas Backup v${manifest.formatVersion} archive must not contain maintenance history",
                    )
                }
                emptyList()
            } else {
                rawEntries[ENTRY_MAINTENANCE_HISTORY]?.let { raw ->
                    try {
                        json.decodeFromString<List<MaintenanceHistoryRecord>>(raw.decodeToString())
                    } catch (e: IllegalArgumentException) {
                        throw AtlasBackupSecurityException(
                            "Invalid or forbidden MaintenanceHistoryRecord in $ENTRY_MAINTENANCE_HISTORY: ${e.message}",
                        )
                    }
                } ?: emptyList()
            }
            val privacyZones =
                rawEntries[ENTRY_PRIVACY_ZONES]?.let { json.decodeFromString<List<PrivacyZone>>(it.decodeToString()) }
                    ?: emptyList()
            val regionPacks =
                rawEntries[ENTRY_REGION_PACKS]?.let { json.decodeFromString<List<RegionPack>>(it.decodeToString()) }
                    ?: emptyList()
            val rides = decodeRidesFromEntries(rawEntries, manifest)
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
            if (savedRoutes.any { SavedRouteRecord.isForbiddenHealthKitSource(it.sourceKind) }) {
                throw AtlasBackupSecurityException("Backup archive contains forbidden APPLE_HEALTHKIT SavedRoute records")
            }
            if (maintenanceScheduleMeta.any { SavedRouteRecord.isForbiddenHealthKitSource(it.presetKind) }) {
                throw AtlasBackupSecurityException(
                    "Backup archive contains forbidden APPLE_HEALTHKIT maintenance schedule metadata",
                )
            }
            if (maintenanceHistory.any { SavedRouteRecord.isForbiddenHealthKitSource(it.presetKind) }) {
                throw AtlasBackupSecurityException(
                    "Backup archive contains forbidden APPLE_HEALTHKIT maintenance history records",
                )
            }
            if (rides.size != manifest.rideCount ||
                bikes.size != manifest.bikeCount ||
                privacyZones.size != manifest.privacyZoneCount ||
                regionPacks.size != manifest.regionPackCount ||
                maintenanceSchedules.size != manifest.maintenanceScheduleCount ||
                savedRoutes.size != manifest.savedRouteCount ||
                maintenanceScheduleMeta.size != manifest.maintenanceScheduleMetaCount ||
                maintenanceHistory.size != manifest.maintenanceHistoryCount
            ) {
                throw AtlasBackupSecurityException("Atlas Backup manifest counts do not match archive contents")
            }

            val zonesToKeep = if (preserveLocal) storage.getAllPrivacyZones().mapTo(mutableSetOf()) { it.id } else emptySet()
            val packsToKeep = if (preserveLocal) storage.getAllRegionPacks().mapTo(mutableSetOf()) { it.packId } else emptySet()
            return mergeEntities(
                storage = storage,
                savedRouteStorage = savedRouteStorage,
                smartGarageStorage = smartGarageStorage,
                deduplicator = deduplicator,
                rides = rides,
                bikes = bikes,
                maintenanceSchedules = maintenanceSchedules,
                maintenanceScheduleMeta = maintenanceScheduleMeta,
                maintenanceHistory = maintenanceHistory,
                savedRoutes = savedRoutes,
                privacyZones = privacyZones.filterNot { it.id in zonesToKeep },
                regionPacks = regionPacks.filterNot { it.packId in packsToKeep },
                entitlementState = entitlementState.takeUnless { hasLocalEntitlement },
                quotaState = quotaState.takeUnless { hasLocalQuota },
                preserveLocal = preserveLocal,
            )
        }

        private fun verifyChecksums(
            rawEntries: Map<String, ByteArray>,
            manifest: AtlasBackupManifest,
        ) {
            if (manifest.formatVersion < 4) {
                if (manifest.checksums.isNotEmpty()) {
                    throw AtlasBackupSecurityException(
                        "Atlas Backup v${manifest.formatVersion} archive must not contain checksums",
                    )
                }
                return
            }
            if (ENTRY_MANIFEST in manifest.checksums) {
                throw AtlasBackupSecurityException("Atlas Backup checksums must not include $ENTRY_MANIFEST")
            }
            val payloadEntryNames = rawEntries.keys - ENTRY_MANIFEST
            if (manifest.checksums.keys != payloadEntryNames) {
                throw AtlasBackupSecurityException(
                    "Atlas Backup v4 checksums keys do not match archive payload entries",
                )
            }
            for ((entryName, expectedHex) in manifest.checksums) {
                val payload = rawEntries[entryName]
                    ?: throw AtlasBackupSecurityException(
                        "Atlas Backup checksum declared for missing entry '$entryName'",
                    )
                if (!SHA256_HEX_REGEX.matches(expectedHex)) {
                    throw AtlasBackupSecurityException(
                        "Invalid SHA-256 hex digest in manifest checksums for '$entryName'",
                    )
                }
                val actualHex = Sha256.hex(payload)
                if (!actualHex.equals(expectedHex, ignoreCase = true)) {
                    throw AtlasBackupSecurityException(
                        "SHA-256 checksum mismatch for Atlas Backup entry '$entryName'",
                    )
                }
            }
        }

        private fun chunkRidesForExport(rides: List<Ride>): List<ByteArray> {
            if (rides.isEmpty()) {
                return listOf("[]".encodeToByteArray())
            }
            val chunks = ArrayList<ByteArray>()
            val currentChunk = ArrayList<Ride>()
            var currentBytes = 2 // "[]"

            for (ride in rides) {
                val encodedSingle = json.encodeToString(ride).encodeToByteArray()
                if (encodedSingle.size + 2 > maxRideChunkBytes) {
                    throw AtlasBackupSecurityException(
                        "Single Ride ${ride.id} exceeds backup chunk limit ($maxRideChunkBytes bytes)",
                    )
                }
                val addedBytes = encodedSingle.size + if (currentChunk.isEmpty()) 0 else 1
                if (currentChunk.isNotEmpty() && currentBytes + addedBytes > maxRideChunkBytes) {
                    chunks += json.encodeToString(currentChunk).encodeToByteArray()
                    currentChunk.clear()
                    currentBytes = 2
                }
                currentChunk += ride
                currentBytes += encodedSingle.size + if (currentChunk.size == 1) 0 else 1
            }
            if (currentChunk.isNotEmpty()) {
                chunks += json.encodeToString(currentChunk).encodeToByteArray()
            }
            return chunks
        }

        private fun decodeRidesFromEntries(
            rawEntries: Map<String, ByteArray>,
            manifest: AtlasBackupManifest,
        ): List<Ride> {
            val chunkNames = rawEntries.keys.filter { RIDE_CHUNK_REGEX.matches(it) }.sorted()
            val hasSingleRidesEntry = ENTRY_RIDES in rawEntries
            if (hasSingleRidesEntry && chunkNames.isNotEmpty()) {
                throw AtlasBackupSecurityException("Backup archive mixes $ENTRY_RIDES with chunked ride entries")
            }
            if (chunkNames.isNotEmpty()) {
                if (chunkNames.size != manifest.rideChunkCount) {
                    throw AtlasBackupSecurityException(
                        "Backup archive ride chunk count (${chunkNames.size}) does not match manifest (${manifest.rideChunkCount})",
                    )
                }
                return chunkNames.flatMap { name ->
                    json.decodeFromString<List<Ride>>(rawEntries.getValue(name).decodeToString())
                }
            }
            if (manifest.rideChunkCount != 1) {
                throw AtlasBackupSecurityException(
                    "Backup archive missing chunked ride entries declared by manifest (${manifest.rideChunkCount})",
                )
            }
            return rawEntries[ENTRY_RIDES]?.let { json.decodeFromString<List<Ride>>(it.decodeToString()) }
                ?: emptyList()
        }

        private fun isAllowedEntryName(name: String): Boolean =
            name in ALLOWED_ENTRIES || RIDE_CHUNK_REGEX.matches(name)

        private fun rideChunkEntryName(index: Int): String =
            "rides/chunk_${index.toString().padStart(4, '0')}.json"

    }

    companion object {
        private fun mergeQuestUsage(local: List<Long>, archive: List<Long>): List<Long> {
            val localCounts = local.groupingBy { it }.eachCount()
            val archiveCounts = archive.groupingBy { it }.eachCount()
            return buildList {
                for (timestamp in (localCounts.keys + archiveCounts.keys).sorted()) {
                    val uses = maxOf(localCounts[timestamp] ?: 0, archiveCounts[timestamp] ?: 0)
                    repeat(uses) { add(timestamp) }
                }
            }
        }

        private suspend fun mergeEntities(
            storage: StoragePort,
            savedRouteStorage: SavedRouteStorage?,
            smartGarageStorage: SmartGarageStorage?,
            deduplicator: MultiSourceDeduplicator,
            rides: List<Ride>,
            bikes: List<Bike>,
            maintenanceSchedules: List<MaintenanceSchedule>,
            maintenanceScheduleMeta: List<MaintenanceScheduleMetaRecord>,
            maintenanceHistory: List<MaintenanceHistoryRecord>,
            savedRoutes: List<SavedRouteRecord>,
            privacyZones: List<PrivacyZone>,
            regionPacks: List<RegionPack>,
            entitlementState: PersistedEntitlementState?,
            quotaState: QuotaState?,
            preserveLocal: Boolean,
        ): AtlasRestoreSummary {
            // Idempotent upsert of all main-database entities, preserving local Region Pack installation state
            // (since binary map/routing pack files are never stored in .zip backups, ADR-003 §2.1) and
            // reconciling Bike cumulative distance against the full merged non-HK Ride set.
            val existingMainRidesBeforeRestore = storage.getMainRidesOnly()
            val preserveRideIds = if (preserveLocal) existingMainRidesBeforeRestore.mapTo(mutableSetOf()) { it.id } else emptySet()
            val existingBikesBeforeRestore = storage.getAllBikes().associateBy { it.id }
            val existingPacksBeforeRestore = storage.getAllRegionPacks().associateBy { it.packId }

            privacyZones.forEach { storage.savePrivacyZone(it) }
            regionPacks.forEach { archivedPack ->
                val localPack = existingPacksBeforeRestore[archivedPack.packId]
                val localInstalled = localPack?.isDownloaded == true && localPack.packVersion == archivedPack.packVersion
                storage.saveRegionPack(
                    archivedPack.copy(
                        isDownloaded = localInstalled,
                        downloadedAtMs = if (localInstalled) localPack?.downloadedAtMs else null,
                    ),
                )
            }

            // Ensure every backed-up bike row exists before ride ingestion without clobbering existing mileage yet.
            bikes.forEach { backupBike ->
                if (backupBike.id !in existingBikesBeforeRestore) {
                    storage.saveBike(backupBike.copy(cumulativeDistanceMeters = 0.0))
                }
            }

            // Delegate to StoragePort.ingestRideWithDeduplication so both same-DB (GPX/FIT) and cross-DB
            // (GPX vs existing APPLE_HEALTHKIT with hk_supersedes_main_ride & Graduation Rule) deduplication apply uniformly.
            var restoredRideCount = 0
            for (ride in rides) {
                if (ride.id in preserveRideIds) continue
                val decision = if (storage is StorageRepository) {
                    storage.ingestRideWithDeduplication(ride, deduplicator, measureOpeningDelta = false)
                } else {
                    storage.ingestRideWithDeduplication(ride, deduplicator)
                }
                when (decision) {
                    is DeduplicationDecision.SkipSelfWrite -> Unit
                    is DeduplicationDecision.IdempotentUpdate,
                    is DeduplicationDecision.KeepAsDistinct,
                    -> restoredRideCount += 1

                    is DeduplicationDecision.MergeDuplicate -> {
                        if (decision.upgradedExistingRide || decision.winner.provenance.sourceProvider.isHealthKit) {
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
                val bike = if (preserveLocal) existingBike ?: backupBike else backupBike
                storage.saveBike(bike.copy(cumulativeDistanceMeters = reconciledDistance))
            }

            val existingOrRestoredBikeIds = LinkedHashSet<UuidV7>(existingBikesBeforeRestore.keys).apply {
                bikes.forEach { add(it.id) }
            }
            val preserveScheduleIds = if (preserveLocal) {
                storage.getAllMaintenanceSchedules().mapTo(HashSet()) { it.id }
            } else {
                emptySet()
            }
            val eligibleSchedules = maintenanceSchedules.filter { schedule ->
                schedule.bikeId in existingOrRestoredBikeIds && schedule.id !in preserveScheduleIds
            }
            eligibleSchedules.forEach { storage.saveMaintenanceSchedule(it) }

            val restoredMaintenanceScheduleMetaCount: Int
            val restoredMaintenanceHistoryCount: Int
            if (smartGarageStorage != null) {
                val existingOrRestoredBikeIdStrings = existingOrRestoredBikeIds.mapTo(HashSet()) { it.value }
                val existingOrRestoredSchedules = storage.getAllMaintenanceSchedules()
                val existingOrRestoredScheduleIdStrings = existingOrRestoredSchedules
                    .mapTo(HashSet()) { it.id.value }
                val existingOrRestoredScheduleBikeById = existingOrRestoredSchedules
                    .associate { it.id.value to it.bikeId.value }
                val preserveMetaScheduleIds = if (preserveLocal) {
                    smartGarageStorage.listAllMaintenanceScheduleMeta().mapTo(HashSet()) { it.scheduleId }
                } else {
                    emptySet()
                }
                val eligibleMeta = maintenanceScheduleMeta.filter { meta ->
                    meta.scheduleId in existingOrRestoredScheduleIdStrings &&
                        meta.scheduleId !in preserveMetaScheduleIds
                }
                eligibleMeta.forEach { smartGarageStorage.upsertMaintenanceScheduleMeta(it) }
                restoredMaintenanceScheduleMetaCount = eligibleMeta.size

                val preserveHistoryIds = if (preserveLocal) {
                    smartGarageStorage.listAllMaintenanceHistory().mapTo(HashSet()) { it.id }
                } else {
                    emptySet()
                }
                val eligibleHistory = maintenanceHistory
                    .filter { entry ->
                        entry.bikeId in existingOrRestoredBikeIdStrings && entry.id !in preserveHistoryIds
                    }
                    .map { entry ->
                        if (entry.scheduleId != null && existingOrRestoredScheduleBikeById[entry.scheduleId] != entry.bikeId) {
                            entry.copy(scheduleId = null)
                        } else {
                            entry
                        }
                    }
                eligibleHistory.forEach { smartGarageStorage.insertMaintenanceHistoryEntry(it) }
                restoredMaintenanceHistoryCount = eligibleHistory.size
            } else {
                restoredMaintenanceScheduleMetaCount = 0
                restoredMaintenanceHistoryCount = 0
            }

            val restoredSavedRouteCount = if (savedRouteStorage != null) {
                val preserveRouteIds = if (preserveLocal) {
                    savedRouteStorage.listSavedRoutes().mapTo(HashSet()) { it.id }
                } else {
                    emptySet()
                }
                val eligibleRoutes = savedRoutes.filterNot { it.id in preserveRouteIds }
                eligibleRoutes.forEach { route ->
                    savedRouteStorage.saveSavedRoute(route, originSource = route.sourceKind)
                }
                eligibleRoutes.size
            } else {
                0
            }

            entitlementState?.let { storage.saveEntitlementState(it) }
            quotaState?.let { archive ->
                storage.updateQuota { local, _ ->
                    val switchOrder = compareValues(local.lastHomePackSwitchEpochMs, archive.lastHomePackSwitchEpochMs)
                    QuotaState(
                        onboardingFirstQuestUsed = local.onboardingFirstQuestUsed || archive.onboardingFirstQuestUsed,
                        smartQuestUsageEpochMs = mergeQuestUsage(local.smartQuestUsageEpochMs, archive.smartQuestUsageEpochMs),
                        maxSeenWallClockMs = maxOf(local.maxSeenWallClockMs, archive.maxSeenWallClockMs),
                        lastHomePackSwitchEpochMs = if (switchOrder < 0) archive.lastHomePackSwitchEpochMs else local.lastHomePackSwitchEpochMs,
                        homeRegionPackId = when {
                            switchOrder < 0 -> archive.homeRegionPackId
                            switchOrder > 0 -> local.homeRegionPackId
                            else -> local.homeRegionPackId ?: archive.homeRegionPackId
                        },
                    )
                }
            }

            val rebuilt = storage.rebuildUnlockedHexes()
            return AtlasRestoreSummary(
                restoredRides = restoredRideCount,
                restoredBikes = bikes.size,
                restoredPrivacyZones = privacyZones.size,
                restoredRegionPacks = regionPacks.size,
                rebuiltUnlockedHexCount = rebuilt.size,
                restoredMaintenanceSchedules = eligibleSchedules.size,
                restoredSavedRoutes = restoredSavedRouteCount,
                restoredMaintenanceScheduleMeta = restoredMaintenanceScheduleMetaCount,
                restoredMaintenanceHistory = restoredMaintenanceHistoryCount,
            )
        }

        const val CURRENT_FORMAT_VERSION: Int = AtlasBackupManifest.CURRENT_FORMAT_VERSION
        const val DEFAULT_MAX_RIDE_CHUNK_BYTES: Int = 16 * 1024 * 1024
        const val ENTRY_MANIFEST: String = "manifest.json"
        const val ENTRY_BIKES: String = "bikes.json"
        const val ENTRY_MAINTENANCE_SCHEDULES: String = "maintenance_schedules.json"
        const val ENTRY_MAINTENANCE_SCHEDULE_META: String = "maintenance_schedule_meta.json"
        const val ENTRY_MAINTENANCE_HISTORY: String = "maintenance_history.json"
        const val ENTRY_PRIVACY_ZONES: String = "privacy_zones.json"
        const val ENTRY_REGION_PACKS: String = "region_packs.json"
        const val ENTRY_SAVED_ROUTES: String = "saved_routes.json"
        const val ENTRY_RIDES: String = "rides.json"
        const val ENTRY_ENTITLEMENT_STATE: String = "entitlement_state.json"
        const val ENTRY_QUOTA_STATE: String = "quota_state.json"

        private val RIDE_CHUNK_REGEX: Regex = Regex("""^rides/chunk_\d{4}\.json$""")
        private val SHA256_HEX_REGEX: Regex = Regex("""^[0-9a-fA-F]{64}$""")

        val ALLOWED_ENTRIES: Set<String> = setOf(
            ENTRY_MANIFEST,
            ENTRY_BIKES,
            ENTRY_MAINTENANCE_SCHEDULES,
            ENTRY_MAINTENANCE_SCHEDULE_META,
            ENTRY_MAINTENANCE_HISTORY,
            ENTRY_PRIVACY_ZONES,
            ENTRY_REGION_PACKS,
            ENTRY_SAVED_ROUTES,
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
