package com.traverse.adapters.nativebridge

import com.traverse.domain.model.GeoCoordinate

class JvmJniNativeBridge private constructor() {
    val recording: NativeRecordingBridge = object : NativeRecordingBridge {
        override fun abiVersion(): Int = recAbiVersionNative()

        override fun h3PinMajor(): Int = recH3PinMajorNative()

        override fun latLngToCell(lat: Double, lon: Double, resolution: Int): Long {
            require(isValidLatLon(lat, lon) && resolution in 0..15)
            return latLngToCellNative(lat, lon, resolution)
        }

        override fun cellToLatLng(cell: Long): GeoCoordinate {
            val center = cellToLatLngNative(cell)
            return GeoCoordinate(center[0], center[1])
        }

        override fun cellToParent(cell: Long, resolution: Int): Long = cellToParentNative(cell, resolution)

        override fun gridDiskK1(cell: Long): LongArray = gridDiskK1Native(cell)

        override fun cellsToFogInputsBatch(cellIds: LongArray): NativeBatchFogCellsResolved {
            require(cellIds.size <= MAX_FOG_CELLS) {
                "Batch H3 cell count (${cellIds.size}) exceeds maximum ($MAX_FOG_CELLS)"
            }
            if (cellIds.isEmpty()) {
                return NativeBatchFogCellsResolved(status = TvRecStatus.OK)
            }
            val n = cellIds.size
            val outRes7 = LongArray(n)
            val outRes8 = LongArray(n)
            val outLats = DoubleArray(n)
            val outLons = DoubleArray(n)
            val rc = cellsToFogInputsBatchNative(
                cellIds = cellIds,
                outRes7Parents = outRes7,
                outRes8Parents = outRes8,
                outLatDeg = outLats,
                outLonDeg = outLons,
            )
            val status = TvRecStatus.fromCode(rc)
            if (status != TvRecStatus.OK) {
                return NativeBatchFogCellsResolved(status = status)
            }
            return NativeBatchFogCellsResolved(
                status = TvRecStatus.OK,
                cellIds = cellIds.copyOf(),
                res7Parents = outRes7,
                res8Parents = outRes8,
                latDeg = outLats,
                lonDeg = outLons,
            )
        }

        override fun decompressZstd(src: ByteArray, maxOutputBytes: Int): ByteArray {
            require(src.size >= 4 && maxOutputBytes in 1..(64 * 1024 * 1024))
            return zstdDecompressNative(src, maxOutputBytes)
        }

        override fun trackToCells(points: List<NativeGpsFix>, resolution: Int): LongArray =
            indexPoints(points, resolution, confirmedDescent = false, elevationProvider = null)

        override fun trackToCells(
            points: List<NativeGpsFix>,
            resolution: Int,
            elevationProvider: DemElevationProvider?,
        ): LongArray = indexPoints(points, resolution, confirmedDescent = false, elevationProvider = elevationProvider)

        override fun confirmedDescentToCells(points: List<NativeGpsFix>, resolution: Int): LongArray =
            indexPoints(points, resolution, confirmedDescent = true, elevationProvider = null)

        override fun classifySegments(
            points: List<NativeGpsFix>,
            elevationProvider: DemElevationProvider?,
        ): NativeAntiCheatResult {
            require(points.size <= MAX_TRACK_POINTS) { "Track point count out of bounds" }
            if (points.isEmpty()) {
                return NativeAntiCheatResult(status = TvRecStatus.OK)
            }
            val words = packFixWords(points)
            val elevations = sampleElevations(points, elevationProvider)
            val packed = classifySegmentsNative(words, elevations)
                ?: return NativeAntiCheatResult(status = TvRecStatus.ERR_INVALID_ARG)
            if (packed.size < 9) return NativeAntiCheatResult(status = TvRecStatus.ERR_CORRUPT_DATA)
            val status = TvRecStatus.fromCode(packed[0].toInt())
            val fixCount = packed[1].toInt().coerceAtLeast(0)
            val segCount = packed[2].toInt().coerceAtLeast(0)
            if (packed.size < 9 + fixCount + segCount * 6) {
                return NativeAntiCheatResult(status = TvRecStatus.ERR_CORRUPT_DATA)
            }
            val discarded = BooleanArray(fixCount) { idx -> packed[9 + idx] != 0.0 }
            val segOffset = 9 + fixCount
            val segments = ArrayList<NativeClassifiedSegment>(segCount)
            for (s in 0 until segCount) {
                val base = segOffset + s * 6
                segments.add(
                    NativeClassifiedSegment(
                        startIndex = packed[base].toInt(),
                        endIndex = packed[base + 1].toInt(),
                        classification = NativeSegmentClass.fromCode(packed[base + 2].toInt()),
                        avgSpeedMps = packed[base + 3],
                        demGrade = packed[base + 4],
                        distanceMeters = packed[base + 5],
                    ),
                )
            }
            return NativeAntiCheatResult(
                status = status,
                pointDiscarded = discarded,
                segments = segments,
                cleanSegmentCount = packed[3].toInt(),
                motorizedSegmentCount = packed[4].toInt(),
                interpolatedGapCount = packed[5].toInt(),
                teleportBreakCount = packed[6].toInt(),
                unverifiedNoTimestampCount = packed[7].toInt(),
                driftDiscardedCount = packed[8].toInt(),
            )
        }

        private fun indexPoints(
            points: List<NativeGpsFix>,
            resolution: Int,
            confirmedDescent: Boolean,
            elevationProvider: DemElevationProvider?,
        ): LongArray {
            require(points.size <= MAX_TRACK_POINTS && resolution in 0..15)
            val words = packFixWords(points)
            val elevations = sampleElevations(points, elevationProvider)
            return if (elevations != null) {
                trackToCellsWithElevationNative(words, resolution, confirmedDescent, elevations)
            } else {
                trackToCellsNative(words, resolution, confirmedDescent)
            }
        }

        private fun packFixWords(points: List<NativeGpsFix>): LongArray {
            val words = LongArray(points.size * FIX_WORDS)
            points.forEachIndexed { index, p ->
                val i = index * FIX_WORDS
                words[i] = p.timestampMs
                words[i + 1] = p.latDeg.toRawBits()
                words[i + 2] = p.lonDeg.toRawBits()
                words[i + 3] = p.altitudeM.toRawBits().toLong()
                words[i + 4] = p.horizontalAccuracyM.toRawBits().toLong()
                words[i + 5] = p.speedMps.toRawBits().toLong()
                words[i + 6] = p.segmentIndex.toLong()
                words[i + 7] = p.flags.toLong()
            }
            return words
        }

        private fun sampleElevations(
            points: List<NativeGpsFix>,
            elevationProvider: DemElevationProvider?,
        ): DoubleArray? {
            if (elevationProvider == null || points.isEmpty()) return null
            var anyFinite = false
            val elevations = DoubleArray(points.size) { idx ->
                val p = points[idx]
                val value = if (isValidLatLon(p.latDeg, p.lonDeg)) {
                    elevationProvider.elevationMeters(p.latDeg, p.lonDeg)
                } else {
                    null
                }
                if (value != null && value.isFinite()) {
                    anyFinite = true
                    value
                } else {
                    Double.NaN
                }
            }
            return if (anyFinite) elevations else null
        }

        override fun parseImportTrackFd(fd: Int, format: NativeImportFormat): NativeParsedTrack {
            require(fd >= 0)
            return decodeTracks(parseImportTrackFdNative(fd, format.code)).single()
        }

        override fun streamImportZipFd(fd: Int): NativeZipImportResult {
            require(fd >= 0)
            return NativeZipImportResult(decodeTracks(streamImportArchiveFdNative(fd)))
        }

        override fun openWal(path: String): Long {
            require(path.isNotBlank() && path.length <= MAX_PATH_CHARS) { "WAL path out of bounds" }
            return walOpenNative(path)
        }

        override fun appendFix(walHandle: Long, fix: NativeGpsFix): TvRecStatus {
            if (walHandle <= 0L || fix.timestampMs < 0L || fix.segmentIndex < 0) return TvRecStatus.ERR_INVALID_ARG
            if (!isValidLatLon(fix.latDeg, fix.lonDeg)) return TvRecStatus.ERR_INVALID_ARG
            if (fix.horizontalAccuracyM.isFinite() && fix.horizontalAccuracyM < 0f) return TvRecStatus.ERR_INVALID_ARG
            if (fix.speedMps.isFinite() && fix.speedMps < 0f) return TvRecStatus.ERR_INVALID_ARG
            return TvRecStatus.fromCode(
                walAppendFixNative(
                    handle = walHandle,
                    timestampMs = fix.timestampMs,
                    latDeg = fix.latDeg,
                    lonDeg = fix.lonDeg,
                    altitudeM = fix.altitudeM,
                    accuracyM = fix.horizontalAccuracyM,
                    speedMps = fix.speedMps,
                    segmentIndex = fix.segmentIndex,
                    flags = fix.flags,
                ),
            )
        }

        override fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery {
            require(path.isNotBlank() && path.length <= MAX_PATH_CHARS) { "WAL path out of bounds" }
            require(gapBreakMs >= 0L) { "gapBreakMs must be non-negative" }
            val packed = walRecoverNative(path, gapBreakMs)
                ?: return NativeWalRecovery(status = TvRecStatus.ERR_IO)
            if (packed.size < 5) return NativeWalRecovery(status = TvRecStatus.ERR_CORRUPT_DATA)
            val status = TvRecStatus.fromCode(packed[0].toInt())
            val formatVersion = packed[1].toInt()
            val segmentCount = packed[2].toInt()
            val gapBreaks = packed[3].toInt()
            val fixCount = packed[4].toInt().coerceAtLeast(0)
            if (packed.size < 5 + fixCount * 7) return NativeWalRecovery(status = TvRecStatus.ERR_CORRUPT_DATA)
            val fixes = ArrayList<NativeGpsFix>(fixCount)
            for (i in 0 until fixCount) {
                val base = 5 + i * 7
                fixes.add(
                    NativeGpsFix(
                        timestampMs = packed[base].toLong(),
                        latDeg = packed[base + 1],
                        lonDeg = packed[base + 2],
                        altitudeM = packed[base + 3].toFloat(),
                        horizontalAccuracyM = packed[base + 4].toFloat(),
                        speedMps = packed[base + 5].toFloat(),
                        segmentIndex = packed[base + 6].toInt(),
                    ),
                )
            }
            return NativeWalRecovery(
                status = status,
                fixes = fixes,
                formatVersion = formatVersion,
                segmentCount = segmentCount,
                gapBreakCount = gapBreaks,
            )
        }

        override fun closeWal(walHandle: Long): TvRecStatus =
            if (walHandle <= 0L) TvRecStatus.ERR_INVALID_ARG else TvRecStatus.fromCode(walCloseNative(walHandle))

        override fun clipCircles(
            points: List<NativeGpsFix>,
            circles: List<NativeClipCircle>,
            minTrimMeters: Double,
            maxTrimMeters: Double,
            seed: Long,
        ): NativeClipResult {
            require(points.isNotEmpty() && points.size <= MAX_TRACK_POINTS) { "Track point count out of bounds" }
            require(circles.isNotEmpty() && circles.size <= MAX_CIRCLES) { "Circle count out of bounds" }
            require(minTrimMeters.isFinite() && maxTrimMeters.isFinite() && minTrimMeters >= 0.0 && maxTrimMeters >= minTrimMeters) {
                "Invalid trim bounds"
            }

            val timestamps = LongArray(points.size)
            val coords = DoubleArray(points.size * 2)
            val meta = FloatArray(points.size * 3)
            val segments = IntArray(points.size)
            for (i in points.indices) {
                val p = points[i]
                require(p.timestampMs >= 0L && isValidLatLon(p.latDeg, p.lonDeg) && p.segmentIndex >= 0) {
                    "Invalid GPS fix at index $i"
                }
                timestamps[i] = p.timestampMs
                coords[i * 2] = p.latDeg
                coords[i * 2 + 1] = p.lonDeg
                meta[i * 3] = p.altitudeM
                meta[i * 3 + 1] = p.horizontalAccuracyM
                meta[i * 3 + 2] = p.speedMps
                segments[i] = p.segmentIndex
            }

            val circleData = DoubleArray(circles.size * 3)
            for (c in circles.indices) {
                val circle = circles[c]
                require(isValidLatLon(circle.centerLatDeg, circle.centerLonDeg) && circle.radiusMeters.isFinite() && circle.radiusMeters > 0.0) {
                    "Invalid circle at index $c"
                }
                circleData[c * 3] = circle.centerLatDeg
                circleData[c * 3 + 1] = circle.centerLonDeg
                circleData[c * 3 + 2] = circle.radiusMeters
            }

            val packed = clipCirclesNative(timestamps, coords, meta, segments, circleData, minTrimMeters, maxTrimMeters, seed)
                ?: return NativeClipResult(status = TvRecStatus.ERR_INVALID_ARG)
            if (packed.size < 4) return NativeClipResult(status = TvRecStatus.ERR_CORRUPT_DATA)
            val status = TvRecStatus.fromCode(packed[0].toInt())
            val appliedTrim = packed[1]
            val segCount = packed[2].toInt()
            val outCount = packed[3].toInt().coerceAtLeast(0)
            if (packed.size < 4 + outCount * 7) return NativeClipResult(status = TvRecStatus.ERR_CORRUPT_DATA)
            val outPoints = ArrayList<NativeGpsFix>(outCount)
            for (i in 0 until outCount) {
                val base = 4 + i * 7
                outPoints.add(
                    NativeGpsFix(
                        timestampMs = packed[base].toLong(),
                        latDeg = packed[base + 1],
                        lonDeg = packed[base + 2],
                        altitudeM = packed[base + 3].toFloat(),
                        horizontalAccuracyM = packed[base + 4].toFloat(),
                        speedMps = packed[base + 5].toFloat(),
                        segmentIndex = packed[base + 6].toInt(),
                    ),
                )
            }
            return NativeClipResult(
                status = status,
                points = outPoints,
                segmentCount = segCount,
                appliedTrimMeters = appliedTrim,
            )
        }
    }

