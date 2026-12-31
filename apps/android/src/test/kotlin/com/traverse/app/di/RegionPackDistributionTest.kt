package com.traverse.app.di

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RegionPackDistributionTest {

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun buildManifestBytes(
        packId: String = "ru-mow-moscow-center",
        basemap: ByteArray,
        routing: ByteArray,
        hexIndex: ByteArray,
        routingFilename: String = "routing.tar",
    ): ByteArray {
        val json = """
            {
              "schema_version": 1,
              "pack_id": "$packId",
              "artifacts": {
                "basemap_pmtiles": {
                  "filename": "basemap.pmtiles",
                  "bytes": ${basemap.size},
                  "sha256": "${sha256Hex(basemap)}"
                },
                "routing_tar": {
                  "filename": "$routingFilename",
                  "bytes": ${routing.size},
                  "sha256": "${sha256Hex(routing)}"
                },
                "hex_index_bin_zst": {
                  "filename": "hex_index.bin.zst",
                  "bytes": ${hexIndex.size},
                  "sha256": "${sha256Hex(hexIndex)}"
                }
              }
            }
        """.trimIndent()
        return json.toByteArray(Charsets.UTF_8)
    }

    private fun buildCatalogBytes(
        packId: String = "ru-mow-moscow-center",
        manifestPath: String = "packs/ru-mow-moscow-center/2026.12.01/manifest.json",
        manifestBytes: ByteArray,
        totalBytes: Long,
    ): ByteArray {
        val json = """
            {
              "schema_version": 1,
              "generated_at": "2026-12-08T19:00:00Z",
              "packs": [
                {
                  "pack_id": "$packId",
                  "display_name": "Moscow Center",
                  "bbox": {
                    "min_lon": 37.5,
                    "min_lat": 55.5,
                    "max_lon": 37.75,
                    "max_lat": 55.75
                  },
                  "total_bytes": $totalBytes,
                  "hex_count": 157,
                  "manifest_path": "$manifestPath",
                  "manifest_sha256": "${sha256Hex(manifestBytes)}",
                  "epoch": "moscow-2026-12"
                }
              ]
            }
        """.trimIndent()
        return json.toByteArray(Charsets.UTF_8)
    }

    @Test
    fun catalogOnlyBicycleIndexCommitsWithPackAndCannotLeakThroughResume() = runTest {
        val root = Files.createTempDirectory("tvba-install").toFile()
        val id = "ru-mow-moscow-center"
        val base = "https://cdn.traverse.test"
        val tar = "shared graph".toByteArray()
        val legacy = buildManifestBytes(basemap = tar, routing = tar, hexIndex = tar)
        val index = File(root, "$id/routing.tar.tvba")
        fun body(marker: Byte) = ByteArray(216).also {
            "TVBA0001".toByteArray().copyInto(it)
            it.fill(marker, 64, 96)
            MessageDigest.getInstance("SHA-256").digest(tar).copyInto(it, 96)
        }
        fun manifest(
            data: ByteArray,
            source: Byte = data[64],
            filename: String = "routing.tar.tvba",
            length: Int = data.size,
        ): ByteArray {
            val fingerprint = sha256Hex(data)
            return legacy.decodeToString().replace(
                "\"artifacts\": {",
                """
                "graph_epoch_id": "moscow-2026-12", "epoch_fingerprint_sha256": "$fingerprint",
                "artifacts": {
                  "routing_tvba": {"filename":"$filename", "bytes":$length,
                    "sha256":"${sha256Hex(data)}", "epoch_fingerprint_sha256":"$fingerprint",
                    "osm_snapshot_sha256":"${"%02x".format(source).repeat(32)}"},
                """.trimIndent(),
            ).toByteArray()
        }
        suspend fun install(doc: ByteArray, data: ByteArray?, pin: ByteArray? = doc) {
            val requested = mutableListOf<String>()
            val transport = RegionPackHttpTransport { url, _ ->
                val name = url.substringAfterLast('/')
                requested += name
                val payload = when (name) {
                    "catalog.json" -> buildCatalogBytes(manifestBytes = checkNotNull(pin), totalBytes = 1024L)
                    "manifest.json" -> doc
                    "routing.tar.tvba" -> data
                    else -> tar
                }
                RegionPackHttpResponse(if (payload == null) 404 else 200, url, emptyMap(), ByteArrayInputStream(payload ?: byteArrayOf()))
            }
            var total = 0L
            val adapter = AndroidRegionPackDownloadAdapter(
                root, sources = if (pin == null) mapOf(id to base) else emptyMap(),
                catalogClient = RegionPackCatalogClient(baseUrl = base, cacheFile = File(root, ".catalog"), transport = transport),
                transport = transport, onByteProgress = { _, size -> total = size },
            )
            val result = adapter.resumeDownload(id)
            val included = pin != null && !doc.contentEquals(legacy)
            assertEquals(included, "routing.tar.tvba" in requested)
            assertEquals(3L * tar.size + (if (included) 216 else 0), total)
            assertEquals(total + doc.size, result.installedMetadata?.sizeBytes)
        }
        try {
            val clean = body(1)
            val wet = body(2)
            fun assertCommitted(doc: ByteArray, expected: ByteArray?) {
                val dir = File(root, id)
                assertContentEquals(doc, File(dir, "manifest.json").readBytes())
                for (file in listOf("routing.tar", "basemap.pmtiles", "hex_index.bin.zst")) {
                    assertContentEquals(tar, File(dir, file).readBytes())
                }
                if (expected == null) assertFalse(index.exists()) else assertContentEquals(expected, index.readBytes())
            }
            suspend fun reject(doc: ByteArray, data: ByteArray?, pin: ByteArray = doc, reason: String) {
                val failure = assertFailsWith<IOException> { install(doc, data, pin) }
                assertTrue(failure.message.orEmpty().contains(reason), "Expected $reason, got ${failure.message}")
                assertCommitted(manifest(clean), clean)
            }
            install(manifest(clean), clean)
            assertCommitted(manifest(clean), clean)
            reject(manifest(wet), wet, manifest(clean), "Manifest SHA-256 mismatch")
            reject(manifest(wet), clean, reason = "SHA-256 verification failed")
            reject(manifest(wet, 1), wet, reason = "Staged bicycle index")
            reject(manifest(wet, filename = "other.tvba"), wet, reason = "Unsafe or invalid artifact descriptor")
            reject(manifest(wet, length = 159), wet, reason = "Invalid bicycle index binding")
            reject(manifest(wet, length = wet.size - 1), wet, reason = "exceeded declared byte length")
            reject(manifest(wet), null, reason = "HTTP status 404")
            install(manifest(wet), wet)
            assertCommitted(manifest(wet), wet)
            install(legacy, null)
            assertCommitted(legacy, null)
            val partial = File(root, ".partial-${sha256Hex(manifest(clean))}").apply { mkdirs() }
            File(partial, index.name).writeBytes(clean)
            install(manifest(clean), null, pin = null)
            assertCommitted(manifest(clean), null)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun catalogClientCachesValidCatalogFallsBackOfflineAndEnforcesHttpsInProd() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-catalog").toFile()
        try {
            val cacheFile = File(tempRoot, ".catalog-cache.json")
            val manifest = buildManifestBytes(
                basemap = "bm".toByteArray(),
                routing = "rt".toByteArray(),
                hexIndex = "hx".toByteArray(),
            )
            val catalogBytes = buildCatalogBytes(manifestBytes = manifest, totalBytes = 1024L)
            val offline = AtomicBoolean(false)

            val transport = RegionPackHttpTransport { url, _ ->
                if (offline.get()) throw IOException("Network offline")
                RegionPackHttpResponse(
                    statusCode = 200,
                    finalUrl = url,
                    headers = emptyMap(),
                    bodyStream = ByteArrayInputStream(catalogBytes),
                )
            }

            val client = RegionPackCatalogClient(
                baseUrl = "https://cdn.traverse.test",
                cacheFile = cacheFile,
                transport = transport,
            )
            val fetched = client.fetchCatalog()
            assertEquals(1, fetched.schemaVersion)
            assertEquals("ru-mow-moscow-center", fetched.packs.single().packId)
            assertTrue(cacheFile.isFile)

            offline.set(true)
            val fallback = client.fetchCatalog()
            assertEquals(fetched, fallback)

            // Production rejects http://
            val insecureClient = RegionPackCatalogClient(
                baseUrl = "http://127.0.0.1:8080",
                cacheFile = File(tempRoot, ".insecure-cache.json"),
                transport = transport,
                allowInsecureLoopbackForTesting = false,
            )
            assertFailsWith<RegionPackCatalogException> { insecureClient.fetchCatalog() }

            // Config resolver accepts https and rejects http in prod
            assertEquals(
                "https://cdn.traverse.test/v1",
                RegionPackCatalogClient.resolveConfiguredBaseUrl(
                    env = mapOf(RegionPackCatalogClient.CDN_URL_ENV_KEY to "https://cdn.traverse.test/v1"),
                ),
            )
            assertNull(
                RegionPackCatalogClient.resolveConfiguredBaseUrl(
                    env = mapOf(RegionPackCatalogClient.CDN_URL_ENV_KEY to "http://cdn.traverse.test"),
                ),
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun catalogClientRejectsPathTraversalWithoutWritingCache() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-catalog-bad").toFile()
        try {
            val cacheFile = File(tempRoot, ".catalog-cache.json")
            val manifest = buildManifestBytes(
                basemap = "bm".toByteArray(),
                routing = "rt".toByteArray(),
                hexIndex = "hx".toByteArray(),
            )
            val badCatalog = buildCatalogBytes(
                packId = "../main.sqlite",
                manifestPath = "../secret/manifest.json",
                manifestBytes = manifest,
                totalBytes = 1024L,
            )
            val client = RegionPackCatalogClient(
                baseUrl = "https://cdn.traverse.test",
                cacheFile = cacheFile,
                transport = RegionPackHttpTransport { url, _ ->
                    RegionPackHttpResponse(200, url, emptyMap(), ByteArrayInputStream(badCatalog))
                },
            )
            assertFailsWith<RegionPackCatalogException> { client.fetchCatalog() }
            assertFalse(cacheFile.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun localHttpServerEndToEndWithRangeResumeAndCorruptV2UpdatePreservesV1() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-http-e2e").toFile()
        val packsRoot = File(tempRoot, "region_packs")
        val basemapV1 = ByteArray(1024) { 0x11 }
        val routingV1 = ByteArray(8192) { ((it * 7) % 251).toByte() }
        val hexV1 = ByteArray(512) { 0x22 }
        val manifestV1 = buildManifestBytes(basemap = basemapV1, routing = routingV1, hexIndex = hexV1)
        val catalogV1 = buildCatalogBytes(
            manifestBytes = manifestV1,
            totalBytes = (basemapV1.size + routingV1.size + hexV1.size + manifestV1.size).toLong(),
        )

        val server = LocalTestHttpServer(
            routes = mutableMapOf(
                "/catalog.json" to catalogV1,
                "/packs/ru-mow-moscow-center/2026.12.01/manifest.json" to manifestV1,
                "/packs/ru-mow-moscow-center/2026.12.01/basemap.pmtiles" to basemapV1,
                "/packs/ru-mow-moscow-center/2026.12.01/routing.tar" to routingV1,
                "/packs/ru-mow-moscow-center/2026.12.01/hex_index.bin.zst" to hexV1,
            ),
            dropFirstPath = "/packs/ru-mow-moscow-center/2026.12.01/routing.tar",
            dropAfterBytes = 2048,
        )
        try {
            val baseUrl = "http://127.0.0.1:${server.port}"
            val catalogClient = RegionPackCatalogClient(
                baseUrl = baseUrl,
                cacheFile = File(packsRoot, ".catalog-cache.json"),
                allowInsecureLoopbackForTesting = true,
            )
            val progressValues = CopyOnWriteArrayList<Double>()
            val adapter = AndroidRegionPackDownloadAdapter(
                root = packsRoot,
                catalogClient = catalogClient,
                allowInsecureLoopbackForTesting = true,
                onProgress = { progressValues.add(it) },
            )

            // First attempt drops mid-stream after 2048 bytes of routing.tar
            assertFailsWith<IOException> {
                adapter.resumeDownload("ru-mow-moscow-center")
            }

            // Second attempt resumes with Range: bytes=2048- and atomically installs v1
            val installed = adapter.resumeDownload("ru-mow-moscow-center")
            assertTrue(installed.isComplete)
            assertEquals(1.0, installed.progressFraction)
            assertTrue(server.observedRangeHeaders.contains("bytes=2048-"))
            assertTrue(progressValues.isNotEmpty())

            val installedDir = File(packsRoot, "ru-mow-moscow-center")
            assertContentEquals(routingV1, File(installedDir, "routing.tar").readBytes())
            assertContentEquals(basemapV1, File(installedDir, "basemap.pmtiles").readBytes())
            assertContentEquals(hexV1, File(installedDir, "hex_index.bin.zst").readBytes())

            // Bug Hypothesis #2: corrupt SHA-256 during v2 update MUST leave installed v1 completely intact
            val basemapV2 = "v2-basemap".toByteArray()
            val routingV2 = "v2-routing-valid".toByteArray()
            val hexV2 = "v2-hex".toByteArray()
            val manifestV2 = buildManifestBytes(basemap = basemapV2, routing = routingV2, hexIndex = hexV2)
            val catalogV2 = buildCatalogBytes(
                manifestPath = "packs/ru-mow-moscow-center/2026.12.02/manifest.json",
                manifestBytes = manifestV2,
                totalBytes = (basemapV2.size + routingV2.size + hexV2.size + manifestV2.size).toLong(),
            )
            server.routes["/catalog.json"] = catalogV2
            server.routes["/packs/ru-mow-moscow-center/2026.12.02/manifest.json"] = manifestV2
            server.routes["/packs/ru-mow-moscow-center/2026.12.02/basemap.pmtiles"] = basemapV2
            server.routes["/packs/ru-mow-moscow-center/2026.12.02/routing.tar"] = "CORRUPTED-BYTES!".toByteArray()
            server.routes["/packs/ru-mow-moscow-center/2026.12.02/hex_index.bin.zst"] = hexV2

            assertFailsWith<CorruptRegionPackException> {
                adapter.resumeDownload("ru-mow-moscow-center")
            }
            assertContentEquals(routingV1, File(installedDir, "routing.tar").readBytes())
            assertContentEquals(basemapV1, File(installedDir, "basemap.pmtiles").readBytes())
        } finally {
            server.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun rejectsMaliciousPackIdAndAbsoluteFilenameBeforeAnyFilesystemOperations() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-traversal").toFile()
        try {
            val neverCreatedRoot = File(tempRoot, "never-created")
            val badFilenameManifest = buildManifestBytes(
                basemap = "bm".toByteArray(),
                routing = "rt".toByteArray(),
                hexIndex = "hx".toByteArray(),
                routingFilename = "/etc/passwd",
            )
            val adapter = AndroidRegionPackDownloadAdapter(
                root = neverCreatedRoot,
                sources = mapOf(
                    "../main.sqlite" to "https://cdn.traverse.test/packs/evil",
                    "ru-mow-moscow-center" to "https://cdn.traverse.test/packs/bad-manifest",
                ),
                transport = RegionPackHttpTransport { url, _ ->
                    RegionPackHttpResponse(200, url, emptyMap(), ByteArrayInputStream(badFilenameManifest))
                },
            )

            // Bug Hypothesis #1a: ../main.sqlite rejected before creating root
            assertFailsWith<CorruptRegionPackException> {
                adapter.resumeDownload("../main.sqlite")
            }
            assertFalse(neverCreatedRoot.exists())

            // Bug Hypothesis #1b: absolute filename in manifest.json rejected before creating root
            assertFailsWith<CorruptRegionPackException> {
                adapter.resumeDownload("ru-mow-moscow-center")
            }
            assertFalse(neverCreatedRoot.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun enforcesWalReserveEnospcAndSerializesConcurrentDownloads() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-enospc").toFile()
        try {
            val packsRoot = File(tempRoot, "region_packs")
            val payload = ByteArray(4096) { 7 }
            val manifestA = buildManifestBytes(packId = "pack-a", basemap = payload, routing = payload, hexIndex = payload)
            val manifestB = buildManifestBytes(packId = "pack-b", basemap = payload, routing = payload, hexIndex = payload)

            val transport = RegionPackHttpTransport { url, _ ->
                val body = when {
                    url.endsWith("/pack-a/manifest.json") -> manifestA
                    url.endsWith("/pack-b/manifest.json") -> manifestB
                    else -> payload
                }
                RegionPackHttpResponse(200, url, emptyMap(), ByteArrayInputStream(body))
            }

            val indexBlocks = (payload.size.toLong() / 512L + 31L) / 32L
            val onePackBudget = AndroidRegionPackDownloadAdapter.WAL_RESERVE_BYTES +
                manifestA.size.toLong() +
                payload.size.toLong() +
                (1L + indexBlocks) * 512L +
                3L * payload.size.toLong()

            // Strict ENOSPC when 1 byte short of WAL reserve + pack budget
            val tightAdapter = AndroidRegionPackDownloadAdapter(
                root = File(tempRoot, "tight"),
                sources = mapOf("pack-a" to "https://cdn.traverse.test/pack-a"),
                transport = transport,
                availableCapacity = { onePackBudget - 1L },
            )
            assertFailsWith<InsufficientDiskSpaceException> {
                tightAdapter.resumeDownload("pack-a")
            }

            // Bug Hypothesis #3: parallel downloads serialize so they never double-budget free space
            val packFootprint = 3L * payload.size.toLong() + manifestA.size.toLong()
            val initialCapacity = onePackBudget + 1024L
            val concurrentAdapter = AndroidRegionPackDownloadAdapter(
                root = packsRoot,
                sources = mapOf(
                    "pack-a" to "https://cdn.traverse.test/pack-a",
                    "pack-b" to "https://cdn.traverse.test/pack-b",
                ),
                transport = transport,
                availableCapacity = { root ->
                    val usedA = if (File(root, "pack-a").exists()) packFootprint else 0L
                    val usedB = if (File(root, "pack-b").exists()) packFootprint else 0L
                    initialCapacity - usedA - usedB
                },
            )

            val outcomes = listOf(
                async { runCatching { concurrentAdapter.resumeDownload("pack-a") } },
                async { runCatching { concurrentAdapter.resumeDownload("pack-b") } },
            ).awaitAll()

            assertEquals(1, outcomes.count { it.isSuccess })
            assertEquals(1, outcomes.count { it.exceptionOrNull() is InsufficientDiskSpaceException })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun androidBackupRulesExcludeRegionPacksByStrictStorageAllowlist() {
        for (rel in listOf("src/main/res/xml/backup_rules.xml", "src/main/res/xml/data_extraction_rules.xml")) {
            val xmlFile = listOf(File(rel), File("apps/android/$rel")).firstOrNull { it.isFile }
                ?: error("Missing $rel")
            val root = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(xmlFile)
                .documentElement
            val sections = if (root.tagName == "full-backup-content") {
                listOf(root)
            } else {
                listOf("cloud-backup", "device-transfer").map { root.getElementsByTagName(it).item(0) }
            }
            for (section in sections) {
                val rules = (0 until section.childNodes.length)
                    .map { section.childNodes.item(it) }
                    .filterIsInstance<org.w3c.dom.Element>()
                val includes = rules.filter { it.tagName == "include" }
                assertTrue(includes.isNotEmpty(), "Expected explicit allowlist include in $rel")
                for (inc in includes) {
                    val path = inc.getAttribute("path")
                    assertEquals("file", inc.getAttribute("domain"))
                    assertEquals("storage/", path, "Only storage/ may be backed up; region_packs/ must stay excluded")
                    assertFalse(path.contains("region_packs"))
                }
            }
        }
    }

    @Test
    fun httpTransportRejectsHttpsToHttpDowngradeRedirect() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-redirect").toFile()
        val server = LocalTestHttpServer(routes = mutableMapOf("/catalog.json" to "{}".toByteArray()))
        try {
            // Simulate a transport returning an http:// finalUrl when prod mode requires https://
            val client = RegionPackCatalogClient(
                baseUrl = "https://cdn.traverse.test",
                cacheFile = File(tempRoot, ".catalog-cache.json"),
                allowInsecureLoopbackForTesting = false,
                transport = RegionPackHttpTransport { _, _ ->
                    RegionPackHttpResponse(
                        statusCode = 200,
                        finalUrl = "http://127.0.0.1:${server.port}/catalog.json",
                        headers = emptyMap(),
                        bodyStream = ByteArrayInputStream("{}".toByteArray()),
                    )
                },
            )
            assertFailsWith<RegionPackCatalogException> { client.fetchCatalog() }
        } finally {
            server.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun oversizedArtifactDeletesCorruptPartFileAndMidBodyCatalogReadFallsBackToCache() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-round1-regressions").toFile()
        try {
            val packsRoot = File(tempRoot, "region_packs")
            val cacheFile = File(packsRoot, ".catalog-cache.json")
            val basemap = ByteArray(256) { 0x11 }
            val routing = ByteArray(512) { 0x22 }
            val hexIndex = ByteArray(128) { 0x33 }
            val manifest = buildManifestBytes(basemap = basemap, routing = routing, hexIndex = hexIndex)
            val catalogBytes = buildCatalogBytes(
                manifestBytes = manifest,
                totalBytes = (basemap.size + routing.size + hexIndex.size + manifest.size).toLong(),
            )

            // 1. Mid-body IOException during catalog read falls back to valid offline cache (#10)
            val failMidBody = AtomicBoolean(false)
            val catalogClient = RegionPackCatalogClient(
                baseUrl = "https://cdn.traverse.test",
                cacheFile = cacheFile,
                transport = RegionPackHttpTransport { url, _ ->
                    val stream = if (!failMidBody.get()) {
                        ByteArrayInputStream(catalogBytes)
                    } else {
                        object : java.io.InputStream() {
                            private var readOnce = false
                            override fun read(): Int {
                                if (!readOnce) {
                                    readOnce = true
                                    return '{'.code
                                }
                                throw IOException("Connection reset mid-body")
                            }
                        }
                    }
                    RegionPackHttpResponse(200, url, emptyMap(), stream)
                },
            )
            val initial = catalogClient.fetchCatalog()
            failMidBody.set(true)
            val fallback = catalogClient.fetchCatalog()
            assertEquals(initial, fallback)

            // 2. Concurrent fetchCatalog calls write cache atomically via unique temp files (#6)
            failMidBody.set(false)
            val concurrentCatalogs = (1..8).map {
                async { catalogClient.fetchCatalog() }
            }.awaitAll()
            assertTrue(concurrentCatalogs.all { it == initial })

            // 3. Oversized artifact stream deletes corrupt .part file so retry starts clean from byte 0 (#5)
            val routingAttempts = AtomicInteger(0)
            val observedRanges = CopyOnWriteArrayList<String>()
            val adapter = AndroidRegionPackDownloadAdapter(
                root = packsRoot,
                sources = mapOf("ru-mow-moscow-center" to "https://cdn.traverse.test/packs/moscow"),
                transport = RegionPackHttpTransport { url, headers ->
                    headers["Range"]?.let { observedRanges.add(it) }
                    val body = when {
                        url.endsWith("/manifest.json") -> manifest
                        url.endsWith("/basemap.pmtiles") -> basemap
                        url.endsWith("/hex_index.bin.zst") -> hexIndex
                        url.endsWith("/routing.tar") -> {
                            if (routingAttempts.incrementAndGet() == 1) {
                                routing + ByteArray(64) { 0x7F }
                            } else {
                                routing
                            }
                        }
                        else -> ByteArray(0)
                    }
                    RegionPackHttpResponse(200, url, emptyMap(), ByteArrayInputStream(body))
                },
            )
            assertFailsWith<CorruptRegionPackException> {
                adapter.resumeDownload("ru-mow-moscow-center")
            }
            val stageDir = File(packsRoot, ".partial-${sha256Hex(manifest)}")
            assertFalse(File(stageDir, "routing.tar.part").exists(), "Oversized .part file must be deleted")

            val recovered = adapter.resumeDownload("ru-mow-moscow-center")
            assertTrue(recovered.isComplete)
            assertTrue(observedRanges.isEmpty(), "Retry after deleted oversized .part must not send Range header")
            assertContentEquals(routing, File(File(packsRoot, "ru-mow-moscow-center"), "routing.tar").readBytes())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun cancelledDownloadCleansUpInFlightJobUnderNonCancellableSoRetrySucceeds() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-cancel-cleanup").toFile()
        try {
            val packsRoot = File(tempRoot, "region_packs")
            val payload = ByteArray(256) { 0x44 }
            val manifest = buildManifestBytes(basemap = payload, routing = payload, hexIndex = payload)
            val enteredTransport = java.util.concurrent.CountDownLatch(1)
            val releaseFirst = java.util.concurrent.CountDownLatch(1)
            val attemptCounter = AtomicInteger(0)

            val adapter = AndroidRegionPackDownloadAdapter(
                root = packsRoot,
                sources = mapOf("ru-mow-moscow-center" to "https://cdn.traverse.test/packs/moscow"),
                transport = RegionPackHttpTransport { url, _ ->
                    if (url.endsWith("/manifest.json") && attemptCounter.incrementAndGet() == 1) {
                        enteredTransport.countDown()
                        releaseFirst.await(2, java.util.concurrent.TimeUnit.SECONDS)
                        throw IOException("Cancelled first attempt")
                    }
                    val body = if (url.endsWith("/manifest.json")) manifest else payload
                    RegionPackHttpResponse(200, url, emptyMap(), ByteArrayInputStream(body))
                },
            )

            val screenScope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default,
            )
            try {
                val firstJob = screenScope.async { adapter.resumeDownload("ru-mow-moscow-center") }
                assertTrue(enteredTransport.await(2, java.util.concurrent.TimeUnit.SECONDS))
                firstJob.cancel()
                releaseFirst.countDown()
                firstJob.join()
            } finally {
                screenScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            }

            val retried = adapter.resumeDownload("ru-mow-moscow-center")
            assertTrue(retried.isComplete)
            assertContentEquals(payload, File(File(packsRoot, "ru-mow-moscow-center"), "routing.tar").readBytes())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun httpTransportHandlesEmpty404WithoutApi33NullInputStream() {
        val server = LocalTestHttpServer(routes = mutableMapOf())
        try {
            val transport = HttpUrlConnectionRegionPackTransport(allowInsecureLoopbackForTesting = true)
            transport.openGet("http://127.0.0.1:${server.port}/missing", emptyMap()).use { resp ->
                assertEquals(404, resp.statusCode)
                assertEquals(0, resp.bodyStream.readBytes().size)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun buildConfigCdnUrlFallbackOverridesAndManifestLauncherResourcesAreValid() {
        val defaultR2 = "https://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev"
        val configuredBuildUrl = com.traverse.app.BuildConfig.TRAVERSE_REGION_PACK_CDN_URL
        assertTrue(
            RegionPackPathValidator.isAllowedRemoteUrl(configuredBuildUrl, allowInsecureLoopbackForTesting = false),
            "BuildConfig.TRAVERSE_REGION_PACK_CDN_URL must be a valid HTTPS URL",
        )

        assertEquals(
            configuredBuildUrl.trim(),
            RegionPackCatalogClient.resolveConfiguredBaseUrl(
                explicitUrl = null,
                systemProperty = null,
                env = emptyMap(),
                metadataUrl = null,
                buildConfigUrl = configuredBuildUrl,
            ),
        )
        assertEquals(
            defaultR2,
            RegionPackCatalogClient.resolveConfiguredBaseUrl(
                explicitUrl = null,
                systemProperty = null,
                env = emptyMap(),
                metadataUrl = null,
                buildConfigUrl = defaultR2,
            ),
        )
        assertEquals(
            "https://cdn.traverse.bike",
            RegionPackCatalogClient.resolveConfiguredBaseUrl(
                explicitUrl = "https://cdn.traverse.bike",
                systemProperty = null,
                env = emptyMap(),
                metadataUrl = "https://meta.traverse.test",
                buildConfigUrl = defaultR2,
            ),
        )
        assertEquals(
            "https://meta.traverse.test",
            RegionPackCatalogClient.resolveConfiguredBaseUrl(
                explicitUrl = null,
                systemProperty = null,
                env = emptyMap(),
                metadataUrl = "https://meta.traverse.test",
                buildConfigUrl = defaultR2,
            ),
        )
        assertNull(
            RegionPackCatalogClient.resolveConfiguredBaseUrl(
                explicitUrl = "http://cdn.traverse.bike",
                systemProperty = null,
                env = emptyMap(),
                metadataUrl = defaultR2,
                buildConfigUrl = defaultR2,
            ),
        )
        assertNull(
            RegionPackCatalogClient.resolveConfiguredBaseUrl(
                explicitUrl = null,
                systemProperty = null,
                env = emptyMap(),
                metadataUrl = null,
                buildConfigUrl = "http://insecure.r2.dev",
            ),
        )

        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("apps/android/src/main/AndroidManifest.xml"),
        ).firstOrNull { it.isFile } ?: error("Missing AndroidManifest.xml")
        val manifestText = manifestFile.readText()
        assertTrue(manifestText.contains("android:name=\"TRAVERSE_REGION_PACK_CDN_URL\""))
        assertTrue(manifestText.contains("android:value=\"\${traverseRegionPackCdnUrl}\""))
        assertTrue(manifestText.contains("android:icon=\"@mipmap/ic_launcher\""))
        assertTrue(manifestText.contains("android:roundIcon=\"@mipmap/ic_launcher_round\""))

        val xmlFactory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        for (rel in listOf(
            "src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
            "src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml",
            "src/main/res/drawable/ic_launcher_background.xml",
            "src/main/res/drawable/ic_launcher_foreground.xml",
        )) {
            val resFile = listOf(File(rel), File("apps/android/$rel")).firstOrNull { it.isFile }
                ?: error("Missing launcher resource $rel")
            val doc = xmlFactory.newDocumentBuilder().parse(resFile)
            assertNotNull(doc.documentElement)
        }
    }
}

private class LocalTestHttpServer(
    val routes: MutableMap<String, ByteArray>,
    private val dropFirstPath: String? = null,
    private val dropAfterBytes: Int = 0,
) : AutoCloseable {
    private val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val port: Int = serverSocket.localPort
    val observedRangeHeaders = CopyOnWriteArrayList<String>()
    private val running = AtomicBoolean(true)
    private val dropCount = AtomicInteger(0)

    private val acceptThread = thread(isDaemon = true, name = "test-region-pack-http") {
        while (running.get()) {
            val client = try {
                serverSocket.accept()
            } catch (_: IOException) {
                break
            }
            thread(isDaemon = true) { handle(client) }
        }
    }

    private fun handle(socket: Socket) {
        socket.use { sock ->
            val reader = sock.getInputStream().bufferedReader(Charsets.US_ASCII)
            val requestLine = reader.readLine() ?: return
            val path = requestLine.split(" ").getOrNull(1) ?: return
            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(':').trim()
                }
            }
            if (rangeHeader != null) {
                observedRangeHeaders.add(rangeHeader)
            }
            val out = sock.getOutputStream()
            val payload = routes[path]
            if (payload == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }
            if (path == dropFirstPath && dropCount.compareAndSet(0, 1)) {
                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(payload, 0, minOf(dropAfterBytes, payload.size))
                out.flush()
                return
            }
            if (rangeHeader != null && rangeHeader.startsWith("bytes=") && rangeHeader.endsWith("-")) {
                val start = rangeHeader.removePrefix("bytes=").removeSuffix("-").toIntOrNull()
                if (start != null && start in 0 until payload.size) {
                    val len = payload.size - start
                    val header = "HTTP/1.1 206 Partial Content\r\n" +
                        "Content-Range: bytes $start-${payload.size - 1}/${payload.size}\r\n" +
                        "Content-Length: $len\r\nConnection: close\r\n\r\n"
                    out.write(header.toByteArray())
                    out.write(payload, start, len)
                    out.flush()
                    return
                }
            }
            out.write("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(payload)
            out.flush()
        }
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket.close() }
        acceptThread.join(1000)
    }
}
