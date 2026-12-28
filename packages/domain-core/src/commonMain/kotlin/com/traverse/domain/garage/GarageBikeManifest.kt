package com.traverse.domain.garage

import com.traverse.domain.quest.BikeValhallaProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

@Serializable
enum class GarageBikeProfileKey(
    val manifestKey: String,
    val valhallaProfile: BikeValhallaProfile,
) {
    GRAVEL(manifestKey = "gravel", valhallaProfile = BikeValhallaProfile.LIGHT_GRAVEL),
    ROAD(manifestKey = "road", valhallaProfile = BikeValhallaProfile.ROAD),
    CITY(manifestKey = "city", valhallaProfile = BikeValhallaProfile.CITY),
    MTB(manifestKey = "mtb", valhallaProfile = BikeValhallaProfile.MTB),
    ;

    companion object {
        fun fromValhallaProfile(profile: BikeValhallaProfile): GarageBikeProfileKey = when (profile) {
            BikeValhallaProfile.LIGHT_GRAVEL -> GRAVEL
            BikeValhallaProfile.ROAD -> ROAD
            BikeValhallaProfile.CITY -> CITY
            BikeValhallaProfile.MTB -> MTB
        }

        fun fromManifestKey(rawKey: String): GarageBikeProfileKey? {
            val normalized = rawKey.trim().lowercase()
            return entries.firstOrNull { it.manifestKey == normalized }
        }
    }
}

@Serializable
enum class GarageBikeAnchorKey(
    val manifestKey: String,
    val preset: MaintenanceComponentPreset,
    val preferredViewingAngleDeg: Double,
) {
    CHAIN(
        manifestKey = "chain",
        preset = MaintenanceComponentPreset.CHAIN,
        preferredViewingAngleDeg = 330.0,
    ),
    BRAKE_PADS(
        manifestKey = "brakePads",
        preset = MaintenanceComponentPreset.BRAKE_PADS,
        preferredViewingAngleDeg = 150.0,
    ),
    TIRES(
        manifestKey = "tires",
        preset = MaintenanceComponentPreset.TIRES,
        preferredViewingAngleDeg = 330.0,
    ),
    CASSETTE(
        manifestKey = "cassette",
        preset = MaintenanceComponentPreset.CASSETTE,
        preferredViewingAngleDeg = 330.0,
    ),
    FORK_SERVICE(
        manifestKey = "forkService",
        preset = MaintenanceComponentPreset.FORK_SERVICE,
        preferredViewingAngleDeg = 35.0,
    ),
    ;

    companion object {
        fun fromPreset(preset: MaintenanceComponentPreset): GarageBikeAnchorKey? = when (preset) {
            MaintenanceComponentPreset.CHAIN -> CHAIN
            MaintenanceComponentPreset.BRAKE_PADS -> BRAKE_PADS
            MaintenanceComponentPreset.TIRES -> TIRES
            MaintenanceComponentPreset.CASSETTE -> CASSETTE
            MaintenanceComponentPreset.FORK_SERVICE -> FORK_SERVICE
            MaintenanceComponentPreset.TUBELESS_SEALANT,
            MaintenanceComponentPreset.CUSTOM,
            -> null
        }

        fun fromManifestKey(rawKey: String): GarageBikeAnchorKey? {
            val trimmed = rawKey.trim()
            return entries.firstOrNull { it.manifestKey == trimmed }
        }
    }
}

@Serializable
data class GarageBikeAnchor(
    val u: Double,
    val v: Double,
    val radius: Double,
    val visible: Boolean,
) {
    init {
        require(u.isFinite() && u in 0.0..1.0) { "Anchor u must be finite in [0, 1], got $u" }
        require(v.isFinite() && v in 0.0..1.0) { "Anchor v must be finite in [0, 1], got $v" }
        require(radius.isFinite() && radius in 0.0..1.0) { "Anchor radius must be finite in [0, 1], got $radius" }
    }

    val r: Double
        get() = radius

    val occluded: Boolean
        get() = !visible
}

@Serializable
data class GarageBikeFrameAnchors(
    val anchors: Map<GarageBikeAnchorKey, GarageBikeAnchor>,
) {
    operator fun get(key: GarageBikeAnchorKey): GarageBikeAnchor? = anchors[key]

    fun anchorFor(preset: MaintenanceComponentPreset): GarageBikeAnchor? =
        GarageBikeAnchorKey.fromPreset(preset)?.let { anchors[it] }
}

@Serializable
data class GarageBikeProfileManifest(
    val key: GarageBikeProfileKey,
    val displayNameRu: String,
    val frames: List<GarageBikeFrameAnchors>,
) {
    init {
        require(displayNameRu.isNotBlank()) { "Profile displayNameRu must not be blank" }
        require(frames.isNotEmpty()) { "Profile frames must not be empty" }
    }

    fun frameAnchors(frameIndex: Int): GarageBikeFrameAnchors {
        val safeIndex = GarageBikeTurntableMath.normalizeFrameIndex(frameIndex, frames.size)
        return frames[safeIndex]
    }
}