    val routing: NativeRoutingBridge = object : NativeRoutingBridge {
        override fun abiVersion(): Int = routeAbiVersionNative()

        override fun openActor(tilesTarPath: String): Long {
            require(tilesTarPath.isNotBlank() && tilesTarPath.length <= MAX_PATH_CHARS) { "tiles.tar path out of bounds" }
            return routeOpenActorNative(tilesTarPath)
        }

        override fun closeActor(actorHandle: Long) {
            if (actorHandle > 0L) routeCloseActorNative(actorHandle)
        }

        override fun workerStackSize(actorHandle: Long): Long =
            if (actorHandle > 0L) routeWorkerStackSizeNative(actorHandle) else 0L

        override fun route(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            searchCutoffMeters: Double,
            stepsFactor: Double,
        ): NativeRouteResponse = route(
            actorHandle = actorHandle,
            waypoints = waypoints,
            searchCutoffMeters = searchCutoffMeters,
            stepsFactor = stepsFactor,
            costing = TvRouteCosting.BICYCLE,
        )

        override fun route(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            searchCutoffMeters: Double,
            stepsFactor: Double,
            costing: TvRouteCosting,
        ): NativeRouteResponse {
            if (actorHandle <= 0L || waypoints.size < 2 || waypoints.size > MAX_WAYPOINTS) {
                return NativeRouteResponse(status = TvRouteStatus.ERR_INVALID_ARG)
            }
            val flatWaypoints = DoubleArray(waypoints.size * 2)
            for (i in waypoints.indices) {
                flatWaypoints[i * 2] = waypoints[i].latDeg
                flatWaypoints[i * 2 + 1] = waypoints[i].lonDeg
            }
            val outMetrics = DoubleArray(5)
            val polyline = routeComputeWithCostingNative(
                actorHandle,
                flatWaypoints,
                searchCutoffMeters,
                stepsFactor,
                costing.code,
                outMetrics,
            )
            return NativeRouteResponse(
                status = TvRouteStatus.fromCode(outMetrics[0].toInt()),
                distanceMeters = outMetrics[1],
                durationSeconds = outMetrics[2],
                maxSnapDistanceMeters = outMetrics[3],
                tilesTraversed = outMetrics[4].toInt(),
                polyline6 = polyline.orEmpty(),
            )
        }

        override fun routeV2(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            options: NativeRouteOptionsV2,
        ): NativeRouteCandidatesResponse {
            if (actorHandle <= 0L || waypoints.size < 2 || waypoints.size > MAX_WAYPOINTS) {
                return NativeRouteCandidatesResponse(status = TvRouteStatus.ERR_INVALID_ARG)
            }
            val flatWaypoints = DoubleArray(waypoints.size * 2)
            for (i in waypoints.indices) {
                val wp = waypoints[i]
                if (!isValidLatLon(wp.latDeg, wp.lonDeg)) {
                    return NativeRouteCandidatesResponse(status = TvRouteStatus.ERR_INVALID_ARG)
                }
                flatWaypoints[i * 2] = wp.latDeg
                flatWaypoints[i * 2 + 1] = wp.lonDeg
            }
            val outMetrics = DoubleArray(ROUTE_V2_METRICS_LENGTH)
            val polylines = routeComputeWithOptionsV2Native(
                handle = actorHandle,
                waypointLatLons = flatWaypoints,
                searchCutoffM = options.searchCutoffMeters,
                stepsFactor = options.stepsFactor,
                costingCode = options.costing.code,
                roadPrefCode = options.roadPreference.code,
                optModeCode = options.optimizationMode.code,
                maxAlternates = options.maxAlternates,
                outMetrics = outMetrics,
            )
            val status = TvRouteStatus.fromCode(outMetrics[0].toInt())
            if (status != TvRouteStatus.OK || polylines == null || polylines.isEmpty()) {
                return NativeRouteCandidatesResponse(status = status)
            }
            val primary = NativeRouteResponse(
                status = status,
                distanceMeters = outMetrics[2],
                durationSeconds = outMetrics[3],
                maxSnapDistanceMeters = outMetrics[4],
                tilesTraversed = outMetrics[5].toInt(),
                polyline6 = polylines[0],
            )
            val altCount = outMetrics[1].toInt()
                .coerceIn(0, NativeRouteOptionsV2.MAX_ALTERNATES)
                .coerceAtMost((polylines.size - 1).coerceAtLeast(0))
            val alternates = ArrayList<NativeRouteResponse>(altCount)
            for (i in 0 until altCount) {
                val base = 2 + (i + 1) * 4
                val poly = polylines[i + 1]
                if (poly.isNotBlank()) {
                    alternates.add(
                        NativeRouteResponse(
                            status = TvRouteStatus.OK,
                            distanceMeters = outMetrics[base],
                            durationSeconds = outMetrics[base + 1],
                            maxSnapDistanceMeters = outMetrics[base + 2],
                            tilesTraversed = outMetrics[base + 3].toInt(),
                            polyline6 = poly,
                        ),
                    )
                }
            }
            return NativeRouteCandidatesResponse(
                status = TvRouteStatus.OK,
                primary = primary,
                alternates = alternates,
            )
        }

        override fun validateIndexed(actorHandle: Long, archive: BicycleArchive, verifyContents: Boolean): Boolean =
            try {
                routeValidateIndexedV1Native(actorHandle, archive.path, archive.epoch, verifyContents)
            } catch (_: UnsatisfiedLinkError) {
                false
            }

        override fun routeIndexed(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            options: NativeRouteOptionsV3,
            archive: BicycleArchive,
        ): CheckedRouteResponse? = checked(actorHandle, waypoints, options, archive)

        override fun routeChecked(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            options: NativeRouteOptionsV3,
        ): CheckedRouteResponse? = checked(actorHandle, waypoints, options, null)

        private fun checked(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            options: NativeRouteOptionsV3,
            archive: BicycleArchive?,
        ): CheckedRouteResponse? {
            val metrics = DoubleArray(10)
            val response = try {
                computeManeuvers(actorHandle, waypoints, options, metrics, archive)
            } catch (_: UnsatisfiedLinkError) {
                return super<NativeRoutingBridge>.routeChecked(actorHandle, waypoints, options)
            }
            return CheckedRouteResponse(
                response,
                com.traverse.domain.quest.BicycleEvidence.fromNative(
                    metrics[6].toInt(), metrics[7].toInt(), metrics[8].toInt(), metrics[9].toInt(),
                ),
            )
        }

        override fun routeV3(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            options: NativeRouteOptionsV3,
        ): NativeRouteResponse? = computeManeuvers(actorHandle, waypoints, options, DoubleArray(ROUTE_V3_METRICS_LENGTH))

        private fun computeManeuvers(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            options: NativeRouteOptionsV3,
            outMetrics: DoubleArray,
            archive: BicycleArchive? = null,
        ): NativeRouteResponse {
            if (actorHandle <= 0L || waypoints.size < 2 || waypoints.size > MAX_WAYPOINTS) {
                return NativeRouteResponse(status = TvRouteStatus.ERR_INVALID_ARG)
            }
            val flatWaypoints = DoubleArray(waypoints.size * 2)
            for (i in waypoints.indices) {
                val wp = waypoints[i]
                if (!isValidLatLon(wp.latDeg, wp.lonDeg)) {
                    return NativeRouteResponse(status = TvRouteStatus.ERR_INVALID_ARG)
                }
                flatWaypoints[i * 2] = wp.latDeg
                flatWaypoints[i * 2 + 1] = wp.lonDeg
            }
            val packed = if (outMetrics.size == ROUTE_V3_METRICS_LENGTH) routeComputeWithOptionsV3Native(
                handle = actorHandle,
                waypointLatLons = flatWaypoints,
                searchCutoffM = options.base.searchCutoffMeters,
                stepsFactor = options.base.stepsFactor,
                costingCode = options.base.costing.code,
                roadPrefCode = options.base.roadPreference.code,
                optModeCode = options.base.optimizationMode.code,
                languageCode = options.language.code,
                outMetrics = outMetrics,
            )
            else if (archive != null) routeComputeIndexedV1Native(
                actorHandle, flatWaypoints, options.base.searchCutoffMeters, options.base.stepsFactor,
                options.base.costing.code, options.base.roadPreference.code, options.base.optimizationMode.code,
                options.language.code, outMetrics, archive.path, archive.epoch,
            )
            else routeComputeCheckedV1Native(
                actorHandle, flatWaypoints, options.base.searchCutoffMeters, options.base.stepsFactor,
                options.base.costing.code, options.base.roadPreference.code, options.base.optimizationMode.code,
                options.language.code, outMetrics,
            )
            val status = TvRouteStatus.fromCode(outMetrics[0].toInt())
            if (status != TvRouteStatus.OK || packed == null) {
                return NativeRouteResponse(status = status)
            }
            val decoded = decodeRouteV3Payload(packed)
                ?: return NativeRouteResponse(status = TvRouteStatus.ERR_INTERNAL)
            return NativeRouteResponse(
                status = TvRouteStatus.OK,
                distanceMeters = outMetrics[1],
                durationSeconds = outMetrics[2],
                maxSnapDistanceMeters = outMetrics[3],
                tilesTraversed = outMetrics[4].toInt(),
                polyline6 = decoded.first,
                maneuvers = decoded.second,
            )
        }
    }

    val gazetteer: NativeGazetteerBridge = object : NativeGazetteerBridge {
        override fun buildFromPmtiles(
            pmtilesPath: String,
            outputBinPath: String,
        ): NativeGazetteerBuildOutcome {
            if (pmtilesPath.isBlank() || pmtilesPath.length > MAX_PATH_CHARS ||
                outputBinPath.isBlank() || outputBinPath.length > MAX_PATH_CHARS
            ) {
                return NativeGazetteerBuildOutcome(status = TvGazetteerStatus.ERR_INVALID_ARG)
            }
            val outStats = IntArray(3)
            val rc = gazetteerBuildFromPmtilesNative(
                pmtilesPath = pmtilesPath,
                outputBinPath = outputBinPath,
                outStats = outStats,
            )
            val status = TvGazetteerStatus.fromCode(rc)
            return NativeGazetteerBuildOutcome(
                status = status,
                stats = GazetteerBuildStats(
                    tilesScanned = outStats[0].coerceAtLeast(0),
                    entriesWritten = outStats[1].coerceAtLeast(0),
                    elapsedMs = outStats[2].toLong().coerceAtLeast(0L),
                ),
            )
        }
    }

