package com.traverse.app.ui.io

import com.traverse.adapters.location.LocationAccuracyState
import com.traverse.adapters.location.LocationAuthorizationState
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
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidDocumentGatewaysTest {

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
    fun parsesGpxAndBulkZipDocumentsAndStartsBulkImportViewModel() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-import-builder-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(404))
            val riderId = idGen.next()
            val startRes8 = HexId(0x881f1d4881fffffL)

            val gpxBytes = """
                <?xml version="1.0" encoding="UTF-8"?>
                <gpx version="1.1">
                  <trk><trkseg>
                    <trkpt lat="48.1351" lon="11.5820"><time>2026-12-07T08:00:00Z</time></trkpt>
                    <trkpt lat="48.1380" lon="11.5890"><time>2026-12-07T08:03:00Z</time></trkpt>
                  </trkseg></trk>
                </gpx>
            """.trimIndent().encodeToByteArray()

            val tcxBytes = """
                <?xml version="1.0" encoding="UTF-8"?>
                <TrainingCenterDatabase>
                  <Activities><Activity><Lap><Track>
                    <Trackpoint>
                      <Time>2026-12-07T09:00:00Z</Time>
                      <Position><LatitudeDegrees>48.1400</LatitudeDegrees><LongitudeDegrees>11.5900</LongitudeDegrees></Position>
                    </Trackpoint>
                    <Trackpoint>
                      <Time>2026-12-07T09:05:00Z</Time>
                      <Position><LatitudeDegrees>48.1450</LatitudeDegrees><LongitudeDegrees>11.5960</LongitudeDegrees></Position>
                    </Trackpoint>
                  </Track></Lap></Activity></Activities>
                </TrainingCenterDatabase>
            """.trimIndent().encodeToByteArray()

            val zipOut = ByteArrayOutputStream()
            ZipOutputStream(zipOut).use { zos ->
                zos.putNextEntry(ZipEntry("activities/morning.tcx"))
                zos.write(tcxBytes)
                zos.closeEntry()
            }

            val graph = createTestGraph(File(tempRoot, "import"), riderId, clock, idGen, dispatcher) { startRes8 }
            val candidates = AndroidActivityImportBuilder.buildCandidates(
                documents = listOf(
                    RawImportDocument("loop.gpx", gpxBytes),
                    RawImportDocument("export.zip", zipOut.toByteArray()),
                ),
                appGraph = graph,
            )
            assertEquals(2, candidates.size)

            graph.bulkImportViewModel.onIntent(BulkImportIntent.StartImport(candidates))
            advanceUntilIdle()
            assertEquals(BulkImportPhase.COMPLETED, graph.bulkImportViewModel.uiState.value.phase)
            assertEquals(2, graph.bulkImportViewModel.uiState.value.acceptedCount)
            assertEquals(2, graph.storage.getMainRidesOnly().size)
            graph.close()

            // Fail-closed when StartCellResolverPort returns null (ADR-001 §5: never fabricate placeholder H3 cells)
            val failClosedGraph = createTestGraph(File(tempRoot, "no-h3"), riderId, clock, idGen, dispatcher) { null }
            val failCandidates = AndroidActivityImportBuilder.buildCandidates(
                documents = listOf(RawImportDocument("loop.gpx", gpxBytes)),
                appGraph = failClosedGraph,
            )
            failClosedGraph.bulkImportViewModel.onIntent(BulkImportIntent.StartImport(failCandidates))
            advanceUntilIdle()
            assertEquals(0, failClosedGraph.bulkImportViewModel.uiState.value.acceptedCount)
            assertEquals(1, failClosedGraph.bulkImportViewModel.uiState.value.failedCount)
            failClosedGraph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun prepareCandidatesSafelyHandlesOversizedReadAndPreservesCancellation() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-saf-err").toFile()
        try {
            val clock = Clock { 1_760_000_000_000L }
            val idGen = UuidV7Generator(clock)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val graph = createTestGraph(File(tempRoot, "err"), idGen.next(), clock, idGen, dispatcher) { null }

            val oversized = AndroidActivityImportBuilder.prepareCandidatesSafely(
                readDocuments = {
                    throw AtlasBackupSecurityException("Selected file exceeds maximum allowed size")
                },
                appGraph = graph,
            )
            assertTrue(oversized.isFailure)
            assertTrue(oversized.exceptionOrNull() is AtlasBackupSecurityException)

            var rethrownCancellation = false
            try {
                AndroidActivityImportBuilder.prepareCandidatesSafely(
                    readDocuments = { throw CancellationException("cancelled") },
                    appGraph = graph,
                )
            } catch (_: CancellationException) {
                rethrownCancellation = true
            }
            assertTrue(rethrownCancellation)
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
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

            assertTrue(artifact.summaryText.contains("12.4 км"))
            assertTrue(artifact.summaryText.contains("+2 гекс"))
            assertTrue(artifact.summaryText.contains("112 м"))
            assertTrue(!artifact.summaryText.contains("48.145"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun zipImportRejectsHighRatioSkippedEntryBomb() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-zip-bomb").toFile()
        try {
            val clock = Clock { 1_760_000_000_000L }
            val idGen = UuidV7Generator(clock)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val graph = createTestGraph(File(tempRoot, "bomb"), idGen.next(), clock, idGen, dispatcher) { null }

            // Create a small ZIP (~68 KB) containing a 66 MiB skipped payload.bin (>64 MiB cap & >100:1 ratio)
            val zipOut = ByteArrayOutputStream()
            ZipOutputStream(zipOut).use { zos ->
                zos.setLevel(9)
                zos.putNextEntry(ZipEntry("payload.bin"))
                val zeros = ByteArray(64 * 1024)
                repeat(1_056) { zos.write(zeros) }
                zos.closeEntry()
            }
            val bombBytes = zipOut.toByteArray()
            assertTrue(bombBytes.size < 256 * 1024)

            val candidates = AndroidActivityImportBuilder.buildCandidates(
                documents = listOf(RawImportDocument("bomb.zip", bombBytes)),
                appGraph = graph,
            )
            assertEquals(1, candidates.size)
            val outcome = candidates.single().parse()
            assertTrue(outcome is ImportEntryOutcome.Failed)
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun stagedImportDeletesTempFilesAfterParseAndEnforcesSharedMultiDocumentCap() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-staged-cleanup").toFile()
        try {
            val clock = Clock { 1_760_000_000_000L }
            val idGen = UuidV7Generator(clock)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val startRes8 = HexId(0x881f1d4a89fffffL)
            val stagingRoot = File(tempRoot, "staging")
            val graph = createTestGraph(File(tempRoot, "graph"), idGen.next(), clock, idGen, dispatcher) { startRes8 }

            val gpxBytes = """
                <?xml version="1.0" encoding="UTF-8"?>
                <gpx version="1.1">
                  <trk><name>Staged Loop</name><trkseg>
                    <trkpt lat="48.1372" lon="11.5756"><time>2026-12-07T08:00:00Z</time></trkpt>
                    <trkpt lat="48.1410" lon="11.5820"><time>2026-12-07T08:05:00Z</time></trkpt>
                  </trkseg></trk>
                </gpx>
            """.trimIndent().encodeToByteArray()

            val zipOut = ByteArrayOutputStream()
            ZipOutputStream(zipOut).use { zos ->
                zos.putNextEntry(ZipEntry("activities/loop1.gpx"))
                zos.write(gpxBytes)
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("activities/loop2.gpx"))
                zos.write(gpxBytes)
                zos.closeEntry()
            }

            val candidates = AndroidActivityImportBuilder.buildCandidates(
                documents = listOf(RawImportDocument("export.zip", zipOut.toByteArray())),
                appGraph = graph,
                stagingRootDir = stagingRoot,
            )
            assertEquals(2, candidates.size)
            val stagedBefore = stagingRoot.walkTopDown().filter { it.isFile }.toList()
            assertEquals(2, stagedBefore.size)

            for (candidate in candidates) {
                val outcome = candidate.parse()
                assertTrue(outcome is ImportEntryOutcome.Parsed)
            }
            val stagedAfter = stagingRoot.walkTopDown().filter { it.isFile }.toList()
            assertEquals(0, stagedAfter.size)

            // Enforce shared total byte cap across multiple selected documents and verify zero leaked staged files
            val capFailure = AndroidActivityImportBuilder.prepareCandidatesSafely(
                readDocuments = {
                    listOf(
                        RawImportDocument("a.gpx", gpxBytes),
                        RawImportDocument("b.gpx", gpxBytes),
                    )
                },
                appGraph = graph,
                stagingRootDir = stagingRoot,
                maxSingleEntryBytes = gpxBytes.size.toLong() + 16L,
                maxTotalBytes = gpxBytes.size.toLong() + 32L,
            )
            assertTrue(capFailure.isFailure)
            assertTrue(capFailure.exceptionOrNull() is AtlasBackupSecurityException)
            assertEquals(0, stagingRoot.walkTopDown().filter { it.isFile }.toList().size)
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun saxParserRejectsXxeDoctypeAndEnforcesTrackpointCap() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-sax-hardening").toFile()
        try {
            val clock = Clock { 1_760_000_000_000L }
            val idGen = UuidV7Generator(clock)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val startRes8 = HexId(0x881f1d4a89fffffL)
            val graph = createTestGraph(File(tempRoot, "sax"), idGen.next(), clock, idGen, dispatcher) { startRes8 }

            val xxeFile = File(tempRoot, "xxe.gpx")
            xxeFile.writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE gpx [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
                <gpx version="1.1">
                  <trk><name>&xxe;</name><trkseg>
                    <trkpt lat="48.1372" lon="11.5756"><time>2026-12-07T08:00:00Z</time></trkpt>
                  </trkseg></trk>
                </gpx>
                """.trimIndent(),
                Charsets.UTF_8,
            )
            val xxeOutcome = AndroidActivityImportBuilder.parseActivityFile(
                entryPath = "xxe.gpx",
                provider = SourceProvider.FILE_IMPORT_GPX,
                stagedFile = xxeFile,
                appGraph = graph,
            )
            assertTrue(xxeOutcome is ImportEntryOutcome.Failed)

            val capFile = File(tempRoot, "three-pts.gpx")
            capFile.writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <gpx version="1.1">
                  <trk><name>Cap Test</name><trkseg>
                    <trkpt lat="48.1372" lon="11.5756"><time>2026-12-07T08:00:00Z</time></trkpt>
                    <trkpt lat="48.1390" lon="11.5780"><time>2026-12-07T08:01:00Z</time></trkpt>
                    <trkpt lat="48.1410" lon="11.5820"><time>2026-12-07T08:02:00Z</time></trkpt>
                  </trkseg></trk>
                </gpx>
                """.trimIndent(),
                Charsets.UTF_8,
            )
            val capOutcome = AndroidActivityImportBuilder.parseActivityFile(
                entryPath = "three-pts.gpx",
                provider = SourceProvider.FILE_IMPORT_GPX,
                stagedFile = capFile,
                appGraph = graph,
                maxTrackPoints = 2,
            )
            assertTrue(capOutcome is ImportEntryOutcome.Failed)
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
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
            nativeBridges = TraVerseNativeBridges(StubRecBridge, StubRouteBridge, StubFogBridge),
            clock = clock,
            idGenerator = idGen,
            parentScope = CoroutineScope(dispatcher),
            ownsScope = false,
            startCellResolver = startCellResolver,
        )
    }
}

private object StubRecBridge : NativeRecordingBridge {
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
