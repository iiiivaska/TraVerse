package com.traverse.domain.garage

import com.traverse.domain.quest.BikeValhallaProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GarageBikeManifestTest {

    private fun buildValidManifestJson(
        version: Int = 1,
        frameCount: Int = 48,
        width: Int = 800,
        height: Int = 480,
        defaultHeroFrame: Int = 44,
        useShorthandAnchorFields: Boolean = false,
        overrideGravelFrame0Chain: String? = null,
        omitProfile: String? = null,
        gravelFrameCountOverride: Int? = null,
    ): String {
        val profiles = listOf(
            "gravel" to "Гравел",
            "road" to "Шоссе",
            "city" to "Город",
            "mtb" to "МТБ",
        ).filter { it.first != omitProfile }

        fun anchorJson(u: Double, v: Double, radius: Double, visible: Boolean): String =
            if (useShorthandAnchorFields) {
                """{"u":$u,"v":$v,"r":$radius,"occluded":${!visible}}"""
            } else {
                """{"u":$u,"v":$v,"radius":$radius,"visible":$visible}"""
            }

        val profilesJson = profiles.joinToString(",") { (key, displayRu) ->
            val count = if (key == "gravel" && gravelFrameCountOverride != null) gravelFrameCountOverride else frameCount
            val framesJson = (0 until count).joinToString(",") { idx ->
                val shift = (idx % 10) * 0.002
                val chain = if (key == "gravel" && idx == 0 && overrideGravelFrame0Chain != null) {
                    overrideGravelFrame0Chain
                } else {
                    anchorJson(0.384 + shift, 0.5589, 0.055, visible = idx < 24)
                }
                val brakePads = anchorJson(0.6673 - shift, 0.5478, 0.055, visible = idx >= 24)
                val tires = anchorJson(0.7777 - shift, 0.4379, 0.0592, visible = true)
                val cassette = anchorJson(0.3048 + shift, 0.5774, 0.055, visible = idx < 24)
                val forkService = anchorJson(0.6424, 0.3915, 0.055, visible = true)
                """{"chain":$chain,"brakePads":$brakePads,"tires":$tires,"cassette":$cassette,"forkService":$forkService}"""
            }
            """"$key":{"displayNameRu":"$displayRu","frames":[$framesJson]}"""
        }

        return """{"version":$version,"frameCount":$frameCount,"width":$width,"height":$height,"defaultHeroFrame":$defaultHeroFrame,"profiles":{$profilesJson}}"""
    }

    @Test
    fun parsesCanonicalVersion1ManifestWithAllFourProfilesAndFiveAnchors() {
        val manifest = assertNotNull(GarageBikeManifest.parseManifestJson(buildValidManifestJson()))
        assertEquals(1, manifest.version)
        assertEquals(48, manifest.frameCount)
        assertEquals(800, manifest.width)
        assertEquals(480, manifest.height)
        assertEquals(44, manifest.defaultHeroFrame)
        assertEquals(4, manifest.profiles.size)

        val gravel = assertNotNull(manifest.profile(BikeValhallaProfile.LIGHT_GRAVEL))
        assertEquals("Гравел", gravel.displayNameRu)
        assertEquals(48, gravel.frames.size)

        val frame0 = gravel.frameAnchors(0)
        val chain0 = assertNotNull(frame0[GarageBikeAnchorKey.CHAIN])
        assertEquals(0.384, chain0.u, 1e-6)
        assertEquals(0.5589, chain0.v, 1e-6)
        assertEquals(0.055, chain0.radius, 1e-6)
        assertEquals(0.055, chain0.r, 1e-6)
        assertTrue(chain0.visible)
        assertFalse(chain0.occluded)

        val pads0 = assertNotNull(frame0.anchorFor(MaintenanceComponentPreset.BRAKE_PADS))
        assertFalse(pads0.visible)
        assertTrue(pads0.occluded)

        // Negative & overflow frame lookup wraps cleanly.
        assertEquals(gravel.frameAnchors(47), gravel.frameAnchors(-1))
        assertEquals(gravel.frameAnchors(0), gravel.frameAnchors(48))

        // Asset paths match Blender production pack naming.
        assertEquals("gravel/frame_00.webp", manifest.frameAssetPath(BikeValhallaProfile.LIGHT_GRAVEL, 0))
        assertEquals("gravel/frame_44.webp", manifest.frameAssetPath(BikeValhallaProfile.LIGHT_GRAVEL, 44))
        assertEquals("road/frame_47.webp", manifest.frameAssetPath(BikeValhallaProfile.ROAD, -1))
        assertEquals("city/frame_05.webp", manifest.frameAssetPath(BikeValhallaProfile.CITY, 53))
        assertEquals("mtb/frame_12.webp", manifest.frameAssetPath(BikeValhallaProfile.MTB, 12))
    }

    @Test
    fun parsesShorthandRadiusAndOccludedAnchorFields() {
        val manifest = assertNotNull(
            GarageBikeManifest.parseManifestJson(buildValidManifestJson(useShorthandAnchorFields = true)),
        )
        val pads0 = assertNotNull(
            manifest.anchorFor(BikeValhallaProfile.LIGHT_GRAVEL, frameIndex = 0, anchorKey = GarageBikeAnchorKey.BRAKE_PADS),
        )
        assertTrue(pads0.occluded)
        assertFalse(pads0.visible)
        assertEquals(0.055, pads0.radius, 1e-6)
    }

    @Test
    fun mapsAllValhallaProfilesAndComponentPresetsDeterministically() {
        assertEquals(GarageBikeProfileKey.GRAVEL, GarageBikeProfileKey.fromValhallaProfile(BikeValhallaProfile.LIGHT_GRAVEL))
        assertEquals(GarageBikeProfileKey.ROAD, GarageBikeProfileKey.fromValhallaProfile(BikeValhallaProfile.ROAD))
        assertEquals(GarageBikeProfileKey.CITY, GarageBikeProfileKey.fromValhallaProfile(BikeValhallaProfile.CITY))
        assertEquals(GarageBikeProfileKey.MTB, GarageBikeProfileKey.fromValhallaProfile(BikeValhallaProfile.MTB))
        assertEquals(GarageBikeProfileKey.GRAVEL, GarageBikeProfileKey.fromManifestKey("  GRAVEL "))
        assertNull(GarageBikeProfileKey.fromManifestKey("bmx"))

        assertEquals(GarageBikeAnchorKey.CHAIN, GarageBikeAnchorKey.fromPreset(MaintenanceComponentPreset.CHAIN))
        assertEquals(GarageBikeAnchorKey.BRAKE_PADS, GarageBikeAnchorKey.fromPreset(MaintenanceComponentPreset.BRAKE_PADS))
        assertEquals(GarageBikeAnchorKey.TIRES, GarageBikeAnchorKey.fromPreset(MaintenanceComponentPreset.TIRES))
        assertEquals(GarageBikeAnchorKey.CASSETTE, GarageBikeAnchorKey.fromPreset(MaintenanceComponentPreset.CASSETTE))
        assertEquals(GarageBikeAnchorKey.FORK_SERVICE, GarageBikeAnchorKey.fromPreset(MaintenanceComponentPreset.FORK_SERVICE))
        assertNull(GarageBikeAnchorKey.fromPreset(MaintenanceComponentPreset.TUBELESS_SEALANT))
        assertNull(GarageBikeAnchorKey.fromPreset(MaintenanceComponentPreset.CUSTOM))
        assertEquals(GarageBikeAnchorKey.FORK_SERVICE, GarageBikeAnchorKey.fromManifestKey("forkService"))
        assertNull(GarageBikeAnchorKey.fromManifestKey("seatpost"))
    }

    @Test
    fun rejectsCorruptedOutOfRangeNaNAndIncompleteManifestsSafelyWithoutThrowing() {
        val invalidPayloads = listOf(
            "",
            "   ",
            "{not-json",
            "[]",
            "null",
            buildValidManifestJson(version = 2),
            buildValidManifestJson(frameCount = 0),
            buildValidManifestJson(width = 0),
            buildValidManifestJson(height = -480),
            buildValidManifestJson(defaultHeroFrame = 48),
            buildValidManifestJson(defaultHeroFrame = -1),
            buildValidManifestJson(omitProfile = "mtb"),
            buildValidManifestJson(gravelFrameCountOverride = 47),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":-0.01,"v":0.5,"radius":0.05,"visible":true}"""),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":1.01,"v":0.5,"radius":0.05,"visible":true}"""),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":0.5,"v":1.2,"radius":0.05,"visible":true}"""),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":0.5,"v":0.5,"radius":-0.1,"visible":true}"""),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":0.5,"v":0.5,"radius":1.5,"visible":true}"""),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":NaN,"v":0.5,"radius":0.05,"visible":true}"""),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":"NaN","v":0.5,"radius":0.05,"visible":true}"""),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":"0.5","v":0.5,"radius":0.05,"visible":true}"""),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":0.5,"v":0.5,"radius":0.05,"visible":"true"}"""),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":0.5,"v":0.5,"radius":0.05}"""),
            buildValidManifestJson(overrideGravelFrame0Chain = """{"u":0.5,"v":0.5,"radius":0.05,"visible":true,"occluded":true}"""),
        )

        for ((idx, payload) in invalidPayloads.withIndex()) {
            assertNull(GarageBikeManifest.parseManifestJson(payload), "Expected null for invalid payload #$idx")
            val result = GarageBikeManifest.parseManifestJsonResult(payload)
            assertIs<GarageBikeManifestParseResult.Failure>(result, "Expected Failure for invalid payload #$idx")
            assertTrue(result.reason.isNotBlank())
        }
    }
}