    val fogPrep: NativeFogPrepBridge = object : NativeFogPrepBridge {
        override fun abiVersion(): Int = fogAbiVersionNative()

        override fun h3PinMajor(): Int = fogH3PinMajorNative()

        override fun create(): Long = fogCreateNative()

        override fun destroy(handle: Long) {
            if (handle > 0L) fogDestroyNative(handle)
        }

        override fun setExploredCells(handle: Long, cells: List<NativeFogCellInput>): TvFogStatus {
            if (handle <= 0L || cells.size > MAX_FOG_CELLS) return TvFogStatus.ERR_INVALID_ARG
            val ids = LongArray(cells.size)
            val parents = LongArray(cells.size)
            val coords = DoubleArray(cells.size * 2)
            val radii = FloatArray(cells.size)
            for (i in cells.indices) {
                val cell = cells[i]
                if (!isValidLatLon(cell.centerLat, cell.centerLon) || !cell.radiusMeters.isFinite() || cell.radiusMeters <= 0f) {
                    return TvFogStatus.ERR_INVALID_ARG
                }
                ids[i] = cell.cellId
                parents[i] = cell.parentBucketId
                coords[i * 2] = cell.centerLat
                coords[i * 2 + 1] = cell.centerLon
                radii[i] = cell.radiusMeters
            }
            return TvFogStatus.fromCode(fogSetExploredCellsNative(handle, ids, parents, coords, radii))
        }

        override fun setCorridors(handle: Long, points: List<NativeFogCorridorPoint>): TvFogStatus {
            if (handle <= 0L || points.size > MAX_TRACK_POINTS) return TvFogStatus.ERR_INVALID_ARG
            val coords = DoubleArray(points.size * 2)
            val radii = FloatArray(points.size)
            val breaks = IntArray(points.size)
            for (i in points.indices) {
                val pt = points[i]
                if (!isValidLatLon(pt.lat, pt.lon) || !pt.radiusMeters.isFinite() || pt.radiusMeters <= 0f) {
                    return TvFogStatus.ERR_INVALID_ARG
                }
                coords[i * 2] = pt.lat
                coords[i * 2 + 1] = pt.lon
                radii[i] = pt.radiusMeters
                breaks[i] = if (pt.segmentBreak) 1 else 0
            }
            return TvFogStatus.fromCode(fogSetCorridorsNative(handle, coords, radii, breaks))
        }

        override fun submitViewport(handle: Long, viewport: NativeFogViewport): TvFogStatus {
            if (handle <= 0L || viewport.generationId <= 0L) return TvFogStatus.ERR_INVALID_ARG
            return TvFogStatus.fromCode(
                fogSubmitViewportNative(
                    handle = handle,
                    minLat = viewport.minLat,
                    maxLat = viewport.maxLat,
                    minLon = viewport.minLon,
                    maxLon = viewport.maxLon,
                    zoom = viewport.zoom,
                    pitchDeg = viewport.pitchDeg,
                    padRatio = viewport.padRatio,
                    generationId = viewport.generationId,
                ),
            )
        }

        override fun acquireLatest(handle: Long): NativeFogGeometry =
            unpackFogGeometry(handle, minGenerationId = 0L, timeoutMs = 0)

        override fun waitLatest(handle: Long, minGenerationId: Long, timeoutMs: Int): NativeFogGeometry =
            if (minGenerationId <= 0L || timeoutMs < 0) {
                NativeFogGeometry(status = TvFogStatus.ERR_INVALID_ARG)
            } else {
                unpackFogGeometry(handle, minGenerationId = minGenerationId, timeoutMs = timeoutMs)
            }

        override fun prepareSync(handle: Long, viewport: NativeFogViewport): NativeFogGeometry {
            if (handle <= 0L || viewport.generationId <= 0L) {
                return NativeFogGeometry(status = TvFogStatus.ERR_INVALID_ARG)
            }
            val outMeta = LongArray(9)
            val outAnchors = DoubleArray(3)
            val packedVerts = fogPrepareSyncNative(
                handle = handle,
                minLat = viewport.minLat,
                maxLat = viewport.maxLat,
                minLon = viewport.minLon,
                maxLon = viewport.maxLon,
                zoom = viewport.zoom,
                pitchDeg = viewport.pitchDeg,
                padRatio = viewport.padRatio,
                generationId = viewport.generationId,
                outMeta = outMeta,
                outAnchors = outAnchors,
            )
            return decodeFogResult(outMeta, outAnchors, packedVerts)
        }

        override fun releaseBuffer(handle: Long, slotIndex: Int) {
            // INVARIANT: JNI copies POD vertices and releases the native slot before returning to JVM.
        }

        override fun buildCloudTileRgba(sizePot: Int, seed: Int, presetOrdinal: Int): ByteArray? {
            if (!isValidCloudTileSize(sizePot) || presetOrdinal !in 0..TvFogCloudPreset.STIPPLE_SUNLIGHT.code) {
                return null
            }
            return try {
                fogBuildCloudTileRgbaNative(sizePot, seed, presetOrdinal)
            } catch (_: UnsatisfiedLinkError) {
                null
            }
        }

        override fun buildCloudTileRgbaV2(
            sizePx: Int,
            seed: Int,
            presetOrdinal: Int,
            tuning: NativeCloudTuning,
        ): ByteArray? {
            if (!isValidCloudTileSize(sizePx) ||
                presetOrdinal !in 0..TvFogCloudPreset.GROUND_SHADOW_SUNLIGHT.code ||
                tuning.parallaxLayers !in 0..3
            ) {
                return null
            }
            val packed = tuning.toPackedFloatArray()
            if (packed.size != NativeCloudTuning.FLOAT_PARAM_COUNT || packed.any { !it.isFinite() }) {
                return null
            }
            return try {
                fogBuildCloudTileRgbaV2Native(sizePx, seed, presetOrdinal, tuning.parallaxLayers, packed)
            } catch (_: UnsatisfiedLinkError) {
                null
            }
        }

        override fun buildStippleTileRgba(sizePot: Int, seed: Int, presetOrdinal: Int): ByteArray? {
            if (!isValidTileSizePot(sizePot) || presetOrdinal !in 0..3) {
                return null
            }
            return try {
                fogBuildStippleTileRgbaNative(sizePot, seed, presetOrdinal)
            } catch (_: UnsatisfiedLinkError) {
                null
            }
        }

        override fun buildDemReliefV2(
            sampleLatLons: DoubleArray,
            sampleElevationsMeters: ShortArray,
            options: NativeDemReliefV2Options,
        ): NativeDemReliefV2Result? {
            val count = sampleElevationsMeters.size
            if (count > MAX_DEM_SAMPLES || sampleLatLons.size != count * 2) return null
            if (!isValidLatLon(options.minLat, options.minLon) ||
                !isValidLatLon(options.maxLat, options.maxLon) ||
                options.minLat >= options.maxLat ||
                options.minLon >= options.maxLon ||
                options.maxDimensionPx !in 64..1536 ||
                options.minorStepMeters <= 0 ||
                options.majorStepMeters <= 0 ||
                options.terraceBandCount < 0 ||
                options.terraceMaxDimPx < 0 ||
                !options.terraceStepHeightMeters.isFinite() ||
                !options.minElevationStepMeters.isFinite()
            ) {
                return null
            }
            val bboxParams = doubleArrayOf(options.minLat, options.maxLat, options.minLon, options.maxLon)
            val intOptions = intArrayOf(
                options.maxDimensionPx,
                options.minorStepMeters,
                options.majorStepMeters,
                options.palette.code,
                options.terraceBandCount,
                options.terraceMaxDimPx,
            )
            val floatOptions = floatArrayOf(
                options.terraceStepHeightMeters,
                options.minElevationStepMeters,
            )
            val outMeta = IntArray(4)
            val payload = try {
                fogBuildDemReliefV2Native(
                    sampleLatLons = sampleLatLons,
                    sampleElevations = sampleElevationsMeters,
                    bboxParams = bboxParams,
                    intOptions = intOptions,
                    floatOptions = floatOptions,
                    outMeta = outMeta,
                )
            } catch (_: UnsatisfiedLinkError) {
                return null
            }
            val status = TvFogStatus.fromCode(outMeta[0])
            if (status != TvFogStatus.OK || payload == null) {
                return NativeDemReliefV2Result(status = status)
            }
            val decoded = decodeDemReliefV2Payload(payload)
                ?: return NativeDemReliefV2Result(status = TvFogStatus.ERR_INVALID_ARG)
            val width = outMeta[1].coerceAtLeast(0)
            val height = outMeta[2].coerceAtLeast(0)
            if (decoded.rgba.size != width * height * 4) {
                return NativeDemReliefV2Result(status = TvFogStatus.ERR_INVALID_ARG)
            }
            return NativeDemReliefV2Result(
                status = TvFogStatus.OK,
                width = width,
                height = height,
                rgbaPixels = decoded.rgba,
                contoursGeoJson = decoded.contoursGeoJson,
                terracesGeoJson = decoded.terracesGeoJson,
                terraceBandCount = outMeta[3].coerceAtLeast(0),
                minLat = options.minLat,
                maxLat = options.maxLat,
                minLon = options.minLon,
                maxLon = options.maxLon,
            )
        }

        private fun unpackFogGeometry(
            handle: Long,
            minGenerationId: Long,
            timeoutMs: Int,
        ): NativeFogGeometry {
            if (handle <= 0L) return NativeFogGeometry(status = TvFogStatus.ERR_INVALID_ARG)
            val outMeta = LongArray(9)
            val outAnchors = DoubleArray(3)
            val packedVerts = fogAcquireLatestNative(handle, minGenerationId, timeoutMs, outMeta, outAnchors)
            return decodeFogResult(outMeta, outAnchors, packedVerts)
        }

        private fun decodeFogResult(
            outMeta: LongArray,
            outAnchors: DoubleArray,
            packedVerts: FloatArray?,
        ): NativeFogGeometry {
            val status = TvFogStatus.fromCode(outMeta[0].toInt())
            if (status != TvFogStatus.OK || packedVerts == null) {
                return NativeFogGeometry(status = status)
            }
            val cellCount = outMeta[2].toInt().coerceAtLeast(0)
            val capCount = outMeta[3].toInt().coerceAtLeast(0)
            val cellFloatCount = (cellCount * 3).coerceAtMost(packedVerts.size)
            val capFloatCount = (capCount * 5).coerceAtMost((packedVerts.size - cellFloatCount).coerceAtLeast(0))
            return NativeFogGeometry(
                status = TvFogStatus.OK,
                generationId = outMeta[1],
                anchorMercatorX = outAnchors[0],
                anchorMercatorY = outAnchors[1],
                zoom = outAnchors[2],
                cellVerticesXyr = packedVerts.copyOfRange(0, cellFloatCount),
                capsuleVertices = packedVerts.copyOfRange(cellFloatCount, cellFloatCount + capFloatCount),
                culledCellCount = cellCount,
                culledCapsuleCount = capCount,
                lodMode = TvFogLodMode.fromCode(outMeta[4].toInt()),
                dirty = outMeta[5] != 0L,
                slotIndex = -1,
                staleDiscardedCount = outMeta[6].toInt(),
                dataVersion = outMeta[7],
                prepTimeUs = outMeta[8],
            )
        }
    }

