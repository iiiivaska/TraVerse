package com.traverse.app.ui.io

import com.traverse.adapters.location.LocationAccuracyState
import com.traverse.adapters.location.LocationAuthorizationState
import com.traverse.adapters.nativebridge.DemElevationProvider
import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeParsedTrack
import com.traverse.adapters.nativebridge.NativeImportFormat
import com.traverse.adapters.nativebridge.NativeClipCircle
import com.traverse.adapters.nativebridge.NativeClipResult
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogCorridorPoint
import com.traverse.adapters.nativebridge.NativeFogGeometry
import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.NativeGpsFix
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeRouteResponse
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.adapters.nativebridge.NativeWalRecovery
import com.traverse.adapters.nativebridge.RegionPackDemProvider
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.di.TraVerseNativeBridges
import com.traverse.app.di.TraVerseStorageHandle
import com.traverse.app.di.TraVerseStoragePaths
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.presentation.imports.BulkImportIntent
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.presentation.imports.ImportEntryOutcome
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.ride.StartCellResolverPort
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.storage.JvmStorageFactory
import com.traverse.storage.backup.AtlasBackupSecurityException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.cos
import kotlin.random.Random
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFails
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidDocumentGatewaysTest {

    @Test
    fun recognizesGzipTrackFormatsWithoutGuessingUnknownExtensions() {
        for (format in com.traverse.adapters.nativebridge.NativeImportFormat.entries) {
            assertEquals(format, AndroidActivityImportBuilder.formatFor("ride.${format.name}.GZ"))
        }
        assertEquals(null, AndroidActivityImportBuilder.formatFor("activity.bin"))
    }

    @Test
    fun exportsAndRestoresMainAtlasZipWhileExcludingHealthKitPhi() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-backup-gateway-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(303))
            val riderId = idGen.next()
            val startRes8 = HexId(0x881f1d4881fffffL)
            val mainHex = HexId(0x8a1f1d488007fffL)
            val hkHex = HexId(0x8a1f1d48800ffffL)

            val sourceGraph = createTestGraph(File(tempRoot, "source"), riderId, clock, idGen, dispatcher) { startRes8 }
            sourceGraph.storage.saveBike(
                Bike(
                    id = idGen.next(),
                    name = "Canyon Grizl",
                    isPrimary = true,
                    cumulativeDistanceMeters = 12_500.0,
                    createdAtMs = 1_770_000_000_000L,
                ),
            )
            sourceGraph.storage.savePrivacyZone(
                PrivacyZone(
                    id = idGen.next(),
                    name = "Дом",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 48.1351,
                    centerLonDeg = 11.5820,
                    radiusMeters = 700.0,
                    jitterLatDeg = 0.0005,
                    jitterLonDeg = -0.0004,
                    createdAtMs = 1_770_000_000_000L,
                ),
            )
            sourceGraph.storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    startedAtMs = 1_770_000_000_000L,
                    endedAtMs = 1_770_001_000_000L,
                    distanceMeters = 5_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(mainHex),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            sourceGraph.storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    startedAtMs = 1_770_010_000_000L,
                    endedAtMs = 1_770_011_000_000L,
                    distanceMeters = 8_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(hkHex),
                    provenance = RideProvenance(
                        sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                        socialVisibilityEligible = false,
                    ),
                ),
            )

            val exported = AndroidAtlasBackupGateway.exportBackup(sourceGraph)
            assertTrue(exported.byteCount > 0)
            assertEquals(64, exported.sha256Hex.length)

            val targetGraph = createTestGraph(File(tempRoot, "target"), riderId, clock, idGen, dispatcher) { startRes8 }
            val summary = AndroidAtlasBackupGateway.restoreBackup(targetGraph, exported.zipBytes)
            assertEquals(1, summary.restoredRides)
            assertEquals(1, summary.restoredBikes)
            assertEquals(1, summary.restoredPrivacyZones)
            assertEquals(1, summary.rebuiltUnlockedHexCount)
            assertEquals(0, targetGraph.storage.getHealthKitRidesOnly().size)

            assertFails {
                AndroidAtlasBackupGateway.restoreBackup(targetGraph, byteArrayOf(1, 2, 3))
            }

            sourceGraph.close()
            targetGraph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun stagesGzipAndBulkZipWithNativeSegmentsAndRes10Cells() = runTest {
        val root = Files.createTempDirectory("import-stage").toFile()
        val clock = Clock { 1_760_000_000_000L }
        val ids = UuidV7Generator(clock)
        val graph = createTestGraph(root, ids.next(), clock, ids, StandardTestDispatcher(testScheduler)) { HexId(12) }
        try {
            val payload = "track".encodeToByteArray()
            val gz = ByteArrayOutputStream().apply {
                java.util.zip.GZIPOutputStream(this).use { it.write(payload) }
            }.toByteArray()
            val zip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { out ->
                    out.putNextEntry(ZipEntry("activities/ride.fit.gz"))
                    out.write(gz)
                    out.closeEntry()
                }
            }.toByteArray()
            val batch = AndroidActivityImportBuilder.stageDocuments(root, graph, listOf(
                "ride.gpx.gz" to { gz.inputStream() }, "export.zip" to { zip.inputStream() },
            ), extractArchive = ::extractTestArchive) { file, format ->
                assertTrue(file.readBytes().contentEquals(payload))
                listOf(NativeParsedTrack(format ?: NativeImportFormat.FIT, listOf(
                    NativeGpsFix(100, 50.0, 10.0, segmentIndex = 0),
                    NativeGpsFix(200, 51.0, 11.0, segmentIndex = 2),
                )))
            }.getOrThrow()
            assertEquals(listOf("ride.gpx.gz", "activities/ride.fit.gz"), batch.candidates.map { it.entryPath })
            assertEquals(64, batch.candidates.last().archiveHash?.length)
            for (candidate in batch.candidates) {
                val ride = (candidate.parse() as ImportEntryOutcome.Parsed).ride
                assertEquals(setOf(HexId(123)), ride.unlockedHexIds)
                assertEquals(listOf(0, 2), ride.track!!.segments.map { it.index })
                assertEquals(0.0, ride.distanceMeters)
            }
            assertTrue(batch.batchDir.listFiles()!!.isEmpty())
        } finally {
            graph.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun locationFeedMapperValidatesFixesAndFeedsActiveRideHud() = runTest {
        val deniedSnapshot = AndroidLocationFeedMapper.permissionSnapshot(
            hasFineLocation = false,
            hasCoarseLocation = false,
        )
        assertEquals(LocationAuthorizationState.DENIED, AndroidLocationFeedMapper.mapAuthorization(deniedSnapshot))
        assertEquals(LocationAccuracyState.REDUCED, AndroidLocationFeedMapper.mapAccuracy(deniedSnapshot))

        val fineSnapshot = AndroidLocationFeedMapper.permissionSnapshot(
            hasFineLocation = true,
            hasCoarseLocation = true,
        )
        assertEquals(LocationAuthorizationState.AUTHORIZED_WHEN_IN_USE, AndroidLocationFeedMapper.mapAuthorization(fineSnapshot))
        assertEquals(LocationAccuracyState.FULL, AndroidLocationFeedMapper.mapAccuracy(fineSnapshot))

        assertTrue(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 48.1372,
                lonDeg = 11.5756,
                timestampMs = 1_760_000_000_000L,
                altitudeMeters = 520.0,
                horizontalAccuracyMeters = 5.0,
                speedMps = 6.5,
                isMockLocation = true,
            ) == null,
        )
        assertTrue(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 48.1372,
                lonDeg = 11.5756,
                timestampMs = 1_760_000_000_000L,
                altitudeMeters = 520.0,
                horizontalAccuracyMeters = 85.0,
                speedMps = 6.5,
                isMockLocation = false,
            ) == null,
        )

        val validPoint = AndroidLocationFeedMapper.toTrackPoint(
            latDeg = 48.1372,
            lonDeg = 11.5756,
            timestampMs = 1_760_000_000_000L,
            altitudeMeters = 520.0,
            horizontalAccuracyMeters = 6.0,
            speedMps = 6.5,
            isMockLocation = false,
        )
        assertTrue(validPoint != null)

        val tempRoot = Files.createTempDirectory("traverse-gps-feed").toFile()
        try {
            val clock = Clock { 1_760_000_000_000L }
            val idGen = UuidV7Generator(clock)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val startRes8 = HexId(0x881f1d4a89fffffL)
            val riderId = idGen.next()
            val graph = createTestGraph(File(tempRoot, "gps"), riderId, clock, idGen, dispatcher) { startRes8 }

            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.StartRide(riderId = riderId, bikeId = null, title = "GPS Ride"),
            )
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, graph.activeRideHudViewModel.uiState.value.phase)

            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.RecordFix(validPoint!!))
            advanceUntilIdle()
            assertEquals(1, graph.activeRideHudViewModel.uiState.value.confirmedFixCount)
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun recordingForegroundServiceEnforcesForegroundEligibilityAndPrivacySafeNotification() {
        val foregroundGranted = AndroidLocationFeedMapper.permissionSnapshot(
            hasFineLocation = true,
            hasCoarseLocation = true,
            isAppInForeground = true,
        )
        val backgroundDenied = AndroidLocationFeedMapper.permissionSnapshot(
            hasFineLocation = true,
            hasCoarseLocation = true,
            isAppInForeground = false,
        )
        val noPermission = AndroidLocationFeedMapper.permissionSnapshot(
            hasFineLocation = false,
            hasCoarseLocation = false,
            isAppInForeground = true,
        )
        assertTrue(TraVerseRideRecordingService.canStartForegroundLocationService(foregroundGranted))
        assertTrue(!TraVerseRideRecordingService.canStartForegroundLocationService(backgroundDenied))
        assertTrue(!TraVerseRideRecordingService.canStartForegroundLocationService(noPermission))

        val (title, body) = TraVerseRideRecordingService.buildPrivacySafeNotificationContent()
        assertTrue(title.isNotBlank())
        assertTrue(body.isNotBlank())
        val combined = "$title $body"
        assertTrue(!combined.contains("lat", ignoreCase = true))
        assertTrue(!combined.contains("lon", ignoreCase = true))
        assertTrue(!Regex("""\d+\.\d{3,}""").containsMatchIn(combined))
    }

    @Test
    fun shareExportGatewaySerializesOnlyMaskedSegmentsFromExportSnapshot() {
        val tempRoot = Files.createTempDirectory("traverse-share-export").toFile()
        try {
            val clock = Clock { 1_760_000_000_000L }
            val idGen = UuidV7Generator(clock)
            val rideId = idGen.next()
            val zoneId = idGen.next()
            val snapshot = UnifiedExportSnapshot(
                rideId = rideId,
                seed = 42L,
                appliedTrimMeters = 112.4,
                maskedTrackSegments = listOf(
                    TrackSegment(
                        index = 0,
                        points = listOf(
                            TrackPoint(48.145000, 11.596000, 1_760_000_000_000L, 518.0, 5.0, 6.2),
                            TrackPoint(48.152000, 11.608000, 1_760_000_060_000L, 521.0, 5.0, 6.4),
                        ),
                    ),
                    TrackSegment(
                        index = 1,
                        points = listOf(
                            TrackPoint(48.154000, 11.612000, 1_760_000_120_000L, 523.0, 5.0, 6.4),
                            TrackPoint(48.160000, 11.618000, 1_760_000_180_000L, 525.0, 5.0, 6.5),
                        ),
                    ),
                ),
                maskedFogCorridors = emptyList(),
                maskedHexIds = setOf(HexId(0x8a1f1d4a8907fffL), HexId(0x8a1f1d4a8917fffL)),
                appliedZoneIds = listOf(zoneId),
            )

            val artifact = AndroidShareExportGateway.prepareArtifact(
                cacheDir = tempRoot,
                rideTitle = "Loop & Bridge <Test>",
                distanceKmText = "12.4",
                snapshot = snapshot,
            )
            assertTrue(artifact.gpxFile.exists())
            assertEquals(112, artifact.trimmedMeters)

            val xml = artifact.gpxFile.readText(Charsets.UTF_8)
            assertTrue(xml.contains("Loop &amp; Bridge &lt;Test&gt;"))
            assertTrue(xml.contains("lat=\"48.145000\" lon=\"11.596000\""))
            assertTrue(xml.contains("lat=\"48.152000\" lon=\"11.608000\""))
            assertTrue(!xml.contains("48.1372"))
            assertTrue(!xml.contains("11.5756"))

            val coordinatesBySegment = Regex("""<trkseg>([\s\S]*?)</trkseg>""")
                .findAll(xml)
                .map { segment ->
                    Regex("""<trkpt lat="([^"]+)" lon="([^"]+)"[>]""")
                        .findAll(segment.groupValues[1])
                        .map { it.groupValues[1] to it.groupValues[2] }
                        .toList()
                }
                .toList()
            assertEquals(
                listOf(
                    listOf("48.145000" to "11.596000", "48.152000" to "11.608000"),
                    listOf("48.154000" to "11.612000", "48.160000" to "11.618000"),
                ),
                coordinatesBySegment,
            )

            val withoutZone = snapshot.copy(appliedZoneIds = emptyList())
            fun summary(
                source: UnifiedExportSnapshot,
                confirmedNewHexCount: Int?,
                activePrivacyZoneCount: Int = source.appliedZoneIds.size,
            ): String = AndroidShareExportGateway.buildShareSummaryText(
                rideTitle = "Loop & Bridge <Test>",
                distanceKmText = "12.4",
                snapshot = source,
                activePrivacyZoneCount = activePrivacyZoneCount,
                confirmedNewHexCount = confirmedNewHexCount,
            )
            val maskedWithReceipt = summary(snapshot, confirmedNewHexCount = 3, activePrivacyZoneCount = 0)
            val unknown = summary(withoutZone, confirmedNewHexCount = null)
            val confirmed = summary(withoutZone, confirmedNewHexCount = 3)

            assertTrue(artifact.summaryText.contains("12.4 км"))
            assertTrue(artifact.summaryText.contains("112 м"))
            assertTrue(!artifact.summaryText.contains("48.145"))
            assertEquals(artifact.summaryText, maskedWithReceipt)
            assertFalse(artifact.summaryText.contains("гекс"))
            assertFalse(unknown.contains("гекс"))
            assertTrue(confirmed.contains(" · +3 гекса\n"))
            assertFalse(confirmed.contains("+2 гекс"))
            for (text in listOf(artifact.summaryText, unknown, confirmed)) {
                assertFalse(text.contains("48.1372"))
                assertFalse(text.contains("11.5756"))
                assertFalse(Regex("""\d+\.\d{3,}""").containsMatchIn(text))
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun bulkArchiveParsesEachActivityWithItsOwnPointBudgetAndReportsEntryErrors() = runTest {
        val root = Files.createTempDirectory("import-bulk").toFile()
        val clock = Clock { 1_760_000_000_000L }
        val ids = UuidV7Generator(clock)
        val graph = createTestGraph(root, ids.next(), clock, ids, StandardTestDispatcher(testScheduler)) { HexId(12) }
        try {
            val zip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { out ->
                    for (name in listOf("first.gpx", "broken.gpx", "last.gpx")) {
                        out.putNextEntry(ZipEntry(name))
                        out.write(name.encodeToByteArray())
                        out.closeEntry()
                    }
                }
            }.toByteArray()
            val calls = mutableListOf<String>()
            val batch = AndroidActivityImportBuilder.stageDocuments(root, graph, listOf("bulk.zip" to { zip.inputStream() }),
                extractArchive = ::extractTestArchive,
            ) { file, format ->
                assertEquals(NativeImportFormat.GPX, format)
                val entry = file.readText()
                calls += entry
                check(entry != "broken.gpx") { "Native import failed (status=4)" }
                listOf(NativeParsedTrack(format!!, listOf(NativeGpsFix(100,50.0,10.0), NativeGpsFix(200,51.0,11.0,segmentIndex=2))))
            }.getOrThrow()
            val outcomes = batch.candidates.map { it.parse() }
            assertEquals(listOf("first.gpx", "broken.gpx", "last.gpx"), calls)
            assertTrue(outcomes.first() is ImportEntryOutcome.Parsed)
            assertTrue(outcomes[1] is ImportEntryOutcome.Failed)
            assertTrue(outcomes.last() is ImportEntryOutcome.Parsed)
        } finally {
            graph.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun importsValidTrackBesideMediaAndOversizedNestedGzip() = runTest {
        val root = Files.createTempDirectory("import-media").toFile()
        val clock = Clock { 1_760_000_000_000L }
        val ids = UuidV7Generator(clock)
        val native = JvmJniNativeBridge.loadFromAbsolutePath(checkNotNull(System.getProperty("traverse.jni.lib.path"))).recording
        val graph = createTestGraph(root, ids.next(), clock, ids, StandardTestDispatcher(testScheduler), native) { HexId(12) }
        try {
            val oversized = ByteArrayOutputStream().apply {
                java.util.zip.GZIPOutputStream(this).use { it.write(ByteArray(128 * 1024)) }
            }.toByteArray()
            val zip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { out ->
                    for ((name, bytes) in listOf(
                        "media/photo.jpg" to Random(117).nextBytes(65536),
                        "activities.csv" to "id,name".encodeToByteArray(),
                        "large.GPX.GZ" to oversized,
                        "valid.gpx" to """<gpx version="1.1"><trk><trkseg><trkpt lat="55.72" lon="37.58"/></trkseg></trk></gpx>""".encodeToByteArray(),
                    )) {
                        out.putNextEntry(ZipEntry(name))
                        out.write(bytes)
                        out.closeEntry()
                    }
                }
            }.toByteArray()
            val batch = AndroidActivityImportBuilder.stageDocuments(root, graph,
                listOf("export.zip" to { zip.inputStream() }), extractArchive = ::extractTestArchive,
            ) { file, format ->
                file.inputStream().use { input ->
                    val fd = FileDescriptor::class.java.getDeclaredField("fd").apply { isAccessible = true }
                    listOf(native.parseImportTrackFd(fd.getInt(input.fd), requireNotNull(format)))
                }
            }.getOrThrow()
            assertEquals(listOf("large.GPX.GZ", "valid.gpx"), batch.candidates.map { it.entryPath })
            assertTrue(batch.candidates.first().parse() is ImportEntryOutcome.Failed)
            val ride = (batch.candidates.last().parse() as ImportEntryOutcome.Parsed).ride
            assertEquals(setOf(HexId(native.latLngToCell(55.72, 37.58, 10))), ride.unlockedHexIds)
            assertTrue(batch.batchDir.listFiles()!!.isEmpty())
        } finally {
            graph.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun importedRideKeepsTheTrackButUnlocksOnlyClassifiedCyclingCells() = runTest {
        val root = Files.createTempDirectory("import-classification").toFile()
        val native = JvmJniNativeBridge.loadFromAbsolutePath(checkNotNull(System.getProperty("traverse.jni.lib.path"))).recording
        val clock = Clock { 1_760_000_000_000L }
        val ids = UuidV7Generator(clock)
        val graph = createTestGraph(root, ids.next(), clock, ids, StandardTestDispatcher(testScheduler), native) { HexId(12) }
        try {
            val fixes = listOf(
                NativeGpsFix(1000, 55.75, 37.60),
                NativeGpsFix(2000, 55.76, 37.62, segmentIndex = 1),
                NativeGpsFix(10500, 55.76, 37.623, segmentIndex = 1),
                NativeGpsFix(11500, 55.76, 38.0, segmentIndex = 1),
            )
            val batch = AndroidActivityImportBuilder.stageDocuments(root, graph,
                listOf("ride.gpx" to { "track".byteInputStream() }),
            ) { _, _ -> listOf(NativeParsedTrack(NativeImportFormat.GPX, fixes)) }.getOrThrow()
            val ride = (batch.candidates.single().parse() as ImportEntryOutcome.Parsed).ride
            assertEquals(4, ride.track!!.segments.sumOf { it.points.size })
            assertEquals(setOf(HexId(native.latLngToCell(55.75, 37.60, 10))), ride.unlockedHexIds)
        } finally {
            graph.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun importWithoutDemRequiresExplicitOverrideForSustainedFastSegments() = runTest {
        val root = Files.createTempDirectory("import-quarantine").toFile()
        val native = JvmJniNativeBridge.loadFromAbsolutePath(checkNotNull(System.getProperty("traverse.jni.lib.path"))).recording
        val clock = Clock { 1_760_000_000_000L }
        val ids = UuidV7Generator(clock)
        val graph = createTestGraph(root, ids.next(), clock, ids, StandardTestDispatcher(testScheduler), native) { HexId(12) }
        try {
            val clean = NativeGpsFix(100, 0.1, 0.0)
            val sustained = (0..6).map { step ->
                NativeGpsFix(1000L + step * 5000L, 0.0, step * 0.00069,
                    altitudeM = 60f - step * 5, segmentIndex = 1)
            }
            val extremeAndTeleport = listOf(
                NativeGpsFix(40000, 0.0, 0.10, segmentIndex = 2),
                NativeGpsFix(50000, 0.0, 0.102, segmentIndex = 2),
                NativeGpsFix(51000, 0.0, 0.15, segmentIndex = 2),
            )
            val points = listOf(clean) + sustained + extremeAndTeleport
            val batch = AndroidActivityImportBuilder.stageDocuments(root, graph,
                listOf("ride.gpx" to { "track".byteInputStream() }),
            ) { _, _ -> listOf(NativeParsedTrack(NativeImportFormat.GPX, points)) }.getOrThrow()
            val ride = (batch.candidates.single().parse() as ImportEntryOutcome.Parsed).ride
            assertEquals(points.size, ride.track!!.segments.sumOf { it.points.size })
            assertEquals(setOf(HexId(native.latLngToCell(clean.latDeg, clean.lonDeg, 10))), ride.unlockedHexIds)
            assertTrue(native.confirmedDescentToCells(sustained, 10).size > 1)
            assertEquals(IntegrityFlag.TRIMMED_MOTORIZED, ride.provenance.integrityFlag)
            assertTrue(ride.track!!.segments.any { it.suspectedMotorized })
        } finally {
            graph.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun demHexIndexAllowsSteepDescentAndQuarantinesFlatCarWithRealIntegrityFlag() = runTest {
        val root = Files.createTempDirectory("dem-anticheat-import").toFile()
        val native = JvmJniNativeBridge.loadFromAbsolutePath(checkNotNull(System.getProperty("traverse.jni.lib.path"))).recording
        val clock = Clock { 1_760_000_000_000L }
        val ids = UuidV7Generator(clock)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val packDir = File(root, "region_packs/ru-mow-moscow-center").apply { mkdirs() }

        // Build synthetic hex_index.bin.zst covering two Moscow corridors:
        // 1) Steep cycling descent (-5% grade) along lat=55.7500, lon=37.6000..37.6120
        // 2) Flat road (0% grade) along lat=55.7700, lon=37.6000..37.6120
        val descentStartLat = 55.7500
        val flatStartLat = 55.7700
        val startLon = 37.6000
        val cosLat = cos(Math.toRadians(descentStartLat))
        val stepDegLon = (15.2778 / (111_320.0 * cosLat)) // 55 km/h = 15.2778 m/s at 1 Hz

        val descentPoints = (0..35).map { sec ->
            NativeGpsFix(
                timestampMs = 1_760_000_000_000L + sec * 1_000L,
                latDeg = descentStartLat,
                lonDeg = startLon + sec * stepDegLon,
                altitudeM = Float.NaN, // Prove grade comes from DEM hex_index, NOT noisy GPS altitude
            )
        }
        val flatPoints = (0..35).map { sec ->
            NativeGpsFix(
                timestampMs = 1_760_000_100_000L + sec * 1_000L,
                latDeg = flatStartLat,
                lonDeg = startLon + sec * stepDegLon,
                altitudeM = Float.NaN,
            )
        }

        val cellElevations = LinkedHashMap<Long, Short>()
        for (pt in descentPoints) {
            val origin = native.latLngToCell(pt.latDeg, pt.lonDeg, 10)
            for (cell in native.gridDiskK1(origin)) {
                val center = native.cellToLatLng(cell)
                val eastMeters = (center.lonDeg - startLon) * 111_320.0 * cosLat
                val elev = (250.0 - 0.05 * eastMeters).toInt().coerceIn(-500, 9000).toShort()
                cellElevations[cell] = elev
            }
        }
        for (pt in flatPoints) {
            val origin = native.latLngToCell(pt.latDeg, pt.lonDeg, 10)
            for (cell in native.gridDiskK1(origin)) {
                cellElevations[cell] = 150
            }
        }
        val tvhxBytes = buildTvhxBytes(cellElevations)
        File(packDir, RegionPackDemProvider.HEX_INDEX_FILENAME).writeBytes(encodeTvz1(tvhxBytes))

        val graph = createTestGraph(root, ids.next(), clock, ids, dispatcher, native) { HexId(native.latLngToCell(it.latDeg, it.lonDeg, 8)) }
        try {
            val batch = AndroidActivityImportBuilder.stageDocuments(
                root,
                graph,
                listOf(
                    "descent.gpx" to { "d".byteInputStream() },
                    "flat_car.gpx" to { "c".byteInputStream() },
                ),
            ) { file, _ ->
                val pts = if (file.readText() == "d") descentPoints else flatPoints
                listOf(NativeParsedTrack(NativeImportFormat.GPX, pts))
            }.getOrThrow()

            val descentRide = (batch.candidates[0].parse() as ImportEntryOutcome.Parsed).ride
            assertEquals(IntegrityFlag.CLEAN, descentRide.provenance.integrityFlag)
            assertTrue(descentRide.track!!.segments.none { it.suspectedMotorized })
            assertTrue(descentRide.unlockedHexIds.size >= 4, "Expected steep descent to unlock H3 Res 10 hexes")
            assertTrue(descentRide.res7FilterHexIds.isNotEmpty())
            assertTrue(descentRide.distanceMeters > 450.0)

            val carRide = (batch.candidates[1].parse() as ImportEntryOutcome.Parsed).ride
            assertEquals(IntegrityFlag.TRIMMED_MOTORIZED, carRide.provenance.integrityFlag)
            assertTrue(carRide.track!!.segments.any { it.suspectedMotorized })
            assertTrue(carRide.unlockedHexIds.isEmpty(), "Expected flat 55 km/h car segment to unlock 0 hexes")
            assertEquals(0.0, carRide.distanceMeters, 1e-6)
        } finally {
            graph.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun endToEndUserOverriddenDescentRestoresHexesForImportedAndRecordedRides() = runTest {
        val root = Files.createTempDirectory("descent-override-e2e").toFile()
        val native = JvmJniNativeBridge.loadFromAbsolutePath(checkNotNull(System.getProperty("traverse.jni.lib.path"))).recording
        val clock = Clock { 1_760_000_000_000L }
        val ids = UuidV7Generator(clock)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val graph = createTestGraph(root, ids.next(), clock, ids, dispatcher, native) {
            HexId(native.latLngToCell(it.latDeg, it.lonDeg, 8))
        }
        try {
            // 1) Imported quarantined ride -> BulkImportViewModel -> PostRideSummaryViewModel.OverrideQuarantinedDescent
            val lat = 55.7600
            val startLon = 37.6100
            val cosLat = cos(Math.toRadians(lat))
            val stepLon = 15.5 / (111_320.0 * cosLat) // ~55.8 km/h without DEM -> TRIMMED_MOTORIZED
            val importedFixes = (0..32).map { sec ->
                NativeGpsFix(1_760_000_000_000L + sec * 1_000L, lat, startLon + sec * stepLon)
            }
            val batch = AndroidActivityImportBuilder.stageDocuments(
                root,
                graph,
                listOf("fast_import.gpx" to { "x".byteInputStream() }),
            ) { _, _ -> listOf(NativeParsedTrack(NativeImportFormat.GPX, importedFixes)) }.getOrThrow()

            graph.bulkImportViewModel.onIntent(BulkImportIntent.StartImport(batch.candidates))
            val deadline = System.nanoTime() + 5_000_000_000L
            while (graph.bulkImportViewModel.uiState.value.phase != BulkImportPhase.COMPLETED &&
                System.nanoTime() < deadline
            ) {
                advanceUntilIdle()
                Thread.sleep(10)
            }
            val completedImport = graph.bulkImportViewModel.uiState.value
            assertEquals(BulkImportPhase.COMPLETED, completedImport.phase)
            val quarantinedId = completedImport.quarantinedRideIds.single()

            val storedBefore = checkNotNull(graph.storage.getRideById(quarantinedId))
            assertEquals(IntegrityFlag.TRIMMED_MOTORIZED, storedBefore.provenance.integrityFlag)
            assertTrue(storedBefore.unlockedHexIds.isEmpty())

            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(quarantinedId))
            advanceUntilIdle()
            assertTrue(graph.postRideSummaryViewModel.uiState.value.canOverrideDescent)

            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.OverrideQuarantinedDescent)
            advanceUntilIdle()

            val storedAfter = checkNotNull(graph.storage.getRideById(quarantinedId))
            assertEquals(IntegrityFlag.USER_OVERRIDDEN_DESCENT, storedAfter.provenance.integrityFlag)
            assertTrue(storedAfter.track!!.segments.none { it.suspectedMotorized })
            assertTrue(storedAfter.unlockedHexIds.size >= 4)
            assertTrue(storedAfter.res7FilterHexIds.isNotEmpty())
            assertTrue(storedAfter.distanceMeters > 450.0)
            val liveHexes = graph.storage.getLiveUnlockedHexes().mapTo(linkedSetOf()) { it.id }
            assertEquals(storedAfter.unlockedHexIds, liveHexes)
            graph.storage.rebuildUnlockedHexes()
            assertEquals(liveHexes, graph.storage.getLiveUnlockedHexes().mapTo(linkedSetOf()) { it.id })

            // 2) Live recorded ride -> ActiveRideHudViewModel -> TRIMMED_MOTORIZED -> USER_OVERRIDDEN_DESCENT
            val recLat = 55.7800
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.StartRide(graph.riderId, title = "Live Fast Descent"))
            advanceUntilIdle()
            for (sec in 0..32) {
                val pt = TrackPoint(recLat, startLon + sec * stepLon, 1_760_005_000_000L + sec * 1_000L)
                val cell = HexId(native.latLngToCell(pt.latDeg, pt.lonDeg, 10))
                graph.activeRideHudViewModel.onIntent(
                    ActiveRideHudIntent.RecordFix(
                        point = pt,
                        discoveredHexId = cell,
                        startH3Res8 = HexId(native.latLngToCell(pt.latDeg, pt.lonDeg, 8)),
                    ),
                )
            }
            advanceUntilIdle()
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.SUMMARY, graph.activeRideHudViewModel.uiState.value.phase)
            val recordedRide = checkNotNull(graph.activeRideHudViewModel.uiState.value.completedRide)
            assertEquals(IntegrityFlag.TRIMMED_MOTORIZED, recordedRide.provenance.integrityFlag)
            assertTrue(recordedRide.unlockedHexIds.isEmpty())

            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(recordedRide.id))
            advanceUntilIdle()
            assertTrue(graph.postRideSummaryViewModel.uiState.value.canOverrideDescent)
            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.OverrideQuarantinedDescent)
            advanceUntilIdle()

            val recordedAfter = checkNotNull(graph.storage.getRideById(recordedRide.id))
            assertEquals(IntegrityFlag.USER_OVERRIDDEN_DESCENT, recordedAfter.provenance.integrityFlag)
            assertTrue(recordedAfter.unlockedHexIds.size >= 4)
            assertTrue(recordedAfter.distanceMeters > 450.0)
        } finally {
            graph.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun unverifiedNoTimestampGpxUnlocksObservedCellsOnlyAndBreaksTeleports() = runTest {
        val root = Files.createTempDirectory("timeless-gpx").toFile()
        val native = JvmJniNativeBridge.loadFromAbsolutePath(checkNotNull(System.getProperty("traverse.jni.lib.path"))).recording
        val clock = Clock { 1_760_000_000_000L }
        val ids = UuidV7Generator(clock)
        val graph = createTestGraph(root, ids.next(), clock, ids, StandardTestDispatcher(testScheduler), native) {
            HexId(native.latLngToCell(it.latDeg, it.lonDeg, 8))
        }
        try {
            val ptA = NativeGpsFix(0L, 55.7500, 37.6000)
            val ptB = NativeGpsFix(0L, 55.7500, 37.6040) // ~250 m east (< 300 m, skips intermediate hex)
            val ptC = NativeGpsFix(0L, 55.7600, 37.6500) // > 3 km teleport jump (> 300 m)
            val fixes = listOf(ptA, ptB, ptC)

            val ac = checkNotNull(native.classifySegments(fixes))
            assertTrue(ac.unverifiedNoTimestampCount >= 1)
            assertTrue(ac.teleportBreakCount >= 1)

            val batch = AndroidActivityImportBuilder.stageDocuments(
                root,
                graph,
                listOf("timeless.gpx" to { "t".byteInputStream() }),
            ) { _, _ -> listOf(NativeParsedTrack(NativeImportFormat.GPX, fixes)) }.getOrThrow()

            val ride = (batch.candidates.single().parse() as ImportEntryOutcome.Parsed).ride
            assertEquals(IntegrityFlag.CLEAN, ride.provenance.integrityFlag)
            val observedCells = setOf(
                HexId(native.latLngToCell(ptA.latDeg, ptA.lonDeg, 10)),
                HexId(native.latLngToCell(ptB.latDeg, ptB.lonDeg, 10)),
            )
            // ADR-003 §2.4: UNVERIFIED_NO_TIMESTAMP must NOT interpolate intermediate hexes between ptA and ptB,
            // and ptC after > 300 m teleport break must NOT bridge distance.
            assertEquals(observedCells, ride.unlockedHexIds)
            assertEquals(2, ride.track!!.segments.size)
            assertTrue(ride.distanceMeters in 200.0..300.0, "Expected only ptA->ptB distance, got ${ride.distanceMeters}")
        } finally {
            graph.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun demProviderHandlesRealZstdVoidCellsCorruptCrcAndConcurrentAtomicSwap() {
        val root = Files.createTempDirectory("dem-provider-stress").toFile()
        val native = JvmJniNativeBridge.loadFromAbsolutePath(checkNotNull(System.getProperty("traverse.jni.lib.path"))).recording
        val packDir = File(root, "ru-mow-moscow-center").apply { mkdirs() }
        val targetFile = File(packDir, RegionPackDemProvider.HEX_INDEX_FILENAME)
        try {
            // 1) Real Zstd frame test (compressed with zstd -15 --check: 32 records, elev=150..180)
            val originLat = 55.7539
            val originLon = 37.6208
            val originCell = native.latLngToCell(originLat, originLon, 10)
            val disk = native.gridDiskK1(originCell)
            val voidMap = LinkedHashMap<Long, Short>()
            voidMap[originCell] = RegionPackDemProvider.SRTM_VOID_ELEVATION_M.toShort()
            for (c in disk) {
                if (c != originCell) voidMap[c] = 172
            }
            val tvhxVoid = buildTvhxBytes(voidMap)
            val zstdPath = File("/opt/homebrew/bin/zstd").takeIf { it.canExecute() }
                ?: File("/usr/bin/zstd").takeIf { it.canExecute() }
            if (zstdPath != null) {
                val proc = ProcessBuilder(zstdPath.absolutePath, "-c", "-15", "--check").start()
                proc.outputStream.use { it.write(tvhxVoid) }
                val zstBytes = proc.inputStream.readBytes()
                assertEquals(0, proc.waitFor())
                targetFile.writeBytes(zstBytes)
            } else {
                targetFile.writeBytes(encodeTvz1(tvhxVoid))
            }

            val provider = RegionPackDemProvider(root, native)
            // Origin cell is SRTM void (-32768), but valid 1-ring neighbors (172 m) provide exact boundary recovery!
            val recovered = provider.elevationMeters(originLat, originLon)
            assertNotNull(recovered)
            assertEquals(172.0, recovered, 0.5)
            // Far outside pack returns null
            assertNull(provider.elevationMeters(48.1372, 11.5756))

            // 2) Corrupt CRC32 is safely rejected without crashing
            val badTvhx = tvhxVoid.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0xFF).toByte() }
            targetFile.writeBytes(encodeTvz1(badTvhx))
            assertNull(provider.elevationMeters(originLat, originLon))

            // 3) Concurrent atomic swap while readers query elevationMeters
            val v1Bytes = encodeTvz1(buildTvhxBytes(disk.associateWith { 150.toShort() }))
            val v2Bytes = encodeTvz1(buildTvhxBytes(disk.associateWith { 210.toShort() }))
            targetFile.writeBytes(v1Bytes)
            assertEquals(150.0, checkNotNull(provider.elevationMeters(originLat, originLon)), 0.1)

            val failure = AtomicReference<Throwable?>(null)
            val pool = Executors.newFixedThreadPool(4)
            try {
                val writer = pool.submit {
                    try {
                        for (i in 0 until 40) {
                            val staging = File(packDir, ".swap-$i.tmp")
                            staging.writeBytes(if (i % 2 == 0) v2Bytes else v1Bytes)
                            Files.move(
                                staging.toPath(),
                                targetFile.toPath(),
                                StandardCopyOption.ATOMIC_MOVE,
                                StandardCopyOption.REPLACE_EXISTING,
                            )
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    }
                }
                val readers = (0 until 3).map {
                    pool.submit {
                        try {
                            for (i in 0 until 80) {
                                val elev = provider.elevationMeters(originLat, originLon)
                                if (elev != null) {
                                    assertTrue(
                                        elev in 149.0..151.0 || elev in 209.0..211.0,
                                        "Unexpected torn elevation during atomic swap: $elev",
                                    )
                                }
                            }
                        } catch (t: Throwable) {
                            failure.compareAndSet(null, t)
                        }
                    }
                }
                writer.get(15, TimeUnit.SECONDS)
                readers.forEach { it.get(15, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }
            assertNull(failure.get(), "Concurrent atomic swap failed: ${failure.get()}")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun demProviderNegativeCachesCorruptPackAlongsideValidPackWithoutThrashing() = runTest {
        val root = Files.createTempDirectory("dem-negative-cache").toFile()
        val native = JvmJniNativeBridge.loadFromAbsolutePath(checkNotNull(System.getProperty("traverse.jni.lib.path"))).recording
        val validPackDir = File(root, "pack-a-valid").apply { mkdirs() }
        val corruptPackDir = File(root, "pack-b-corrupt").apply { mkdirs() }
        val validFile = File(validPackDir, RegionPackDemProvider.HEX_INDEX_FILENAME)
        val corruptFile = File(corruptPackDir, RegionPackDemProvider.HEX_INDEX_FILENAME)
        try {
            val moscowLat = 55.7539
            val moscowLon = 37.6208
            val moscowDisk = native.gridDiskK1(native.latLngToCell(moscowLat, moscowLon, 10))
            validFile.writeBytes(encodeTvz1(buildTvhxBytes(moscowDisk.associateWith { 180.toShort() })))
            corruptFile.writeBytes("CORRUPT_UNFINISHED_PACK".encodeToByteArray())

            val diagnostics = ArrayList<String>()
            val provider = RegionPackDemProvider(root, native, onDiagnostic = diagnostics::add)
            repeat(20) {
                val elev = provider.elevationMeters(moscowLat, moscowLon)
                assertNotNull(elev)
                assertEquals(180.0, elev, 0.1)
            }
            assertEquals(1, provider.reloadCount, "Corrupt pack must be negative-cached without re-scanning")
            assertEquals(2, provider.fileReadCount, "Valid and corrupt files must each be read once across 20 queries")
            assertEquals(1, diagnostics.size, "Diagnostic for corrupt pack must be emitted once per fingerprint")

            // Replacing the corrupt pack with a valid Berlin pack invalidates negative cache and loads cleanly
            val berlinLat = 52.5145
            val berlinLon = 13.3501
            val berlinDisk = native.gridDiskK1(native.latLngToCell(berlinLat, berlinLon, 10))
            val repairedStage = File(corruptPackDir, ".repaired.tmp")
            repairedStage.writeBytes(encodeTvz1(buildTvhxBytes(berlinDisk.associateWith { 42.toShort() })))
            Files.move(
                repairedStage.toPath(),
                corruptFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            val berlinElev = provider.elevationMeters(berlinLat, berlinLon)
            assertNotNull(berlinElev)
            assertEquals(42.0, berlinElev, 0.1)
            assertEquals(2, provider.reloadCount)

            // Also verify single-pass DEM memoization across classifySegments + trackToCells during Android import
            var demCallCount = 0
            val countingDem = DemElevationProvider { _, _ ->
                demCallCount++
                150.0
            }
            val clock = Clock { 1_760_000_000_000L }
            val ids = UuidV7Generator(clock)
            val graph = createTestGraph(
                rootDir = root,
                riderId = ids.next(),
                clock = clock,
                idGen = ids,
                dispatcher = StandardTestDispatcher(testScheduler),
                recording = native,
                demElevationProvider = countingDem,
                startCellResolver = { HexId(native.latLngToCell(it.latDeg, it.lonDeg, 8)) },
            )
            try {
                val uniqueFixes = (0 until 10).map { i ->
                    NativeGpsFix(1_760_000_000_000L + i * 1_000L, 55.7500 + i * 0.00005, 37.6000)
                }
                val batch = AndroidActivityImportBuilder.stageDocuments(
                    root,
                    graph,
                    listOf("single_pass.gpx" to { "p".byteInputStream() }),
                ) { _, _ -> listOf(NativeParsedTrack(NativeImportFormat.GPX, uniqueFixes)) }.getOrThrow()
                val outcome = batch.candidates.single().parse()
                assertTrue(outcome is ImportEntryOutcome.Parsed)
                assertEquals(uniqueFixes.size, demCallCount, "DEM provider must be sampled once per unique track coordinate")
            } finally {
                graph.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun buildTvhxBytes(cells: Map<Long, Short>): ByteArray {
        val sorted = cells.entries.sortedWith { a, b -> java.lang.Long.compareUnsigned(a.key, b.key) }
        val records = ByteBuffer.allocate(sorted.size * 12).order(ByteOrder.LITTLE_ENDIAN)
        var minE = Int.MAX_VALUE
        var maxE = Int.MIN_VALUE
        var sumE = 0L
        var validCnt = 0
        for ((h3, elev) in sorted) {
            records.putLong(h3)
            records.putShort(elev)
            records.put(1)
            records.put(1)
            val e = elev.toInt()
            if (e != RegionPackDemProvider.SRTM_VOID_ELEVATION_M) {
                if (e < minE) minE = e
                if (e > maxE) maxE = e
                sumE += e
                validCnt++
            }
        }
        val payload = records.array()
        val crc = CRC32().apply { update(payload) }.value.toInt()
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.put("TVHX".encodeToByteArray())
        header.putShort(1)
        header.put(10)
        header.put(1)
        header.putInt(sorted.size)
        header.putShort(if (validCnt > 0) minE.toShort() else 0)
        header.putShort(if (validCnt > 0) maxE.toShort() else 0)
        header.putInt(if (validCnt > 0) ((sumE * 100L) / validCnt).toInt() else 0)
        header.putInt(crc)
        return header.array() + payload
    }

    private fun encodeTvz1(raw: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(raw)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        deflater.end()
        val prefix = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        prefix.put("TVZ1".encodeToByteArray())
        prefix.putInt(raw.size)
        return prefix.array() + out.toByteArray()
    }

    private fun extractTestArchive(source: File, directory: File, limit: Long): List<String> {
        return java.util.zip.ZipFile(source).use { zip ->
            val entries = zip.entries().asSequence().filter { AndroidActivityImportBuilder.formatFor(it.name) != null }.toList().reversed()
            entries.forEachIndexed { index, entry ->
                require(entry.size <= limit)
                zip.getInputStream(entry).use { input ->
                    File(directory, "entry-$index").outputStream().use { input.copyTo(it) }
                }
            }
            entries.map { it.name }
        }
    }

    @Test
    fun rejectsOversizedSkippedEntryAndCleansUpAfterErrorsOrCancellation() = runTest {
        val root = Files.createTempDirectory("import-budget").toFile()
        val cache = File(root, "import-cache").apply { mkdir() }
        val clock = Clock { 1_760_000_000_000L }
        val ids = UuidV7Generator(clock)
        val graph = createTestGraph(root, ids.next(), clock, ids, StandardTestDispatcher(testScheduler)) { null }
        try {
            val archive = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { out ->
                    out.putNextEntry(ZipEntry("skipped.bin"))
                    out.write(ByteArray(1024 * 1024))
                    out.closeEntry()
                }
            }.toByteArray()
            var decoded = false
            val result = AndroidActivityImportBuilder.stageDocuments(cache, graph, listOf(
                "bulk.zip" to { archive.inputStream() },
            )) { _, _ -> decoded = true; emptyList() }
            assertTrue(result.isFailure)
            assertTrue(!decoded)
            assertTrue(cache.listFiles()!!.isEmpty())

            val oversized = AndroidActivityImportBuilder.stageDocuments(cache, graph,
                listOf("ride.fit" to { ByteArray(9).inputStream() }), maxTotalBytes = 8,
            ) { _, _ -> decoded = true; emptyList() }
            assertTrue(oversized.isFailure)
            assertTrue(!decoded)
            assertTrue(cache.listFiles()!!.isEmpty())

            kotlin.test.assertFailsWith<CancellationException> {
                AndroidActivityImportBuilder.stageDocuments(cache, graph,
                    listOf("ride.gpx" to { throw CancellationException() }),
                ) { _, _ -> emptyList() }
            }
            assertTrue(cache.listFiles()!!.isEmpty())
        } finally {
            graph.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun concurrentImportGuardBlocksSelectionWhileRunning() {
        assertTrue(!AndroidActivityImportBuilder.canStartNewImportSelection(BulkImportPhase.RUNNING))
        assertTrue(AndroidActivityImportBuilder.canStartNewImportSelection(BulkImportPhase.IDLE))
        assertTrue(AndroidActivityImportBuilder.canStartNewImportSelection(BulkImportPhase.COMPLETED))
        assertTrue(AndroidActivityImportBuilder.canStartNewImportSelection(BulkImportPhase.CANCELLED))
    }

    @Test
    fun compatLocationListenerImplementsApi28CallbacksAndTunnelExitContinuesRecording() = runTest {
        val listener = AndroidLocationFeedController.createCompatLocationListener {}
        listener.onProviderEnabled("gps")
        listener.onProviderDisabled("gps")
        @Suppress("DEPRECATION")
        listener.onStatusChanged("gps", 0, null)

        val tempRoot = Files.createTempDirectory("traverse-tunnel-exit").toFile()
        try {
            val clock = Clock { 1_760_000_000_000L }
            val idGen = UuidV7Generator(clock)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val startRes8 = HexId(0x881f1d4a89fffffL)
            val riderId = idGen.next()
            val graph = createTestGraph(File(tempRoot, "tunnel"), riderId, clock, idGen, dispatcher) { startRes8 }

            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.StartRide(riderId = riderId, bikeId = null, title = "Tunnel Ride"),
            )
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, graph.activeRideHudViewModel.uiState.value.phase)

            val beforeTunnel = TrackPoint(48.1372, 11.5756, 1_760_000_000_000L, 520.0, 5.0, 6.0)
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.RecordFix(beforeTunnel))
            advanceUntilIdle()
            assertEquals(1, graph.activeRideHudViewModel.uiState.value.confirmedFixCount)

            // Tunnel screen keeps RECORDING active (no MarkSystemInterruption), so first fix on exit appends immediately.
            val afterTunnel = TrackPoint(48.1390, 11.5770, 1_760_000_045_000L, 521.0, 6.0, 6.2)
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.RecordFix(afterTunnel))
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, graph.activeRideHudViewModel.uiState.value.phase)
            assertEquals(2, graph.activeRideHudViewModel.uiState.value.confirmedFixCount)
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun createTestGraph(
        rootDir: File,
        riderId: com.traverse.domain.model.UuidV7,
        clock: Clock,
        idGen: UuidV7Generator,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        recording: NativeRecordingBridge = StubRecBridge,
        demElevationProvider: DemElevationProvider? = null,
        startCellResolver: StartCellResolverPort,
    ): TraVerseAppGraph {
        val paths = TraVerseStoragePaths(
            mainDbFile = File(File(rootDir, "main"), "main.sqlite"),
            healthKitDbFile = File(File(rootDir, "hk"), "hk.sqlite"),
            cacheDbFile = File(File(rootDir, "cache"), "unlocked_hexes.sqlite"),
            walDirectory = File(rootDir, "wal"),
            importCheckpointsFile = File(File(rootDir, "checkpoints"), "checkpoints.tsv"),
            diagnosticsDirectory = File(rootDir, "diag"),
        )
        paths.mainDbFile.parentFile?.mkdirs()
        paths.healthKitDbFile.parentFile?.mkdirs()
        paths.cacheDbFile.parentFile?.mkdirs()
        paths.walDirectory.mkdirs()
        paths.diagnosticsDirectory.mkdirs()
        val bundle = JvmStorageFactory.create(
            mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
            hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
            cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
        )
        val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
        return TraVerseAppGraph.create(
            riderId = riderId,
            storageHandle = handle,
            nativeBridges = TraVerseNativeBridges(recording, StubRouteBridge, StubFogBridge),
            clock = clock,
            idGenerator = idGen,
            parentScope = CoroutineScope(dispatcher),
            ownsScope = false,
            demElevationProvider = demElevationProvider,
            startCellResolver = startCellResolver,
        )
    }
}

private object StubRecBridge : NativeRecordingBridge {
    override fun trackToCells(points: List<NativeGpsFix>, resolution: Int): LongArray {
        assertEquals(10, resolution)
        assertEquals(listOf(0, 2), points.map { it.segmentIndex })
        return longArrayOf(123)
    }

    override fun abiVersion(): Int = 1
    override fun h3PinMajor(): Int = 4
    override fun openWal(path: String): Long = 1L
    override fun appendFix(walHandle: Long, fix: NativeGpsFix): TvRecStatus = TvRecStatus.OK
    override fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery = NativeWalRecovery(TvRecStatus.OK)
    override fun closeWal(walHandle: Long): TvRecStatus = TvRecStatus.OK
    override fun clipCircles(
        points: List<NativeGpsFix>,
        circles: List<NativeClipCircle>,
        minTrimMeters: Double,
        maxTrimMeters: Double,
        seed: Long,
    ): NativeClipResult = NativeClipResult(TvRecStatus.OK, points, 1, 0.0)
}

private object StubRouteBridge : NativeRoutingBridge {
    override fun abiVersion(): Int = 1
    override fun openActor(tilesTarPath: String): Long = 1L
    override fun closeActor(actorHandle: Long) = Unit
    override fun workerStackSize(actorHandle: Long): Long = 16L * 1024L * 1024L
    override fun route(
        actorHandle: Long,
        waypoints: List<GeoCoordinate>,
        searchCutoffMeters: Double,
        stepsFactor: Double,
    ): NativeRouteResponse = NativeRouteResponse(TvRouteStatus.OK)
}

private object StubFogBridge : NativeFogPrepBridge {
    override fun abiVersion(): Int = 1
    override fun h3PinMajor(): Int = 4
    override fun create(): Long = 1L
    override fun destroy(handle: Long) = Unit
    override fun setExploredCells(handle: Long, cells: List<NativeFogCellInput>): TvFogStatus = TvFogStatus.OK
    override fun setCorridors(handle: Long, points: List<NativeFogCorridorPoint>): TvFogStatus = TvFogStatus.OK
    override fun submitViewport(handle: Long, viewport: NativeFogViewport): TvFogStatus = TvFogStatus.OK
    override fun acquireLatest(handle: Long): NativeFogGeometry = NativeFogGeometry(TvFogStatus.OK)
    override fun waitLatest(handle: Long, minGenerationId: Long, timeoutMs: Int): NativeFogGeometry = NativeFogGeometry(TvFogStatus.OK)
    override fun prepareSync(handle: Long, viewport: NativeFogViewport): NativeFogGeometry = NativeFogGeometry(TvFogStatus.OK)
    override fun releaseBuffer(handle: Long, slotIndex: Int) = Unit
}
