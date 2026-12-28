package com.traverse.domain.packs

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.quest.RegionBBox
import kotlinx.serialization.Serializable

/**
 * Geographic catalog grouping for multi-pack region management (strictly pre-2014 Russia borders + Belarus).
 */
@Serializable
enum class RegionGroup(
    val code: String,
    val displayTitleRu: String,
    val sortOrder: Int,
) {
    CFO(code = "cfo", displayTitleRu = "Центральный ФО", sortOrder = 0),
    SZFO(code = "szfo", displayTitleRu = "Северо-Западный ФО", sortOrder = 1),
    PFO(code = "pfo", displayTitleRu = "Приволжский ФО", sortOrder = 2),
    YUFO(code = "yufo", displayTitleRu = "Южный ФО", sortOrder = 3),
    UFO(code = "ufo", displayTitleRu = "Уральский ФО", sortOrder = 4),
    SFO(code = "sfo", displayTitleRu = "Сибирский ФО", sortOrder = 5),
    DFO(code = "dfo", displayTitleRu = "Дальневосточный ФО", sortOrder = 6),
    SKFO(code = "skfo", displayTitleRu = "Северо-Кавказский ФО", sortOrder = 7),
    BELARUS(code = "belarus", displayTitleRu = "Беларусь", sortOrder = 8),
    OTHER(code = "other", displayTitleRu = "Другие регионы", sortOrder = 9),
    ;

    companion object {
        private val explicitCodeMap: Map<String, RegionGroup> = mapOf(
            "cfo" to CFO,
            "central" to CFO,
            "central-fed-district" to CFO,
            "цфо" to CFO,
            "szfo" to SZFO,
            "nwfo" to SZFO,
            "northwestern" to SZFO,
            "northwestern-fed-district" to SZFO,
            "сзфо" to SZFO,
            "pfo" to PFO,
            "vfo" to PFO,
            "volga" to PFO,
            "volga-fed-district" to PFO,
            "пфо" to PFO,
            "yufo" to YUFO,
            "sfd" to YUFO,
            "south" to YUFO,
            "southern" to YUFO,
            "south-fed-district" to YUFO,
            "юфо" to YUFO,
            "ufo" to UFO,
            "ural" to UFO,
            "ural-fed-district" to UFO,
            "уфо" to UFO,
            "sfo" to SFO,
            "siberian" to SFO,
            "siberian-fed-district" to SFO,
            "сфо" to SFO,
            "dfo" to DFO,
            "far-eastern" to DFO,
            "far_eastern" to DFO,
            "far-eastern-fed-district" to DFO,
            "дфо" to DFO,
            "skfo" to SKFO,
            "ncfo" to SKFO,
            "north-caucasus" to SKFO,
            "north_caucasus" to SKFO,
            "north-caucasus-fed-district" to SKFO,
            "скфо" to SKFO,
            "belarus" to BELARUS,
            "by" to BELARUS,
            "беларусь" to BELARUS,
            "other" to OTHER,
            "другие" to OTHER,
        )

        // INVARIANT: strictly pre-2014 ISO 3166-2:RU federal subject codes across the 8 Federal Districts.
        private val ruIsoSubjectToGroup: Map<String, RegionGroup> = buildMap {
            listOf(
                "bel", "bry", "iva", "klu", "kos", "krs", "lip", "mos", "mow",
                "orl", "rya", "smo", "tam", "tul", "tve", "vla", "vor", "yar",
            ).forEach { put(it, CFO) }

            listOf(
                "ark", "kgd", "ko", "kr", "len", "mur", "nen", "ngr", "psk", "spe", "vlg",
            ).forEach { put(it, SZFO) }

            listOf(
                "ba", "cu", "kir", "me", "mo", "niz", "ore", "per", "pnz", "sam", "sar", "ta", "ud", "uly",
            ).forEach { put(it, PFO) }

            listOf(
                "ad", "ast", "kda", "kl", "ros", "vgg",
            ).forEach { put(it, YUFO) }

            listOf(
                "che", "kgn", "khm", "sve", "tyu", "yan",
            ).forEach { put(it, UFO) }

            listOf(
                "al", "alt", "irk", "kem", "kk", "kya", "nvs", "oms", "tom", "ty",
            ).forEach { put(it, SFO) }

            listOf(
                "amu", "bu", "chu", "kam", "kha", "mag", "pri", "sa", "sak", "yev", "zab",
            ).forEach { put(it, DFO) }

            listOf(
                "ce", "da", "in", "kb", "kc", "se", "sta",
            ).forEach { put(it, SKFO) }
        }

        fun fromCodeOrNull(raw: String?): RegionGroup? {
            val normalized = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return explicitCodeMap[normalized]
        }

        fun fromPackId(packId: String): RegionGroup {
            val segments = packId.trim().lowercase().split('-')
            if (segments.isEmpty()) return OTHER
            return when (segments[0]) {
                "by" -> BELARUS
                "ru" -> if (segments.size >= 2) ruIsoSubjectToGroup[segments[1]] ?: OTHER else OTHER
                else -> OTHER
            }
        }

        fun resolve(regionGroup: String?, packId: String): RegionGroup =
            fromCodeOrNull(regionGroup) ?: fromPackId(packId)
    }
}