    val fogUnion: NativeFogUnionBridge = object : NativeFogUnionBridge {
        override fun create(defaultStyle: TvFogUnionStyle): Long =
            fogUnionCreateNative(defaultStyle.code)

        override fun destroy(handle: Long) {
            if (handle > 0L) {
                fogUnionDestroyNative(handle)
            }
        }

        override fun setStyle(handle: Long, style: TvFogUnionStyle): TvFogStatus {
            if (handle <= 0L) return TvFogStatus.ERR_INVALID_ARG
            return TvFogStatus.fromCode(fogUnionSetStyleNative(handle, style.code))
        }

        override fun setMaxFacets(handle: Long, maxFacets: Int): TvFogStatus {
            if (handle <= 0L || maxFacets !in 0..NativeFogUnionEngine.MAX_FACETS_CAP) {
                return TvFogStatus.ERR_INVALID_ARG
            }
            return TvFogStatus.fromCode(fogUnionSetMaxFacetsNative(handle, maxFacets))
        }

        override fun setExactH3Cells(handle: Long, cellIds: LongArray): TvFogStatus {
            fogInvalidateInputNative(handle, FOG_INPUT_EXACT)
            if (handle <= 0L || cellIds.size > MAX_FOG_CELLS) return TvFogStatus.ERR_INVALID_ARG
            return TvFogStatus.fromCode(fogUnionSetH3CellsNative(handle, cellIds))
        }

        override fun setCells(
            handle: Long,
            cellIds: LongArray,
            res7Parents: LongArray,
            res8Parents: LongArray,
            latDeg: DoubleArray,
            lonDeg: DoubleArray,
        ): TvFogStatus {
            fogInvalidateInputNative(handle, FOG_INPUT_CELLS)
            val n = cellIds.size
            if (handle <= 0L ||
                n > MAX_FOG_CELLS ||
                res7Parents.size != n ||
                res8Parents.size != n ||
                latDeg.size != n ||
                lonDeg.size != n
            ) {
                return TvFogStatus.ERR_INVALID_ARG
            }
            for (i in 0 until n) {
                if (!isValidLatLon(latDeg[i], lonDeg[i])) {
                    return TvFogStatus.ERR_INVALID_ARG
                }
            }
            return TvFogStatus.fromCode(
                fogUnionSetCellsNative(
                    handle = handle,
                    cellIds = cellIds,
                    res7Parents = res7Parents,
                    res8Parents = res8Parents,
                    latDeg = latDeg,
                    lonDeg = lonDeg,
                ),
            )
        }

        override fun setPrivacyCircles(
            handle: Long,
            effectiveLatDeg: DoubleArray,
            effectiveLonDeg: DoubleArray,
            effectiveRadiusMeters: DoubleArray,
        ): TvFogStatus {
            fogInvalidateInputNative(handle, FOG_INPUT_MASK)
            val n = effectiveLatDeg.size
            if (handle <= 0L ||
                n > MAX_CIRCLES ||
                effectiveLonDeg.size != n ||
                effectiveRadiusMeters.size != n
            ) {
                return TvFogStatus.ERR_INVALID_ARG
            }
            val packed = DoubleArray(n * 3)
            for (i in 0 until n) {
                val lat = effectiveLatDeg[i]
                val lon = effectiveLonDeg[i]
                val radius = effectiveRadiusMeters[i]
                if (!isValidLatLon(lat, lon) || !radius.isFinite() || radius <= 0.0) {
                    return TvFogStatus.ERR_INVALID_ARG
                }
                packed[i * 3] = lat
                packed[i * 3 + 1] = lon
                packed[i * 3 + 2] = radius
            }
            return TvFogStatus.fromCode(fogUnionSetPrivacyCirclesNative(handle, packed))
        }

        override fun build(
            handle: Long,
            query: NativeFogUnionQuery,
        ): NativeFogUnionResult {
            if (handle <= 0L ||
                !isValidLatLon(query.minLat, query.minLon) ||
                !isValidLatLon(query.maxLat, query.maxLon) ||
                query.minLat > query.maxLat ||
                !query.zoom.isFinite() ||
                query.zoom !in 0.0..24.0
            ) {
                return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            }
            val outMeta = LongArray(FOG_UNION_META_LENGTH)
            val payload = fogUnionBuildNative(
                handle = handle,
                minLat = query.minLat,
                maxLat = query.maxLat,
                minLon = query.minLon,
                maxLon = query.maxLon,
                zoom = query.zoom,
                lodOverride = query.lodOverride.code,
                includeRings = query.includeRings,
                outMeta = outMeta,
            )
            return decodeFogUnionPayload(outMeta, payload)
        }

        override fun buildExactPolygons(
            handle: Long,
            vertexLatsDeg: DoubleArray,
            vertexLonsDeg: DoubleArray,
            cellVertexOffsets: IntArray,
            cellCount: Int,
            viewport: NativeFogUnionViewportBBox?,
            includeRings: Boolean,
        ): NativeFogUnionResult {
            fogInvalidateInputNative(handle, FOG_INPUT_EXACT)
            fun invalid() = NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            if (handle <= 0L ||
                cellCount < 0 ||
                cellCount > MAX_FOG_CELLS ||
                vertexLatsDeg.size != vertexLonsDeg.size ||
                vertexLatsDeg.size > MAX_FOG_CELLS * 16
            ) {
                return invalid()
            }
            val normalizedOffsets: IntArray
            if (cellCount == 0) {
                if (vertexLatsDeg.isNotEmpty() || cellVertexOffsets.size > 1 || (cellVertexOffsets.isNotEmpty() && cellVertexOffsets[0] != 0)) {
                    return invalid()
                }
                normalizedOffsets = if (cellVertexOffsets.isEmpty()) intArrayOf(0) else cellVertexOffsets
            } else {
                if (cellVertexOffsets.size != cellCount + 1 || cellVertexOffsets[0] != 0 || cellVertexOffsets.last() != vertexLatsDeg.size) {
                    return invalid()
                }
                normalizedOffsets = cellVertexOffsets
            }
            val totalVerts = vertexLatsDeg.size
            for (c in 0 until cellCount) {
                val off0 = normalizedOffsets[c]
                val off1 = normalizedOffsets[c + 1]
                if (off0 < 0 || off1 < off0 || off1 > totalVerts || (off1 - off0) !in 3..16) {
                    return invalid()
                }
                for (v in off0 until off1) {
                    val la = vertexLatsDeg[v]
                    val lo = vertexLonsDeg[v]
                    if (!la.isFinite() || la !in -90.0..90.0 || !lo.isFinite() || lo !in -360.0..360.0) {
                        return invalid()
                    }
                }
            }
            val vpArray = if (viewport != null) {
                if (!isValidLatLon(viewport.minLat, viewport.minLon) ||
                    !isValidLatLon(viewport.maxLat, viewport.maxLon) ||
                    viewport.minLat > viewport.maxLat
                ) {
                    return invalid()
                }
                doubleArrayOf(viewport.minLat, viewport.maxLat, viewport.minLon, viewport.maxLon)
            } else {
                null
            }
            val outMeta = LongArray(FOG_UNION_META_LENGTH)
            val payload = fogUnionBuildExactPolygonsNative(
                handle = handle,
                vertexLatsDeg = vertexLatsDeg,
                vertexLonsDeg = vertexLonsDeg,
                cellVertexOffsets = normalizedOffsets,
                cellCount = cellCount,
                viewportOpt = vpArray,
                includeRings = includeRings,
                outMeta = outMeta,
            )
            return decodeFogUnionPayload(outMeta, payload).also {
                if (it.status != TvFogStatus.OK) fogInvalidateInputNative(handle, FOG_INPUT_EXACT)
            }
        }

        override fun fogUnionBuildAmphitheater(
            handle: Long,
            minLat: Double,
            maxLat: Double,
            minLon: Double,
            maxLon: Double,
            zoom: Double,
            lodOverride: TvFogUnionLod,
            insetMacroM: Double,
            insetUpperM: Double,
        ): NativeAmphitheaterGeoJsonPayload {
            if (handle <= 0L ||
                !isValidLatLon(minLat, minLon) ||
                !isValidLatLon(maxLat, maxLon) ||
                minLat > maxLat ||
                !zoom.isFinite() ||
                zoom !in 0.0..24.0 ||
                !insetMacroM.isFinite() ||
                !insetUpperM.isFinite() ||
                insetMacroM < 0.0 ||
                insetUpperM < insetMacroM ||
                insetUpperM > NativeFogUnionEngine.MAX_AMPHITHEATER_INSET_M
            ) {
                return NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
            }
            val outMeta = LongArray(FOG_AMPHITHEATER_META_LENGTH)
            val payload = fogUnionBuildAmphitheaterNative(
                handle = handle,
                minLat = minLat,
                maxLat = maxLat,
                minLon = minLon,
                maxLon = maxLon,
                zoom = zoom,
                lodOverride = lodOverride.code,
                insetMacroM = insetMacroM,
                insetUpperM = insetUpperM,
                outMeta = outMeta,
            )
            return decodeAmphitheaterPayload(outMeta, payload)
        }
    }

    val worldTileRouter: NativeWorldTileRouterBridge = object : NativeWorldTileRouterBridge {
        override fun create(maxOpenFiles: Int): Long {
            require(maxOpenFiles >= 0) { "maxOpenFiles must be non-negative" }
            return nativeWorldRouterCreate(maxOpenFiles)
        }

        override fun destroy(handle: Long) {
            if (handle > 0L) {
                nativeWorldRouterDestroy(handle)
            }
        }

        override fun setPacks(handle: Long, packs: List<NativeWorldPackEntry>): NativeWorldSetPacksResult {
            if (handle <= 0L || packs.size > NativeWorldTileRouterBridge.MAX_PACK_COUNT) {
                return NativeWorldSetPacksResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
            }
            val n = packs.size
            val packIds = Array(n) { "" }
            val paths = Array(n) { "" }
            val bboxes = DoubleArray(n * 4)
            val priorities = IntArray(n)
            val flags = ByteArray(n * 2)
            for (i in 0 until n) {
                val p = packs[i]
                if (p.packId.isBlank() || p.packId.length > 128 ||
                    !isSafePath(p.basemapPmtilesPath) ||
                    !p.minLon.isFinite() || !p.minLat.isFinite() ||
                    !p.maxLon.isFinite() || !p.maxLat.isFinite() ||
                    p.minLon < -180.0 || p.maxLon > 180.0 ||
                    p.minLat < -90.0 || p.maxLat > 90.0 ||
                    p.minLon >= p.maxLon || p.minLat >= p.maxLat ||
                    p.priorityRank < 0
                ) {
                    return NativeWorldSetPacksResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
                }
                packIds[i] = p.packId
                paths[i] = p.basemapPmtilesPath
                bboxes[i * 4] = p.minLon
                bboxes[i * 4 + 1] = p.minLat
                bboxes[i * 4 + 2] = p.maxLon
                bboxes[i * 4 + 3] = p.maxLat
                priorities[i] = p.priorityRank
                flags[i * 2] = if (p.isClippedPoly) 1 else 0
                flags[i * 2 + 1] = if (p.isWorldBase) 1 else 0
            }
            val outGen = LongArray(1)
            val rc = nativeWorldRouterSetPacks(handle, packIds, paths, bboxes, priorities, flags, outGen)
            return NativeWorldSetPacksResult(
                status = TvWorldTileStatus.fromCode(rc),
                generation = outGen[0],
            )
        }

        override fun getTile(handle: Long, z: Int, x: Int, y: Int): NativeWorldTileResult {
            if (handle <= 0L || z !in 0..NativeWorldTileRouterBridge.MAX_ZOOM || x < 0 || y < 0) {
                return NativeWorldTileResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
            }
            val limit = 1L shl z
            if (x.toLong() >= limit || y.toLong() >= limit) {
                return NativeWorldTileResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
            }
            val outMeta = LongArray(WORLD_TILE_META_LENGTH)
            val bytes = nativeWorldRouterGetTile(handle, z, x, y, outMeta)
            val status = TvWorldTileStatus.fromCode(outMeta[0].toInt())
            return NativeWorldTileResult(
                status = status,
                bytes = if (status == TvWorldTileStatus.OK) bytes else null,
                generation = outMeta[1],
                isGzipped = outMeta[2] != 0L,
                wasMerged = outMeta[3] != 0L,
                sourcePackCount = outMeta[4].toInt().coerceAtLeast(0),
            )
        }

        override fun generation(handle: Long): Long =
            if (handle > 0L) nativeWorldRouterGeneration(handle) else 0L

        override fun openFdCount(handle: Long): Int =
            if (handle > 0L) nativeWorldRouterOpenFdCount(handle) else 0
    }

