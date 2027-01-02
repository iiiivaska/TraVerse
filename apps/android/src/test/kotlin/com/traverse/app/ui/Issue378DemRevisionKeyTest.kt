package com.traverse.app.ui

import com.traverse.adapters.nativebridge.RegionPackDemProvider
import com.traverse.app.di.MountedWorldPack
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.ui.components.Cartography35Assets
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class Issue378DemRevisionKeyTest {
    private fun mountedPack(packId: String, packDir: File): MountedWorldPack = MountedWorldPack(
        packId = packId,
        displayName = packId,
        canonicalPackDir = packDir,
        canonicalPmtilesFile = File(packDir, "basemap.pmtiles"),
        bbox = RegionPackCatalogBBox(36.0, 53.75, 41.25, 54.75),
        graphEpochId = "2026-12",
        priorityRank = 50,
        isClippedPoly = true,
    )

    @Test
    fun revisionKeyStaysStableWhenHexIndexUnchangedAndInvalidatesOnLengthOrMtimeChange() {
        val root = Files.createTempDirectory("issue378-dem-rev-key").toFile()
        try {
            val packDir = File(root, "ru-klu-tula-ryazan").apply { mkdirs() }
            val hexIndex = File(packDir, RegionPackDemProvider.HEX_INDEX_FILENAME)
            val packs = listOf(mountedPack("ru-klu-tula-ryazan", packDir))

            val keyMissing = Cartography35Assets.buildActiveDemPackRevisionKey(packs)
            assertEquals(keyMissing, Cartography35Assets.buildActiveDemPackRevisionKey(packs))

            hexIndex.writeBytes(byteArrayOf(1, 2, 3, 4))
            hexIndex.setLastModified(1_700_000_000_000L)
            val keyInitial = Cartography35Assets.buildActiveDemPackRevisionKey(packs)
            assertNotEquals(keyMissing, keyInitial)
            assertEquals(keyInitial, Cartography35Assets.buildActiveDemPackRevisionKey(packs))

            // In-place pack update with identical packId and size, but newer lastModified.
            hexIndex.setLastModified(1_700_000_060_000L)
            val keyAfterMtimeChange = Cartography35Assets.buildActiveDemPackRevisionKey(packs)
            assertNotEquals(keyInitial, keyAfterMtimeChange)
            assertEquals(keyAfterMtimeChange, Cartography35Assets.buildActiveDemPackRevisionKey(packs))

            // In-place pack update with identical packId and lastModified, but different length.
            hexIndex.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
            hexIndex.setLastModified(1_700_000_060_000L)
            val keyAfterLengthChange = Cartography35Assets.buildActiveDemPackRevisionKey(packs)
            assertNotEquals(keyAfterMtimeChange, keyAfterLengthChange)
            assertEquals(keyAfterLengthChange, Cartography35Assets.buildActiveDemPackRevisionKey(packs))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun revisionKeyCoversFallbackPackDirWhenMountedListIsEmpty() {
        val root = Files.createTempDirectory("issue378-dem-fallback-key").toFile()
        try {
            val packDir = File(root, "ru-lip-tambov").apply { mkdirs() }
            val hexIndex = File(packDir, RegionPackDemProvider.HEX_INDEX_FILENAME)
            hexIndex.writeBytes(byteArrayOf(9, 8, 7))
            hexIndex.setLastModified(1_700_100_000_000L)

            val keyBefore = Cartography35Assets.buildActiveDemPackRevisionKey(
                activeDemPacks = emptyList(),
                fallbackPackDir = packDir,
            )
            assertEquals(
                keyBefore,
                Cartography35Assets.buildActiveDemPackRevisionKey(
                    activeDemPacks = emptyList(),
                    fallbackPackDir = packDir,
                ),
            )

            hexIndex.writeBytes(byteArrayOf(9, 8, 7, 6, 5))
            val keyAfter = Cartography35Assets.buildActiveDemPackRevisionKey(
                activeDemPacks = emptyList(),
                fallbackPackDir = packDir,
            )
            assertNotEquals(keyBefore, keyAfter)
            assertEquals("", Cartography35Assets.buildActiveDemPackRevisionKey(emptyList(), null))
        } finally {
            root.deleteRecursively()
        }
    }
}