sealed interface CameraRegionContext {
    data class WorldOverview(
        val totalGlobalUnlockedHexCount: Int,
        val downloadedPackCount: Int,
    ) : CameraRegionContext

    data class InstalledRegion(
        val packId: String,
        val displayName: String,
        val unlockedHexCountInPack: Int,
        val totalRideableHexCount: Long,
        val unlockedFraction: Double,
    ) : CameraRegionContext {
        // INVARIANT: ADR-006 §5.2 — prevent viewed/home region names or pack IDs in logs/crash breadcrumbs.
        override fun toString(): String = "CameraRegionContext.InstalledRegion(<redacted>)"
    }

    data class UndownloadedCatalogRegion(
        val packId: String,
        val displayName: String,
        val sizeBytes: Long,
        val downloadProgressFraction: Double? = null,
    ) : CameraRegionContext {
        // INVARIANT: ADR-006 §5.2 — prevent viewed region names or pack IDs in logs/crash breadcrumbs.
        override fun toString(): String = "CameraRegionContext.UndownloadedCatalogRegion(<redacted>)"
    }
}

data class WorldRegionPackDescriptor(
    val packId: String,
    val displayName: String,
    val bbox: RegionBBox,
    val sizeBytes: Long = 0L,
    val totalRideableHexCount: Long = 0L,
    val isDownloaded: Boolean = false,
    val downloadProgressFraction: Double? = null,
    val regionGroup: String? = null,
) {
    val resolvedGroup: RegionGroup
        get() = RegionGroup.resolve(regionGroup, packId)

    val bboxAreaDeg2: Double
        get() = bbox.areaDeg2

    // INVARIANT: ADR-006 §5.2 — never leak pack bboxes, coordinates, or region names in logs/breadcrumbs.
    override fun toString(): String = "WorldRegionPackDescriptor(<redacted>)"
}

/**
 * Pure KMP camera-driven context resolver for seamless multi-pack world navigation.
 *
 * Uses a 0.3-zoom hysteresis band (`6.7..7.0`) to prevent top-pill jitter around zoom 7,
 * picks the most specific installed pack at `z >= 7.0`, and surfaces inline catalog offers
 * at `z >= 8.0` preferring oblast/agglomeration packs at `z in [8.0, 11.5)` and city packs
 * at `z >= 11.5`.
 */
object WorldCameraContextResolver {
    const val ENTER_REGION_ZOOM: Double = 7.0
    const val EXIT_REGION_ZOOM: Double = 6.7
    const val UNDOWNLOADED_OFFER_MIN_ZOOM: Double = 8.0
    const val CITY_PREFERENCE_MIN_ZOOM: Double = 11.5
    const val OBLAST_MIN_BBOX_AREA_DEG2: Double = 1.5