    fun createWorldTileRouter(
        maxOpenFiles: Int = NativeWorldTileRouterBridge.DEFAULT_MAX_OPEN_FILES,
    ): NativeWorldTileRouter = NativeWorldTileRouter(
        bridge = worldTileRouter,
        maxOpenFiles = maxOpenFiles,
    )

    fun createFogUnionEngine(
        defaultStyle: TvFogUnionStyle = TvFogUnionStyle.SHARP_HEX,
        maxFacets: Int = NativeFogUnionEngine.DEFAULT_MAX_FACETS,
    ): NativeFogUnionEngine = NativeFogUnionEngine(
        bridge = fogUnion,
        defaultStyle = defaultStyle,
        maxFacets = maxFacets,
    )

    val volumetricFogSdf: NativeVolumetricFogSdfBridge = object : NativeVolumetricFogSdfBridge {
        override fun buildPairedViewportR16f(sdfHandle: Long, unionHandle: Long, viewport: NativeFogSdfViewportParams) =
            pair(sdfHandle, unionHandle, 0, viewport, 0L)

        override fun currentPairedView(sdfHandle: Long, unionHandle: Long) =
            pair(sdfHandle, unionHandle, 1, null, 0L)

        override fun patchPairedHexR16f(sdfHandle: Long, unionHandle: Long, cellId: Long) =
            pair(sdfHandle, unionHandle, 2, null, cellId)

        private fun pair(
            session: Long, source: Long, operation: Int, viewport: NativeFogSdfViewportParams?, cellId: Long,
        ): NativeFogSdfPairedResult {
            fun invalid(): NativeFogSdfPairedResult {
                fogInvalidateInputNative(session, FOG_INPUT_GRID)
                return NativeFogSdfPairedResult(TvFogSdfStatus.ERR_INVALID_ARG)
            }
            if (operation == 0) fogInvalidateInputNative(session, FOG_INPUT_GRID)
            val scalars = viewport?.let { v ->
                if (!isValidLatLon(v.centerLatDeg, v.centerLonDeg) ||
                    (v.nearClippedProjColMajor != null && v.nearClippedProjColMajor.size < 16)) return invalid()
                doubleArrayOf(v.centerLatDeg, v.centerLonDeg, v.zoom, v.pitchRad, v.bearingRad,
                    v.fovRad, v.viewportWidthPt, v.viewportHeightPt, v.overscanFactor)
            }
            val bounds = viewport?.explicitFrustumBBox?.let {
                if (!isValidLatLon(it.minLat, it.minLon) || !isValidLatLon(it.maxLat, it.maxLon) ||
                    it.minLat > it.maxLat) return invalid()
                doubleArrayOf(it.minLat, it.maxLat, it.minLon, it.maxLon)
            }
            val dm = DoubleArray(FOG_SDF_DOUBLE_META_LENGTH)
            val lm = LongArray(15)
            lm[0] = TvFogSdfStatus.ERR_INVALID_ARG.code.toLong()
            val bytes = fogSdfPairNative(session, source, operation, cellId, scalars, viewport?.nearClippedProjColMajor,
                viewport?.let { intArrayOf(it.gridSizePx, it.lodOverride.code) }, bounds, dm, lm)
            val status = TvFogSdfStatus.fromCode(lm[0].toInt())
            if (status != TvFogSdfStatus.OK) return NativeFogSdfPairedResult(status)
            if (bytes == null || lm[1] !in 64L..1024L || lm[2] != lm[1] || lm[3] !in 1L..3L ||
                lm[5] <= 0 || lm[14] <= 0 || !dm.all { it.isFinite() }) return invalid()
            val patch = operation == 2
            if (patch && (lm[9] !in 1L..192L || lm[10] !in 1L..192L ||
                lm[7] !in 0L..(lm[1] - lm[9]) || lm[8] !in 0L..(lm[2] - lm[10]))) return invalid()
            val count = if (patch) (lm[9] * lm[10]).toInt() else (lm[1] * lm[2]).toInt()
            val split = bytes.size - count * 2
            if (split < 25) return invalid()
            val m0 = decodeFogUnionPayload(longArrayOf(0, lm[4], lm[12], 0, lm[3], lm[6]), bytes.copyOfRange(0, split))
            if (m0.status != TvFogStatus.OK || m0.ringKinds.size != m0.ringCount) return invalid()
            val grid = ShortArray(count) { i ->
                val index = split + 2 * i
                ((bytes[index].toInt() and 255) or (bytes[index + 1].toInt() shl 8)).toShort()
            }
            return NativeFogSdfPairedResult(status, m0, decodeSdfGridMeta(dm, lm), grid,
                NativeFogSdfDirtyRect(lm[7].toInt(), lm[8].toInt(), lm[9].toInt(), lm[10].toInt(), lm[11]), lm[13], lm[14])
        }

        override fun abiVersion(): Int = fogVolumetricSdfAbiVersionNative()

        override fun dissolveWidthMeters(zoom: Double): Double =
            fogVolumetricDissolveWidthMetersNative(zoom)

        override fun defaultTheme(palette: TvFogThemePalette): NativeFogVolumetricTheme {
            val tf = FloatArray(22)
            val ti = IntArray(5)
            fogVolumetricThemeInitDefaultNative(palette.code, tf, ti)
            return NativeFogVolumetricTheme(
                sunlitCrestRgb = floatArrayOf(tf[0], tf[1], tf[2]),
                midtoneBodyRgb = floatArrayOf(tf[3], tf[4], tf[5]),
                shadedUnderbellyRgb = floatArrayOf(tf[6], tf[7], tf[8]),
                groundVeilRgba = floatArrayOf(tf[9], tf[10], tf[11], tf[12]),
                clearingThreshold = tf[13],
                clearingSoftness = tf[14],
                troughAlphaFloor = tf[15],
                deckBaseHeightM = tf[16],
                deckTopHeightM = tf[17],
                sigmaExtinction = tf[18],
                lightEnergyFloor = tf[19],
                maxCloudAlpha = tf[20],
                reliefPeekThrough = tf[21],
                palette = TvFogThemePalette.fromCode(ti[0]),
                isSunlightHud = ti[1] != 0,
                raymarchSteps = ti[2],
                reduceMotion = ti[3] != 0,
                freezeWind = ti[4] != 0,
            )
        }

        override fun buildNoise3dRgba8(sizePx: Int, seed: Int): ByteArray? {
            val eff = if (sizePx == 0) NativeVolumetricFogSdfBridge.DEFAULT_NOISE_3D_SIZE_PX else sizePx
            if (eff !in 16..128 || (eff and (eff - 1)) != 0) return null
            return fogBuildVolumetricNoise3dRgba8Native(eff, seed)
        }

        override fun createSession(): Long = fogSdfSessionCreateNative()

        override fun destroySession(sdfHandle: Long) {
            if (sdfHandle > 0L) {
                fogSdfSessionDestroyNative(sdfHandle)
            }
        }

        override fun buildViewportR16f(
            sdfHandle: Long,
            unionHandle: Long,
            viewport: NativeFogSdfViewportParams,
        ): NativeFogSdfBuildResult {
            fogInvalidateInputNative(sdfHandle, FOG_INPUT_GRID)
            fun invalid() = NativeFogSdfBuildResult(status = TvFogSdfStatus.ERR_INVALID_ARG)
            if (sdfHandle <= 0L || unionHandle <= 0L ||
                !isValidLatLon(viewport.centerLatDeg, viewport.centerLonDeg) ||
                !viewport.zoom.isFinite() || viewport.zoom !in 0.0..24.0 ||
                !viewport.pitchRad.isFinite() || viewport.pitchRad !in -1e-3..1.40 ||
                !viewport.bearingRad.isFinite() ||
                !viewport.fovRad.isFinite() || viewport.fovRad !in 0.05..2.60 ||
                !viewport.viewportWidthPt.isFinite() || viewport.viewportWidthPt <= 1.0 ||
                !viewport.viewportHeightPt.isFinite() || viewport.viewportHeightPt <= 1.0 ||
                (viewport.gridSizePx != 0 && (viewport.gridSizePx !in 64..1024 || (viewport.gridSizePx and (viewport.gridSizePx - 1)) != 0)) ||
                (viewport.nearClippedProjColMajor != null && viewport.nearClippedProjColMajor.size < 16)
            ) {
                return invalid()
            }
            val fbArray = viewport.explicitFrustumBBox?.let { fb ->
                if (!isValidLatLon(fb.minLat, fb.minLon) ||
                    !isValidLatLon(fb.maxLat, fb.maxLon) ||
                    fb.minLat > fb.maxLat
                ) {
                    return invalid()
                }
                doubleArrayOf(fb.minLat, fb.maxLat, fb.minLon, fb.maxLon)
            }
            val scalars = doubleArrayOf(
                viewport.centerLatDeg,
                viewport.centerLonDeg,
                viewport.zoom,
                viewport.pitchRad,
                viewport.bearingRad,
                viewport.fovRad,
                viewport.viewportWidthPt,
                viewport.viewportHeightPt,
                viewport.overscanFactor,
            )
            val intOpts = intArrayOf(viewport.gridSizePx, viewport.lodOverride.code)
            val outDouble = DoubleArray(FOG_SDF_DOUBLE_META_LENGTH)
            val outLong = LongArray(FOG_SDF_BUILD_LONG_META_LENGTH)
            val texels = fogSdfBuildViewportR16fNative(
                sdfHandle = sdfHandle,
                unionHandle = unionHandle,
                scalarParams = scalars,
                nearClippedProjOpt = viewport.nearClippedProjColMajor,
                intOptions = intOpts,
                frustumBBoxOpt = fbArray,
                outDoubleMeta = outDouble,
                outLongMeta = outLong,
            )
            val status = TvFogSdfStatus.fromCode(outLong[0].toInt())
            if (status != TvFogSdfStatus.OK) {
                return NativeFogSdfBuildResult(status = status)
            }
            if (texels == null || outLong[1] !in 64L..1024L || outLong[1] != outLong[2] ||
                texels.size.toLong() != outLong[1] * outLong[2]) {
                fogInvalidateInputNative(sdfHandle, FOG_INPUT_GRID)
                return invalid()
            }
            return NativeFogSdfBuildResult(
                status = TvFogSdfStatus.OK,
                r16fTexels = texels,
                meta = decodeSdfGridMeta(outDouble, outLong),
            )
        }

        override fun patchUnlockedHexR16f(
            sdfHandle: Long,
            unionHandle: Long,
            centerLatDeg: Double,
            centerLonDeg: Double,
            vertexLatsDeg: DoubleArray?,
            vertexLonsDeg: DoubleArray?,
        ): NativeFogSdfPatchResult {
            fun invalid(): NativeFogSdfPatchResult {
                fogInvalidateInputNative(sdfHandle, FOG_INPUT_GRID)
                return NativeFogSdfPatchResult(status = TvFogSdfStatus.ERR_INVALID_ARG)
            }
            if (sdfHandle <= 0L || unionHandle <= 0L || !isValidLatLon(centerLatDeg, centerLonDeg)) {
                return invalid()
            }
            if ((vertexLatsDeg == null) != (vertexLonsDeg == null)) {
                return invalid()
            }
            if (vertexLatsDeg != null && vertexLonsDeg != null) {
                if (vertexLatsDeg.size != vertexLonsDeg.size || vertexLatsDeg.size !in 3..16) {
                    return invalid()
                }
                for (i in vertexLatsDeg.indices) {
                    if (!vertexLatsDeg[i].isFinite() || vertexLatsDeg[i] !in -90.0..90.0 ||
                        !vertexLonsDeg[i].isFinite() || vertexLonsDeg[i] !in -360.0..360.0
                    ) {
                        return invalid()
                    }
                }
            }
            val outDouble = DoubleArray(FOG_SDF_DOUBLE_META_LENGTH)
            val outLong = LongArray(FOG_SDF_PATCH_LONG_META_LENGTH)
            outLong[0] = TvFogSdfStatus.ERR_INVALID_ARG.code.toLong()
            val subRect = fogSdfPatchUnlockedHexR16fNative(
                sdfHandle = sdfHandle,
                unionHandle = unionHandle,
                centerLatDeg = centerLatDeg,
                centerLonDeg = centerLonDeg,
                vertexLatsOpt = vertexLatsDeg,
                vertexLonsOpt = vertexLonsDeg,
                outDoubleMeta = outDouble,
                outLongMeta = outLong,
            )
            val status = TvFogSdfStatus.fromCode(outLong[0].toInt())
            val meta = if (outLong[1] > 0L && outLong[2] > 0L) decodeSdfGridMeta(outDouble, outLong) else null
            if (status == TvFogSdfStatus.OK) {
                val limit = NativeVolumetricFogSdfBridge.MAX_PATCH_DIAMETER_TEXELS.toLong()
                if (meta == null || subRect == null || outLong[1] !in 64L..1024L || outLong[1] != outLong[2] ||
                    outLong[9] !in 1L..limit || outLong[10] !in 1L..limit ||
                    outLong[7] !in 0L..(outLong[1] - outLong[9]) || outLong[8] !in 0L..(outLong[2] - outLong[10]) ||
                    subRect.size.toLong() != outLong[9] * outLong[10]) {
                    return invalid()
                }
            }
            val dirtyRect = NativeFogSdfDirtyRect(
                x0 = outLong[7].toInt().coerceAtLeast(0),
                y0 = outLong[8].toInt().coerceAtLeast(0),
                width = outLong[9].toInt().coerceAtLeast(0),
                height = outLong[10].toInt().coerceAtLeast(0),
                patchTimeUs = outLong[11].coerceAtLeast(0L),
            )
            return NativeFogSdfPatchResult(
                status = status,
                dirtyRect = dirtyRect,
                dirtySubRectTexels = if (status == TvFogSdfStatus.OK && subRect != null) subRect else ShortArray(0),
                meta = meta,
            )
        }

        override fun computeFrameUniforms(
            sdfMeta: NativeFogSdfGridMeta?,
            camera: NativeFogCameraFrame,
            theme: NativeFogVolumetricTheme,
            outUniformFloats: FloatArray,
        ): NativeFogVolumetricUniforms {
            if (outUniformFloats.size < NativeVolumetricFogSdfBridge.UNIFORM_FLOAT_COUNT ||
                !isValidLatLon(camera.centerLatDeg, camera.centerLonDeg) ||
                !camera.zoom.isFinite() || camera.zoom !in 0.0..24.0 ||
                !camera.pitchRad.isFinite() || camera.pitchRad !in -1e-3..1.40 ||
                !camera.bearingRad.isFinite() ||
                !camera.fovRad.isFinite() || camera.fovRad !in 0.05..2.60 ||
                !camera.viewportWidthPt.isFinite() || camera.viewportWidthPt <= 1.0 ||
                !camera.viewportHeightPt.isFinite() || camera.viewportHeightPt <= 1.0 ||
                (camera.nearClippedProjColMajor != null && camera.nearClippedProjColMajor.size < 16)
            ) {
                return NativeFogVolumetricUniforms(
                    status = TvFogSdfStatus.ERR_INVALID_ARG,
                    floats = outUniformFloats,
                )
            }
            val metaOpt = sdfMeta?.let {
                doubleArrayOf(
                    it.anchorLatDeg,
                    it.anchorLonDeg,
                    it.widthMeters,
                    it.heightMeters,
                    it.metersPerTexel,
                    it.dissolveWidthMeters,
                    it.subtexelGuardMeters,
                )
            }
            val camScalars = doubleArrayOf(
                camera.centerLatDeg,
                camera.centerLonDeg,
                camera.zoom,
                camera.pitchRad,
                camera.bearingRad,
                camera.fovRad,
                camera.viewportWidthPt,
                camera.viewportHeightPt,
                camera.windTimeSeconds,
            )
            val cappedUnlocks = camera.unlockAnims.take(NativeVolumetricFogSdfBridge.MAX_UNLOCK_ANIM_SLOTS)
            val unlockPacked = if (cappedUnlocks.isEmpty()) {
                null
            } else {
                DoubleArray(cappedUnlocks.size * 4).also { arr ->
                    cappedUnlocks.forEachIndexed { idx, u ->
                        arr[idx * 4] = u.latDeg
                        arr[idx * 4 + 1] = u.lonDeg
                        arr[idx * 4 + 2] = u.radiusMeters.toDouble()
                        arr[idx * 4 + 3] = u.elapsedMs.toDouble()
                    }
                }
            }
            val themeFloats = floatArrayOf(
                theme.sunlitCrestRgb[0], theme.sunlitCrestRgb[1], theme.sunlitCrestRgb[2],
                theme.midtoneBodyRgb[0], theme.midtoneBodyRgb[1], theme.midtoneBodyRgb[2],
                theme.shadedUnderbellyRgb[0], theme.shadedUnderbellyRgb[1], theme.shadedUnderbellyRgb[2],
                theme.groundVeilRgba[0], theme.groundVeilRgba[1], theme.groundVeilRgba[2], theme.groundVeilRgba[3],
                theme.clearingThreshold,
                theme.clearingSoftness,
                theme.troughAlphaFloor,
                theme.deckBaseHeightM,
                theme.deckTopHeightM,
                theme.sigmaExtinction,
                theme.lightEnergyFloor,
                theme.maxCloudAlpha,
                theme.reliefPeekThrough,
            )
            val themeInts = intArrayOf(
                theme.palette.code,
                if (theme.isSunlightHud) 1 else 0,
                theme.raymarchSteps,
                if (theme.reduceMotion) 1 else 0,
                if (theme.freezeWind) 1 else 0,
            )
            val rc = fogComputeVolumetricFrameUniformsNative(
                sdfMetaOpt = metaOpt,
                cameraScalars = camScalars,
                nearClippedProjOpt = camera.nearClippedProjColMajor,
                unlockAnimsOpt = unlockPacked,
                themeFloats = themeFloats,
                themeInts = themeInts,
                outUniformFloats = outUniformFloats,
            )
            return NativeFogVolumetricUniforms(
                status = TvFogSdfStatus.fromCode(rc),
                floats = outUniformFloats,
            )
        }
    }