sealed interface GarageBikeManifestParseResult {
    data class Success(val manifest: GarageBikeManifest) : GarageBikeManifestParseResult

    data class Failure(val reason: String) : GarageBikeManifestParseResult
}

@Serializable
data class GarageBikeManifest(
    val version: Int,
    val frameCount: Int,
    val width: Int,
    val height: Int,
    val defaultHeroFrame: Int,
    val profiles: Map<GarageBikeProfileKey, GarageBikeProfileManifest>,
) {
    init {
        require(version == SUPPORTED_VERSION) { "Unsupported manifest version: $version" }
        require(frameCount > 0) { "frameCount must be positive, got $frameCount" }
        require(width > 0 && height > 0) { "width and height must be positive, got ${width}x$height" }
        require(defaultHeroFrame in 0 until frameCount) {
            "defaultHeroFrame must be in 0 until $frameCount, got $defaultHeroFrame"
        }
        require(profiles.size == GarageBikeProfileKey.entries.size) {
            "Manifest must contain all ${GarageBikeProfileKey.entries.size} bike profiles"
        }
        for ((key, profile) in profiles) {
            require(profile.key == key) { "Profile key mismatch for $key" }
            require(profile.frames.size == frameCount) {
                "Profile ${key.manifestKey} frame count ${profile.frames.size} != $frameCount"
            }
        }
    }

    fun profile(key: GarageBikeProfileKey): GarageBikeProfileManifest? = profiles[key]

    fun profile(valhallaProfile: BikeValhallaProfile): GarageBikeProfileManifest? =
        profiles[GarageBikeProfileKey.fromValhallaProfile(valhallaProfile)]

    fun anchorFor(
        valhallaProfile: BikeValhallaProfile,
        frameIndex: Int,
        anchorKey: GarageBikeAnchorKey,
    ): GarageBikeAnchor? = profile(valhallaProfile)?.frameAnchors(frameIndex)?.get(anchorKey)

    fun frameAssetPath(valhallaProfile: BikeValhallaProfile, frameIndex: Int): String =
        frameAssetPath(GarageBikeProfileKey.fromValhallaProfile(valhallaProfile), frameIndex)

    fun frameAssetPath(profileKey: GarageBikeProfileKey, frameIndex: Int): String {
        val safeIndex = GarageBikeTurntableMath.normalizeFrameIndex(frameIndex, frameCount)
        val padded = safeIndex.toString().padStart(2, '0')
        return "${profileKey.manifestKey}/frame_$padded.webp"
    }

    companion object {
        const val SUPPORTED_VERSION: Int = 1

        private val strictJson = Json {
            isLenient = false
        }

        fun parseManifestJson(json: String): GarageBikeManifest? = when (val result = parseManifestJsonResult(json)) {
            is GarageBikeManifestParseResult.Success -> result.manifest
            is GarageBikeManifestParseResult.Failure -> null
        }

        fun parseManifestJsonResult(json: String): GarageBikeManifestParseResult {
            if (json.isBlank()) {
                return GarageBikeManifestParseResult.Failure("Manifest JSON is blank")
            }
            val root = try {
                strictJson.parseToJsonElement(json) as? JsonObject
                    ?: return GarageBikeManifestParseResult.Failure("Manifest root must be a JSON object")
            } catch (error: Exception) {
                return GarageBikeManifestParseResult.Failure("Invalid JSON syntax: ${error.message ?: "parse error"}")
            }

            val version = root.strictInt("version")
                ?: return GarageBikeManifestParseResult.Failure("Missing or invalid integer 'version'")
            if (version != SUPPORTED_VERSION) {
                return GarageBikeManifestParseResult.Failure("Unsupported manifest version $version")
            }

            val frameCount = root.strictInt("frameCount")
                ?: return GarageBikeManifestParseResult.Failure("Missing or invalid integer 'frameCount'")
            if (frameCount <= 0) {
                return GarageBikeManifestParseResult.Failure("frameCount must be positive")
            }

            val width = root.strictInt("width")
                ?: return GarageBikeManifestParseResult.Failure("Missing or invalid integer 'width'")
            val height = root.strictInt("height")
                ?: return GarageBikeManifestParseResult.Failure("Missing or invalid integer 'height'")
            if (width <= 0 || height <= 0) {
                return GarageBikeManifestParseResult.Failure("width and height must be positive")
            }

            val defaultHeroFrame = root.strictInt("defaultHeroFrame")
                ?: return GarageBikeManifestParseResult.Failure("Missing or invalid integer 'defaultHeroFrame'")
            if (defaultHeroFrame !in 0 until frameCount) {
                return GarageBikeManifestParseResult.Failure("defaultHeroFrame out of bounds [0, $frameCount)")
            }

            val profilesObj = root["profiles"] as? JsonObject
                ?: return GarageBikeManifestParseResult.Failure("Missing or invalid 'profiles' object")

            val parsedProfiles = LinkedHashMap<GarageBikeProfileKey, GarageBikeProfileManifest>(
                GarageBikeProfileKey.entries.size,
            )
            for (profileKey in GarageBikeProfileKey.entries) {
                val profileElement = profilesObj[profileKey.manifestKey] as? JsonObject
                    ?: return GarageBikeManifestParseResult.Failure("Missing profile '${profileKey.manifestKey}'")
                val displayNameRu = parseDisplayName(profileElement, profileKey)
                    ?: return GarageBikeManifestParseResult.Failure(
                        "Invalid 'displayNameRu' in profile '${profileKey.manifestKey}'",
                    )
                val framesArray = profileElement["frames"] as? JsonArray
                    ?: return GarageBikeManifestParseResult.Failure(
                        "Missing 'frames' array in profile '${profileKey.manifestKey}'",
                    )
                if (framesArray.size != frameCount) {
                    return GarageBikeManifestParseResult.Failure(
                        "Profile '${profileKey.manifestKey}' has ${framesArray.size} frames, expected $frameCount",
                    )
                }

                val frames = ArrayList<GarageBikeFrameAnchors>(frameCount)
                for (frameIdx in 0 until frameCount) {
                    val frameObj = framesArray[frameIdx] as? JsonObject
                        ?: return GarageBikeManifestParseResult.Failure(
                            "Frame $frameIdx in profile '${profileKey.manifestKey}' must be a JSON object",
                        )
                    val anchorsMap = LinkedHashMap<GarageBikeAnchorKey, GarageBikeAnchor>(
                        GarageBikeAnchorKey.entries.size,
                    )
                    for (anchorKey in GarageBikeAnchorKey.entries) {
                        val anchorObj = frameObj[anchorKey.manifestKey] as? JsonObject
                            ?: return GarageBikeManifestParseResult.Failure(
                                "Missing anchor '${anchorKey.manifestKey}' in '${profileKey.manifestKey}' frame $frameIdx",
                            )
                        val anchor = parseAnchor(anchorObj)
                            ?: return GarageBikeManifestParseResult.Failure(
                                "Invalid anchor '${anchorKey.manifestKey}' in '${profileKey.manifestKey}' frame $frameIdx",
                            )
                        anchorsMap[anchorKey] = anchor
                    }
                    frames.add(GarageBikeFrameAnchors(anchors = anchorsMap))
                }
                parsedProfiles[profileKey] = GarageBikeProfileManifest(
                    key = profileKey,
                    displayNameRu = displayNameRu,
                    frames = frames,
                )
            }

            return GarageBikeManifestParseResult.Success(
                GarageBikeManifest(
                    version = version,
                    frameCount = frameCount,
                    width = width,
                    height = height,
                    defaultHeroFrame = defaultHeroFrame,
                    profiles = parsedProfiles,
                ),
            )
        }

        private fun parseDisplayName(profileObj: JsonObject, key: GarageBikeProfileKey): String? {
            val raw = profileObj["displayNameRu"] ?: return key.valhallaProfile.displayNameRu
            val primitive = raw as? JsonPrimitive ?: return null
            if (!primitive.isString) return null
            val trimmed = primitive.content.trim()
            return trimmed.takeIf { it.isNotEmpty() }
        }

        private fun parseAnchor(anchorObj: JsonObject): GarageBikeAnchor? {
            val u = anchorObj.strictUnitDouble("u") ?: return null
            val v = anchorObj.strictUnitDouble("v") ?: return null
            // Supports canonical manifest.json ("radius", "visible") and shorthand ("r", "occluded").
            val radius = anchorObj.strictUnitDouble("radius")
                ?: anchorObj.strictUnitDouble("r")
                ?: return null
            val visibleField = anchorObj.strictBoolean("visible")
            val occludedField = anchorObj.strictBoolean("occluded")
            val visible = when {
                visibleField != null && occludedField != null -> {
                    if (visibleField == occludedField) return null
                    visibleField
                }
                visibleField != null -> visibleField
                occludedField != null -> !occludedField
                else -> return null
            }
            return GarageBikeAnchor(u = u, v = v, radius = radius, visible = visible)
        }

        private fun JsonObject.strictInt(key: String): Int? {
            val primitive = this[key] as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            return primitive.intOrNull
        }

        private fun JsonObject.strictUnitDouble(key: String): Double? {
            val primitive = this[key] as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            val value = primitive.doubleOrNull ?: return null
            if (!value.isFinite() || value !in 0.0..1.0) return null
            return value
        }

        private fun JsonObject.strictBoolean(key: String): Boolean? {
            val primitive = this[key] as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            return primitive.booleanOrNull
        }
    }
}