    fun resolve(
        cameraCenter: GeoCoordinate,
        zoom: Double,
        packs: List<WorldRegionPackDescriptor>,
        totalGlobalUnlockedHexCount: Int,
        unlockedHexCountByPackId: Map<String, Int> = emptyMap(),
        previousContext: CameraRegionContext? = null,
        downloadProgressByPackId: Map<String, Double> = emptyMap(),
    ): CameraRegionContext {
        val safeGlobalHexCount = totalGlobalUnlockedHexCount.coerceAtLeast(0)
        val downloadedCount = packs.count { it.isDownloaded }
        val overview = CameraRegionContext.WorldOverview(
            totalGlobalUnlockedHexCount = safeGlobalHexCount,
            downloadedPackCount = downloadedCount,
        )

        if (!zoom.isFinite()) return overview

        val inRegionalZoom = when {
            zoom < EXIT_REGION_ZOOM -> false
            zoom < ENTER_REGION_ZOOM -> previousContext is CameraRegionContext.InstalledRegion
            else -> true
        }
        if (!inRegionalZoom) return overview

        val installedMatches = packs.filter { it.isDownloaded && it.bbox.contains(cameraCenter) }
        if (installedMatches.isNotEmpty()) {
            val mostSpecific = installedMatches.minWith(
                compareBy<WorldRegionPackDescriptor> { it.bboxAreaDeg2 }
                    .thenBy { it.packId },
            )
            val unlockedInPack = (unlockedHexCountByPackId[mostSpecific.packId] ?: 0).coerceAtLeast(0)
            val totalRideable = mostSpecific.totalRideableHexCount.coerceAtLeast(0L)
            val fraction = if (totalRideable > 0L) {
                (unlockedInPack.toDouble() / totalRideable.toDouble()).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            return CameraRegionContext.InstalledRegion(
                packId = mostSpecific.packId,
                displayName = mostSpecific.displayName,
                unlockedHexCountInPack = unlockedInPack,
                totalRideableHexCount = totalRideable,
                unlockedFraction = fraction,
            )
        }

        if (zoom < UNDOWNLOADED_OFFER_MIN_ZOOM) return overview

        val catalogMatches = packs.filter { !it.isDownloaded && it.bbox.contains(cameraCenter) }
        if (catalogMatches.isEmpty()) return overview

        val preferred = pickUndownloadedCatalogPack(catalogMatches, zoom)
        val progress = (downloadProgressByPackId[preferred.packId] ?: preferred.downloadProgressFraction)
            ?.takeIf { it.isFinite() }
            ?.coerceIn(0.0, 1.0)
        return CameraRegionContext.UndownloadedCatalogRegion(
            packId = preferred.packId,
            displayName = preferred.displayName,
            sizeBytes = preferred.sizeBytes.coerceAtLeast(0L),
            downloadProgressFraction = progress,
        )
    }

    /**
     * Finds a strictly larger downloaded pack whose bounding box completely covers [candidate]
     * (e.g. `ru-mos-region` covering `ru-mow-moscow`) to power the space-saving hint.
     */
    fun findCoveringDownloadedPack(
        candidate: WorldRegionPackDescriptor,
        downloadedPacks: List<WorldRegionPackDescriptor>,
    ): WorldRegionPackDescriptor? {
        if (!candidate.isDownloaded) return null
        return downloadedPacks
            .asSequence()
            .filter { other ->
                other.isDownloaded &&
                    other.packId != candidate.packId &&
                    other.bboxAreaDeg2 > candidate.bboxAreaDeg2 &&
                    other.bbox.containsBBox(candidate.bbox)
            }
            .maxWithOrNull(
                compareBy<WorldRegionPackDescriptor> { it.bboxAreaDeg2 }
                    .thenByDescending { it.packId },
            )
    }

    private fun pickUndownloadedCatalogPack(
        candidates: List<WorldRegionPackDescriptor>,
        zoom: Double,
    ): WorldRegionPackDescriptor {
        if (candidates.size == 1) return candidates[0]
        if (zoom >= CITY_PREFERENCE_MIN_ZOOM) {
            return candidates.minWith(
                compareBy<WorldRegionPackDescriptor> { it.bboxAreaDeg2 }
                    .thenBy { it.packId },
            )
        }
        // At regional zooms [8.0, 11.5), exclude packs strictly contained inside a larger candidate
        // so 3-level nesting (moscow-center ⊂ moscow ⊂ mos-region) selects the enclosing oblast pack.
        val topLevel = candidates.filter { candidate ->
            candidates.none { parent ->
                parent.packId != candidate.packId &&
                    parent.bboxAreaDeg2 > candidate.bboxAreaDeg2 &&
                    parent.bbox.containsBBox(candidate.bbox)
            }
        }
        val effectiveTopLevel = if (topLevel.isNotEmpty()) topLevel else candidates
        val oblastMatches = effectiveTopLevel.filter { it.bboxAreaDeg2 >= OBLAST_MIN_BBOX_AREA_DEG2 }
        val pool = if (oblastMatches.isNotEmpty()) oblastMatches else effectiveTopLevel
        return pool.minWith(
            compareBy<WorldRegionPackDescriptor> { it.bboxAreaDeg2 }
                .thenBy { it.packId },
        )
    }
}