    fun createVolumetricFogSdfSession(): NativeVolumetricFogSdfSession =
        NativeVolumetricFogSdfSession(volumetricFogSdf)

    fun parseImportDescriptor(fd: Int, formatCode: Int): Int {
        require(fd >= 0) { "Descriptor fd must be non-negative" }
        require(formatCode in 1..3) { "Unsupported import format code" }
        return parseImportFdNative(fd, formatCode)
    }

    private fun isValidLatLon(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0

    private fun isSafePath(path: String): Boolean {
        if (path.isBlank() || path.length > MAX_PATH_CHARS) return false
        var segStart = 0
        for (i in 0..path.length) {
            val ch = if (i < path.length) path[i] else '\u0000'
            if (ch == '/' || ch == '\\' || ch == '\u0000') {
                if (i - segStart == 2 && path[segStart] == '.' && path[segStart + 1] == '.') {
                    return false
                }
                segStart = i + 1
            } else if (ch.code < 0x20) {
                return false
            }
        }
        return true
    }

    companion object {
        private const val MAX_PATH_CHARS: Int = 4096
        private const val MAX_TRACK_POINTS: Int = 250_000
        private const val MAX_CIRCLES: Int = 32
        private const val MAX_WAYPOINTS: Int = 64
        private const val MAX_FOG_CELLS: Int = 200_000
        private const val MAX_DEM_SAMPLES: Int = 500_000
        private const val MIN_TILE_SIZE_POT: Int = 16
        private const val MAX_TILE_SIZE_POT: Int = 512
        private const val MIN_CLOUD_MULTIPLE_TILE_SIZE: Int = 192
        private const val MAX_CLOUD_TILE_SIZE: Int = 1024
        private const val ROUTE_V2_METRICS_LENGTH: Int = 14
        private const val ROUTE_V3_METRICS_LENGTH: Int = 6
        private const val MAX_MANEUVERS: Int = 4096
        internal const val FOG_UNION_META_LENGTH: Int = 6
        internal const val FOG_AMPHITHEATER_META_LENGTH: Int = 3
        internal const val WORLD_TILE_META_LENGTH: Int = 5
        internal const val FOG_SDF_DOUBLE_META_LENGTH: Int = 11
        internal const val FOG_SDF_BUILD_LONG_META_LENGTH: Int = 7
        internal const val FOG_SDF_PATCH_LONG_META_LENGTH: Int = 12

        private fun decodeSdfGridMeta(
            d: DoubleArray,
            l: LongArray,
        ): NativeFogSdfGridMeta = NativeFogSdfGridMeta(
            anchorLatDeg = d[0],
            anchorLonDeg = d[1],
            widthMeters = d[2],
            heightMeters = d[3],
            metersPerTexel = d[4],
            dissolveWidthMeters = d[5],
            subtexelGuardMeters = d[6],
            minLatDeg = d[7],
            maxLatDeg = d[8],
            minLonDeg = d[9],
            maxLonDeg = d[10],
            widthPx = l[1].toInt().coerceAtLeast(0),
            heightPx = l[2].toInt().coerceAtLeast(0),
            resolvedLod = TvFogUnionLod.fromCode(l[3].toInt()),
            sourceRingCount = l[4].toInt().coerceAtLeast(0),
            generationId = l[5],
            buildTimeUs = l[6].coerceAtLeast(0L),
        )

        fun load(libraryName: String = NativeLoaderConfig.PLATFORM_JNI_LIBRARY_NAME): JvmJniNativeBridge {
            require(libraryName.isNotBlank()) { "libraryName must not be blank" }
            System.loadLibrary(libraryName)
            return JvmJniNativeBridge()
        }

        fun loadFromAbsolutePath(libraryPath: String): JvmJniNativeBridge {
            require(libraryPath.isNotBlank()) { "libraryPath must not be blank" }
            System.load(libraryPath)
            return JvmJniNativeBridge()
        }

        // INVARIANT: android-jni-security — keep all raw external JNI declarations private.
        private const val FIX_WORDS = 8

        private fun decodeTracks(words: LongArray): List<NativeParsedTrack> {
            check(words.isNotEmpty() && words[0] == 0L) { "Native import failed (status=${words.firstOrNull()})" }
            var i = 1
            return buildList {
                while (i < words.size) {
                    check(words.size - i >= 2)
                    val formatCode = words[i++].toInt()
                    val format = NativeImportFormat.entries.single { it.code == formatCode }
                    val count = words[i++]
                    check(count in 0L..((words.size - i) / FIX_WORDS).toLong())
                    val points = List(count.toInt()) {
                        NativeGpsFix(words[i++], Double.fromBits(words[i++]), Double.fromBits(words[i++]),
                            Float.fromBits(words[i++].toInt()), Float.fromBits(words[i++].toInt()),
                            Float.fromBits(words[i++].toInt()), words[i++].toInt(), words[i++].toInt())
                    }
                    add(NativeParsedTrack(format, points))
                }
            }
        }

        private fun decodeRouteV3Payload(bytes: ByteArray): Pair<String, List<NativeRouteManeuver>>? {
            if (bytes.size < 8) return null
            var offset = 0
            fun readU16Le(): Int {
                val v = (bytes[offset].toInt() and 0xFF) or
                    ((bytes[offset + 1].toInt() and 0xFF) shl 8)
                offset += 2
                return v
            }
            fun readU32Le(): Long {
                val v = (bytes[offset].toLong() and 0xFFL) or
                    ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
                    ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
                    ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
                offset += 4
                return v
            }
            fun readI64Le(): Long {
                var v = 0L
                for (b in 0 until 8) {
                    v = v or ((bytes[offset + b].toLong() and 0xFFL) shl (b * 8))
                }
                offset += 8
                return v
            }

            val polyLen = readU32Le()
            if (polyLen < 0L || polyLen > bytes.size - offset - 4) return null
            val polyLenInt = polyLen.toInt()
            val polyline6 = bytes.decodeToString(offset, offset + polyLenInt)
            offset += polyLenInt

            if (offset + 4 > bytes.size) return null
            val maneuverCountLong = readU32Le()
            if (maneuverCountLong < 0L || maneuverCountLong > MAX_MANEUVERS.toLong()) return null
            val maneuverCount = maneuverCountLong.toInt()
            val maneuvers = ArrayList<NativeRouteManeuver>(maneuverCount)

            for (i in 0 until maneuverCount) {
                // Minimum per maneuver: 4*4 + 2*8 + 2*2 = 36 bytes
                if (offset + 36 > bytes.size) return null
                val typeCode = readU32Le().toInt()
                val beginShapeIndex = readU32Le().toInt()
                val endShapeIndex = readU32Le().toInt()
                val roundaboutExitCount = readU32Le().toInt()
                val lengthMeters = Double.fromBits(readI64Le())
                val timeSeconds = Double.fromBits(readI64Le())
                val streetLen = readU16Le()
                if (offset + streetLen + 2 > bytes.size) return null
                val streetName = if (streetLen > 0) bytes.decodeToString(offset, offset + streetLen) else ""
                offset += streetLen
                val instrLen = readU16Le()
                if (offset + instrLen > bytes.size) return null
                val instruction = if (instrLen > 0) bytes.decodeToString(offset, offset + instrLen) else ""
                offset += instrLen
                maneuvers.add(
                    NativeRouteManeuver(
                        typeCode = typeCode,
                        beginShapeIndex = beginShapeIndex,
                        endShapeIndex = endShapeIndex,
                        roundaboutExitCount = roundaboutExitCount,
                        lengthMeters = lengthMeters,
                        timeSeconds = timeSeconds,
                        streetName = streetName,
                        instruction = instruction,
                    ),
                )
            }
            return polyline6 to maneuvers
        }

        @JvmStatic private external fun latLngToCellNative(lat: Double, lon: Double, resolution: Int): Long
        @JvmStatic private external fun cellToLatLngNative(cell: Long): DoubleArray
        @JvmStatic private external fun cellToParentNative(cell: Long, resolution: Int): Long
        @JvmStatic private external fun gridDiskK1Native(cell: Long): LongArray
        @JvmStatic private external fun cellsToFogInputsBatchNative(
            cellIds: LongArray,
            outRes7Parents: LongArray,
            outRes8Parents: LongArray,
            outLatDeg: DoubleArray,
            outLonDeg: DoubleArray,
        ): Int
        @JvmStatic private external fun zstdDecompressNative(src: ByteArray, maxOutputBytes: Int): ByteArray
        @JvmStatic private external fun trackToCellsNative(points: LongArray, resolution: Int, confirmedDescent: Boolean): LongArray
        @JvmStatic private external fun trackToCellsWithElevationNative(
            points: LongArray,
            resolution: Int,
            confirmedDescent: Boolean,
            elevations: DoubleArray?,
        ): LongArray
        @JvmStatic private external fun classifySegmentsNative(points: LongArray, elevations: DoubleArray?): DoubleArray?
        @JvmStatic private external fun parseImportTrackFdNative(fd: Int, format: Int): LongArray
        @JvmStatic private external fun streamImportArchiveFdNative(fd: Int): LongArray

        @JvmStatic
        private external fun recAbiVersionNative(): Int

        @JvmStatic
        private external fun recH3PinMajorNative(): Int

        @JvmStatic
        private external fun walOpenNative(path: String): Long

        @JvmStatic
        private external fun walAppendFixNative(
            handle: Long,
            timestampMs: Long,
            latDeg: Double,
            lonDeg: Double,
            altitudeM: Float,
            accuracyM: Float,
            speedMps: Float,
            segmentIndex: Int,
            flags: Int,
        ): Int

        @JvmStatic
        private external fun walCloseNative(handle: Long): Int

        @JvmStatic
        private external fun walRecoverNative(path: String, gapBreakMs: Long): DoubleArray?

        @JvmStatic
        private external fun clipCirclesNative(
            pointTimestamps: LongArray,
            pointCoords: DoubleArray,
            pointMeta: FloatArray,
            pointSegments: IntArray,
            circles: DoubleArray,
            minTrimM: Double,
            maxTrimM: Double,
            seed: Long,
        ): DoubleArray?

        @JvmStatic
        private external fun parseImportFdNative(fd: Int, formatCode: Int): Int

        @JvmStatic
        private external fun routeAbiVersionNative(): Int

        @JvmStatic
        private external fun routeOpenActorNative(tilesTarPath: String): Long

        @JvmStatic
        private external fun routeCloseActorNative(handle: Long)

        @JvmStatic
        private external fun routeWorkerStackSizeNative(handle: Long): Long

        @JvmStatic
        private external fun routeComputeNative(
            handle: Long,
            waypointLatLons: DoubleArray,
            searchCutoffM: Double,
            stepsFactor: Double,
            outMetrics: DoubleArray,
        ): String?

        @JvmStatic
        private external fun routeComputeWithCostingNative(
            handle: Long,
            waypointLatLons: DoubleArray,
            searchCutoffM: Double,
            stepsFactor: Double,
            costingCode: Int,
            outMetrics: DoubleArray,
        ): String?

        @JvmStatic
        private external fun routeComputeWithOptionsV2Native(
            handle: Long,
            waypointLatLons: DoubleArray,
            searchCutoffM: Double,
            stepsFactor: Double,
            costingCode: Int,
            roadPrefCode: Int,
            optModeCode: Int,
            maxAlternates: Int,
            outMetrics: DoubleArray,
        ): Array<String>?

        @JvmStatic
        private external fun routeComputeWithOptionsV3Native(
            handle: Long,
            waypointLatLons: DoubleArray,
            searchCutoffM: Double,
            stepsFactor: Double,
            costingCode: Int,
            roadPrefCode: Int,
            optModeCode: Int,
            languageCode: Int,
            outMetrics: DoubleArray,
        ): ByteArray?

        @JvmStatic
        private external fun routeComputeCheckedV1Native(
            handle: Long,
            waypointLatLons: DoubleArray,
            searchCutoffM: Double,
            stepsFactor: Double,
            costingCode: Int,
            roadPrefCode: Int,
            optModeCode: Int,
            languageCode: Int,
            outMetrics: DoubleArray,
        ): ByteArray?

        @JvmStatic
        private external fun routeValidateIndexedV1Native(
            handle: Long, archive: String, epoch: String, verifyContents: Boolean,
        ): Boolean

        @JvmStatic
        private external fun routeComputeIndexedV1Native(
            handle: Long,
            waypointLatLons: DoubleArray,
            searchCutoffM: Double,
            stepsFactor: Double,
            costingCode: Int,
            roadPrefCode: Int,
            optModeCode: Int,
            languageCode: Int,
            outMetrics: DoubleArray,
            archive: String,
            epoch: String,
        ): ByteArray?

        @JvmStatic
        private external fun gazetteerBuildFromPmtilesNative(
            pmtilesPath: String,
            outputBinPath: String,
            outStats: IntArray,
        ): Int

        @JvmStatic
        private external fun fogAbiVersionNative(): Int

        @JvmStatic
        private external fun fogH3PinMajorNative(): Int

        @JvmStatic
        private external fun fogCreateNative(): Long

        @JvmStatic
        private external fun fogDestroyNative(handle: Long)

        @JvmStatic
        private external fun fogSetExploredCellsNative(
            handle: Long,
            cellIds: LongArray,
            parentIds: LongArray,
            centerLatLons: DoubleArray,
            radiiM: FloatArray,
        ): Int

        @JvmStatic
        private external fun fogSetCorridorsNative(
            handle: Long,
            latLons: DoubleArray,
            radiiM: FloatArray,
            segmentBreaks: IntArray,
        ): Int

        @JvmStatic
        private external fun fogSubmitViewportNative(
            handle: Long,
            minLat: Double,
            maxLat: Double,
            minLon: Double,
            maxLon: Double,
            zoom: Double,
            pitchDeg: Float,
            padRatio: Float,
            generationId: Long,
        ): Int

        @JvmStatic
        private external fun fogAcquireLatestNative(
            handle: Long,
            minGenerationId: Long,
            timeoutMs: Int,
            outMeta: LongArray,
            outAnchors: DoubleArray,
        ): FloatArray?

        internal class DecodedDemReliefPayload(
            val rgba: ByteArray,
            val contoursGeoJson: String,
            val terracesGeoJson: String,
        )

        internal fun isValidTileSizePot(sizePot: Int): Boolean =
            sizePot in MIN_TILE_SIZE_POT..MAX_TILE_SIZE_POT && (sizePot and (sizePot - 1)) == 0

        internal fun isValidCloudTileSize(sizePx: Int): Boolean {
            val isPot = sizePx in MIN_TILE_SIZE_POT..MAX_CLOUD_TILE_SIZE && (sizePx and (sizePx - 1)) == 0
            val isMult64 = sizePx in MIN_CLOUD_MULTIPLE_TILE_SIZE..MAX_CLOUD_TILE_SIZE && (sizePx % 64) == 0
            return isPot || isMult64
        }

        internal fun decodeDemReliefV2Payload(bytes: ByteArray): DecodedDemReliefPayload? {
            if (bytes.size < 12) return null
            var offset = 0
            fun readU32Le(): Long {
                val v = (bytes[offset].toLong() and 0xFFL) or
                    ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
                    ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
                    ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
                offset += 4
                return v
            }
            val rgbaLen = readU32Le()
            if (rgbaLen < 0L || rgbaLen > (bytes.size - offset - 8).toLong()) return null
            val rgbaLenInt = rgbaLen.toInt()
            val rgba = bytes.copyOfRange(offset, offset + rgbaLenInt)
            offset += rgbaLenInt

            val contoursLen = readU32Le()
            if (contoursLen < 0L || contoursLen > (bytes.size - offset - 4).toLong()) return null
            val contoursLenInt = contoursLen.toInt()
            val contours = bytes.decodeToString(offset, offset + contoursLenInt)
            offset += contoursLenInt

            val terracesLen = readU32Le()
            if (terracesLen < 0L || terracesLen > (bytes.size - offset).toLong()) return null
            val terracesLenInt = terracesLen.toInt()
            val terraces = bytes.decodeToString(offset, offset + terracesLenInt)
            offset += terracesLenInt
            if (offset != bytes.size) return null

            return DecodedDemReliefPayload(
                rgba = rgba,
                contoursGeoJson = contours,
                terracesGeoJson = terraces,
            )
        }

        internal fun decodeFogUnionPayload(
            outMeta: LongArray,
            bytes: ByteArray?,
        ): NativeFogUnionResult {
            if (outMeta.size < FOG_UNION_META_LENGTH) {
                return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            }
            val status = TvFogStatus.fromCode(outMeta[0].toInt())
            if (status != TvFogStatus.OK) return NativeFogUnionResult(status = status)
            if (bytes == null || bytes.size < 13) return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            var offset = 0
            fun readU32Le(): Long {
                val v = (bytes[offset].toLong() and 0xFFL) or
                    ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
                    ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
                    ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
                offset += 4
                return v
            }
            fun readI64Le(): Long {
                var v = 0L
                for (b in 0 until 8) {
                    v = v or ((bytes[offset + b].toLong() and 0xFFL) shl (b * 8))
                }
                offset += 8
                return v
            }

            val maskLen = readU32Le()
            if (maskLen < 0L || maskLen > (bytes.size - offset - 9).toLong()) {
                return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            }
            val maskLenInt = maskLen.toInt()
            val maskGeoJson = bytes.decodeToString(offset, offset + maskLenInt)
            offset += maskLenInt

            val frontierLen = readU32Le()
            if (frontierLen < 0L || frontierLen > (bytes.size - offset - 5).toLong()) {
                return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            }
            val frontierLenInt = frontierLen.toInt()
            val frontierGeoJson = bytes.decodeToString(offset, offset + frontierLenInt)
            offset += frontierLenInt

            val facetsLen = readU32Le()
            if (facetsLen < 0L || facetsLen > (bytes.size - offset - 1).toLong()) {
                return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            }
            val facetsLenInt = facetsLen.toInt()
            val facetsGeoJson = bytes.decodeToString(offset, offset + facetsLenInt)
            offset += facetsLenInt

            val hasRings = bytes[offset].toInt() and 0xFF
            offset += 1

            var coordsLatLon = DoubleArray(0)
            var ringStarts = IntArray(0)
            var ringCounts = IntArray(0)
            var ringKinds = ByteArray(0)
            var facetSegments = DoubleArray(0)

            if (hasRings !in 0..1) return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            if (hasRings != 0) {
                if (offset + 4 > bytes.size) return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
                val pairCountLong = readU32Le()
                if (pairCountLong < 0L || pairCountLong > (MAX_FOG_CELLS.toLong() * 16L)) {
                    return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
                }
                val pairCount = pairCountLong.toInt()
                val coordBytes = pairCount.toLong() * 16L
                if (coordBytes > (bytes.size - offset - 4).toLong()) {
                    return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
                }
                coordsLatLon = DoubleArray(pairCount * 2)
                for (i in coordsLatLon.indices) {
                    coordsLatLon[i] = Double.fromBits(readI64Le())
                }

                val ringCountLong = readU32Le()
                if (ringCountLong < 0L || ringCountLong > MAX_FOG_CELLS.toLong()) {
                    return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
                }
                val rCount = ringCountLong.toInt()
                val ringMetaBytes = rCount.toLong() * 9L
                if (ringMetaBytes > (bytes.size - offset - 4).toLong()) {
                    return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
                }
                ringStarts = IntArray(rCount) { readU32Le().toInt() }
                ringCounts = IntArray(rCount) { readU32Le().toInt() }
                ringKinds = bytes.copyOfRange(offset, offset + rCount)
                offset += rCount

                val facetCountLong = readU32Le()
                if (facetCountLong < 0L || facetCountLong > NativeFogUnionEngine.MAX_FACETS_CAP.toLong()) {
                    return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
                }
                val fCount = facetCountLong.toInt()
                if (outMeta[1] != ringCountLong || outMeta[2] != pairCountLong || outMeta[3] != facetCountLong ||
                    ringStarts.indices.any { ringStarts[it] < 0 || ringCounts[it] !in 4..pairCount ||
                        ringStarts[it] > pairCount - ringCounts[it] || ringKinds[it].toInt() !in 0..1 }
                ) return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
                val facetBytes = fCount.toLong() * 32L
                if (facetBytes != (bytes.size - offset).toLong()) {
                    return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
                }
                facetSegments = DoubleArray(fCount * 4)
                for (i in facetSegments.indices) {
                    facetSegments[i] = Double.fromBits(readI64Le())
                }
            } else if (offset != bytes.size) {
                return NativeFogUnionResult(status = TvFogStatus.ERR_INVALID_ARG)
            }

            return NativeFogUnionResult(
                status = TvFogStatus.OK,
                maskGeoJson = maskGeoJson,
                frontierGeoJson = frontierGeoJson,
                facetsGeoJson = facetsGeoJson,
                ringCount = outMeta[1].toInt().coerceAtLeast(0),
                totalCoordPairs = outMeta[2].toInt().coerceAtLeast(0),
                facetSegmentCount = outMeta[3].toInt().coerceAtLeast(0),
                resolvedLod = TvFogUnionLod.fromCode(outMeta[4].toInt()),
                buildTimeUs = outMeta[5].coerceAtLeast(0L),
                coordsLatLon = coordsLatLon,
                ringStartIndices = ringStarts,
                ringPointCounts = ringCounts,
                ringKinds = ringKinds,
                facetSegmentsLatLon = facetSegments,
            )
        }

        internal fun decodeAmphitheaterPayload(
            outMeta: LongArray,
            bytes: ByteArray?,
        ): NativeAmphitheaterGeoJsonPayload {
            if (outMeta.size < FOG_AMPHITHEATER_META_LENGTH) {
                return NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
            }
            val status = TvFogStatus.fromCode(outMeta[0].toInt())
            if (status != TvFogStatus.OK || bytes == null || bytes.size < 24) {
                return NativeAmphitheaterGeoJsonPayload(status = status)
            }
            var offset = 0
            fun readU32Le(): Long {
                val v = (bytes[offset].toLong() and 0xFFL) or
                    ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
                    ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
                    ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
                offset += 4
                return v
            }
            fun readUtf8Segment(remainingMinTrailingBytes: Int): String? {
                if (offset + 4 > bytes.size) return null
                val len = readU32Le()
                if (len < 0L || len > (bytes.size - offset - remainingMinTrailingBytes).toLong()) {
                    return null
                }
                val lenInt = len.toInt()
                val text = bytes.decodeToString(offset, offset + lenInt)
                offset += lenInt
                return text
            }

            val mask = readUtf8Segment(20)
                ?: return NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
            val frontier = readUtf8Segment(16)
                ?: return NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
            val collar = readUtf8Segment(12)
                ?: return NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
            val macro = readUtf8Segment(8)
                ?: return NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
            val upper = readUtf8Segment(4)
                ?: return NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
            val facets = readUtf8Segment(0)
                ?: return NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
            if (offset != bytes.size) {
                return NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
            }

            return NativeAmphitheaterGeoJsonPayload(
                status = TvFogStatus.OK,
                maskGeoJson = mask,
                frontierGeoJson = frontier,
                collarGeoJson = collar,
                macroGeoJson = macro,
                upperGeoJson = upper,
                facetsGeoJson = facets,
                resolvedLod = TvFogUnionLod.fromCode(outMeta[1].toInt()),
                buildTimeUs = outMeta[2].coerceAtLeast(0L),
            )
        }

        @JvmStatic
        private external fun fogPrepareSyncNative(
            handle: Long,
            minLat: Double,
            maxLat: Double,
            minLon: Double,
            maxLon: Double,
            zoom: Double,
            pitchDeg: Float,
            padRatio: Float,
            generationId: Long,
            outMeta: LongArray,
            outAnchors: DoubleArray,
        ): FloatArray?

        @JvmStatic
        private external fun fogBuildCloudTileRgbaNative(
            sizePot: Int,
            seed: Int,
            presetOrdinal: Int,
        ): ByteArray?

        @JvmStatic
        private external fun fogBuildCloudTileRgbaV2Native(
            sizePx: Int,
            seed: Int,
            presetOrdinal: Int,
            parallaxLayers: Int,
            tuningParams: FloatArray,
        ): ByteArray?

        @JvmStatic
        private external fun fogBuildStippleTileRgbaNative(
            sizePot: Int,
            seed: Int,
            paletteOrdinal: Int,
        ): ByteArray?

        @JvmStatic
        private external fun fogBuildDemReliefV2Native(
            sampleLatLons: DoubleArray,
            sampleElevations: ShortArray,
            bboxParams: DoubleArray,
            intOptions: IntArray,
            floatOptions: FloatArray,
            outMeta: IntArray,
        ): ByteArray?

        private const val FOG_INPUT_CELLS = 0
        private const val FOG_INPUT_EXACT = 1
        private const val FOG_INPUT_MASK = 2
        private const val FOG_INPUT_GRID = 3

        @JvmStatic
        private external fun fogInvalidateInputNative(handle: Long, input: Int)

        @JvmStatic
        private external fun fogUnionCreateNative(defaultStyle: Int): Long

        @JvmStatic
        private external fun fogUnionDestroyNative(handle: Long)

        @JvmStatic
        private external fun fogUnionSetStyleNative(handle: Long, style: Int): Int

        @JvmStatic
        private external fun fogUnionSetMaxFacetsNative(handle: Long, maxFacets: Int): Int

        @JvmStatic
        private external fun fogUnionSetCellsNative(
            handle: Long,
            cellIds: LongArray,
            res7Parents: LongArray,
            res8Parents: LongArray,
            latDeg: DoubleArray,
            lonDeg: DoubleArray,
        ): Int

        @JvmStatic
        private external fun fogUnionSetPrivacyCirclesNative(
            handle: Long,
            circlesLatLonRadius: DoubleArray,
        ): Int

        @JvmStatic
        private external fun fogUnionBuildNative(
            handle: Long,
            minLat: Double,
            maxLat: Double,
            minLon: Double,
            maxLon: Double,
            zoom: Double,
            lodOverride: Int,
            includeRings: Boolean,
            outMeta: LongArray,
        ): ByteArray?

        @JvmStatic
        private external fun fogUnionBuildExactPolygonsNative(
            handle: Long,
            vertexLatsDeg: DoubleArray,
            vertexLonsDeg: DoubleArray,
            cellVertexOffsets: IntArray,
            cellCount: Int,
            viewportOpt: DoubleArray?,
            includeRings: Boolean,
            outMeta: LongArray,
        ): ByteArray?

        @JvmStatic
        private external fun fogUnionBuildAmphitheaterNative(
            handle: Long,
            minLat: Double,
            maxLat: Double,
            minLon: Double,
            maxLon: Double,
            zoom: Double,
            lodOverride: Int,
            insetMacroM: Double,
            insetUpperM: Double,
            outMeta: LongArray,
        ): ByteArray?

        @JvmStatic
        private external fun nativeWorldRouterCreate(maxOpenFiles: Int): Long

        @JvmStatic
        private external fun nativeWorldRouterDestroy(handle: Long)

        @JvmStatic
        private external fun nativeWorldRouterSetPacks(
            handle: Long,
            packIds: Array<String>,
            paths: Array<String>,
            bboxesFlat: DoubleArray,
            priorities: IntArray,
            flags: ByteArray,
            outGeneration: LongArray,
        ): Int

        @JvmStatic
        private external fun nativeWorldRouterGetTile(
            handle: Long,
            z: Int,
            x: Int,
            y: Int,
            outMeta: LongArray,
        ): ByteArray?

        @JvmStatic
        private external fun nativeWorldRouterGeneration(handle: Long): Long

        @JvmStatic
        private external fun nativeWorldRouterOpenFdCount(handle: Long): Int

        @JvmStatic
        private external fun fogVolumetricSdfAbiVersionNative(): Int

        @JvmStatic
        private external fun fogVolumetricDissolveWidthMetersNative(zoom: Double): Double

        @JvmStatic
        private external fun fogBuildVolumetricNoise3dRgba8Native(
            sizePx: Int,
            seed: Int,
        ): ByteArray?

        @JvmStatic
        private external fun fogSdfSessionCreateNative(): Long

        @JvmStatic
        private external fun fogSdfSessionDestroyNative(handle: Long)

        @JvmStatic
        private external fun fogUnionSetH3CellsNative(handle: Long, ids: LongArray): Int

        @JvmStatic
        private external fun fogSdfPairNative(
            session: Long, source: Long, operation: Int, cellId: Long, scalars: DoubleArray?,
            projection: DoubleArray?, options: IntArray?, bounds: DoubleArray?, doubles: DoubleArray, longs: LongArray,
        ): ByteArray?

        @JvmStatic
        private external fun fogSdfBuildViewportR16fNative(
            sdfHandle: Long,
            unionHandle: Long,
            scalarParams: DoubleArray,
            nearClippedProjOpt: DoubleArray?,
            intOptions: IntArray,
            frustumBBoxOpt: DoubleArray?,
            outDoubleMeta: DoubleArray,
            outLongMeta: LongArray,
        ): ShortArray?

        @JvmStatic
        private external fun fogSdfPatchUnlockedHexR16fNative(
            sdfHandle: Long,
            unionHandle: Long,
            centerLatDeg: Double,
            centerLonDeg: Double,
            vertexLatsOpt: DoubleArray?,
            vertexLonsOpt: DoubleArray?,
            outDoubleMeta: DoubleArray,
            outLongMeta: LongArray,
        ): ShortArray?

        @JvmStatic
        private external fun fogComputeVolumetricFrameUniformsNative(
            sdfMetaOpt: DoubleArray?,
            cameraScalars: DoubleArray,
            nearClippedProjOpt: DoubleArray?,
            unlockAnimsOpt: DoubleArray?,
            themeFloats: FloatArray,
            themeInts: IntArray,
            outUniformFloats: FloatArray,
        ): Int

        @JvmStatic
        private external fun fogVolumetricThemeInitDefaultNative(
            paletteCode: Int,
            outThemeFloats: FloatArray,
            outThemeInts: IntArray,
        )
    }
}
