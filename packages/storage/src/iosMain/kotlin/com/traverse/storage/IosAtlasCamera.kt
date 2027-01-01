package com.traverse.storage

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.packs.CameraRegionContext
import com.traverse.domain.packs.WorldCameraContextResolver
import com.traverse.domain.packs.WorldRegionPackDescriptor
import com.traverse.domain.quest.RegionBBox

class IosAtlasPack(
    val packId: String,
    val displayName: String,
    minLat: Double,
    maxLat: Double,
    minLon: Double,
    maxLon: Double,
    sizeBytes: Long,
    installed: Boolean,
    val total: Long,
    val unlocked: Int?,
    downloadProgress: Double?,
) {
    internal val descriptor = WorldRegionPackDescriptor(
        packId, displayName, RegionBBox(minLat, maxLat, minLon, maxLon),
        sizeBytes, total, installed, downloadProgress,
    )
}

class IosAtlasViewContext internal constructor(
    val packId: String? = null,
    val displayName: String? = null,
    val unlocked: Int? = null,
    val total: Long? = null,
    val fraction: Double? = null,
    val offerBytes: Long? = null,
    val downloadProgress: Double? = null,
    val downloadedCount: Int? = null,
)

class IosAtlasCamera {
    private var previous: CameraRegionContext? = null

    fun resolve(
        latitude: Double,
        longitude: Double,
        zoom: Double,
        packs: List<IosAtlasPack>,
        globalUnlocked: Int?,
    ): IosAtlasViewContext {
        val counts = packs.mapNotNull { p -> p.unlocked?.let { p.packId to it } }.toMap()
        val result = WorldCameraContextResolver.resolve(
            GeoCoordinate(latitude, longitude), zoom, packs.map { it.descriptor },
            globalUnlocked ?: 0, counts, previous,
        )
        previous = result
        // Missing measurements must stay unknown even though the domain defaults counts to zero.
        return when (result) {
            is CameraRegionContext.WorldOverview -> IosAtlasViewContext(
                unlocked = globalUnlocked, downloadedCount = result.downloadedPackCount,
            )
            is CameraRegionContext.InstalledRegion -> IosAtlasViewContext(
                result.packId, result.displayName, counts[result.packId],
                result.totalRideableHexCount.takeIf { it > 0 },
                result.unlockedFraction.takeIf { result.packId in counts && result.totalRideableHexCount > 0 },
            )
            is CameraRegionContext.UndownloadedCatalogRegion -> IosAtlasViewContext(
                result.packId, result.displayName, offerBytes = result.sizeBytes,
                downloadProgress = result.downloadProgressFraction,
            )
        }
    }
}
