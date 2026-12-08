package com.traverse.app.ui.io

import com.traverse.adapters.location.LocationAccuracyState
import com.traverse.adapters.location.LocationAuthorizationState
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
import java.io.FileDescriptor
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
        } finally {
            graph.close()
            root.deleteRecursively()
        }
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
