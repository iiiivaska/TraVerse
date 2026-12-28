# ADR-003: Local Storage, 1Hz WAL GPS, Provenance, `Privacy Zone` & Clean-Room Imports

- **Status**: Accepted *(Native owner module synced to `packages/ride-recording-core` per [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md))*
- **Date**: `2026-12-06` *(Synced `2026-12-07` via [#43](https://github.com/iiiivaska/TraVerse/issues/43))*
- **Driving Issue**: [#28](https://github.com/iiiivaska/TraVerse/issues/28) (native SDK split synced via [#43](https://github.com/iiiivaska/TraVerse/issues/43))
- **Founder Decisions**: `D-47 A` (Clean-room C++20 FIT/GPX/TCX parser + minimal manual `.zip` Atlas Backup/Restore in `v1.0`), `D-16`, `D-18`–`D-25`
- **Specs & Inputs**: [`00-product-spec.md`](../product/00-product-spec.md) (§7.2), [`02-features-and-mvp-scope.md`](../product/02-features-and-mvp-scope.md) (§5–§6), [`04-constraints-and-risks.md`](../product/04-constraints-and-risks.md) (§2, `T-1`, `T-7`, §5), [`activity-imports-api-tos.md`](../research/tech/activity-imports-api-tos.md)
- **Verified `context7` Libraries (`2026-12-06`)**: `/websites/sqldelight_github_io_sqldelight`, `/uber/h3` (see [`docs/agents/toolbox.md`](../agents/toolbox.md))

---

## 1. Context

In a zero-backend, local-first cycling atlas, local storage and data ingestion carry the highest trust and legal stakes in the entire product:
1. **Zero Silent GPS Loss (`T-1`)**: A single lost 2-hour `Ride` permanently destroys trust. Default OS SQLite modes, 5-second batched commits, strict iOS file encryption while locked, and aggressive Android OEM background killers can all silently lose data.
2. **Apple App Review Guideline 5.1.3 (HealthKit PHI)**: Apple prohibits storing personal health information (PHI) in iCloud (`5.1.3(ii)`) and prohibits sending HealthKit data to analytics/crash-reporting brokers (`5.1.3(i)`). Simultaneously, excluding *all* user data from device backup without a manual backup path guarantees permanent loss of a `Rider`'s multi-year `Territory` on phone replacement.
3. **FIT Parser Licensing & Untrusted File Security (`D-47 A`)**: The official Garmin FIT SDK is proprietary (30-day revocable, non-OSI), and third-party Rust crates such as `fitparse-rs` embed tables generated from Garmin's `Profile.xlsx`. Furthermore, parsing untrusted `.fit`/`.gpx`/`.tcx`/`.zip` archives in C++ without fuzzing and decompression caps invites crashes, OOM, or path traversal.
4. **Home-Address De-Anonymization (`Privacy Zone`)**: Naive point deletion inside a circle leaks the home address via straight connecting chords and circle-center geometry.

---

## 2. Decision

### 2.1 Dual-Database Apple 5.1.3 Isolation, File Protection & `v1.0` Manual Atlas Backup (`D-47 A`)

We split local persistence into strictly isolated storage roots managed by `packages/storage` (KMP **SQLDelight 2.x** with `verifyMigrations.set(true)` and `schemaOutputDirectory` fixtures checked in CI):

| Storage Root | Contents | iOS Backup & Protection Policy | Android Backup Policy |
| --- | --- | --- | --- |
| `Application Support/TraVerseMain/` (`main.sqlite`) | `NATIVE_GPS` & `FILE_IMPORT_*` `Ride`s, `track_blob`s, `ride_hex_set`s, `Bike`s, `Privacy Zone`s, local preferences, `Entitlements` grace metadata | **Backup eligible** (standard iOS device backup) · **`NSFileProtectionCompleteUntilFirstUserAuthentication`** | Included in standard backup (`dataExtractionRules`) up to quota |
| `Application Support/TraVerseHealthKit/` (`hk.sqlite`) | `APPLE_HEALTHKIT` `Ride`s, HK-derived `track_blob`s, HK-only `ride_hex_set`s & HK-only `Hex`es | **`URLResourceValues.isExcludedFromBackup = true` set on the DIRECTORY** · **`NSFileProtectionCompleteUntilFirstUserAuthentication`** | N/A (iOS only) |
| `Application Support/TraVerseRegionPacks/` | Versioned `Region Pack` directories (`basemap.pmtiles`, `active_tiles_<sha256[:12]>.tar`, `hex_index.bin.zst`, `relief.pmtiles`) | **`isExcludedFromBackup = true` on DIRECTORY** *(NEVER `Caches/` — iOS evicts `Caches/` under disk pressure)* | **Explicitly excluded** via `dataExtractionRules` (`cloud-backup` & `device-transfer`) so packs never blow Android's 25 MB Auto Backup quota |
| `Application Support/TraVerseCaches/` | Deterministic rebuildable merged `unlocked_hexes` materialized cache | **`isExcludedFromBackup = true` on DIRECTORY** | **Explicitly excluded** via `dataExtractionRules` |

**Critical Operational Rules**:
1. **Directory-Level Exclusion**: Setting `isExcludedFromBackup = true` on the *directory* ensures SQLite sidecars (`hk.sqlite-wal`, `hk.sqlite-shm`) and atomic `rename()` replacements automatically inherit backup exclusion without losing file-level extended attributes.
2. **Locked-Screen Write Durability**: Explicitly assigning `NSFileProtectionCompleteUntilFirstUserAuthentication` (never `NSFileProtectionComplete`) on `TraVerseMain/` and `TraVerseHealthKit/` guarantees 1Hz WAL writes survive pocket recording while the iPhone screen is locked. Verified by an automated locked-screen write + DB reopen test.
3. **Atomic Snapshot Hygiene**: Execute `PRAGMA wal_checkpoint(TRUNCATE)` whenever the app transitions to background (outside active recording writes) so OS device backups never capture a mismatched main DB + `-wal` pair.
4. **Minimal Manual Atlas Backup/Restore in `v1.0` (`D-47 A`)**: Settings exposes one-tap **Export Atlas Backup (`.zip`)** and **Restore Atlas Backup (`.zip`)** via iOS Files / Share Sheet and Android SAF (`Storage Access Framework`). The archive exports strictly from `main.sqlite` (`NATIVE_GPS` + `FILE_IMPORT_*` `Ride`s, `Track`s, `Bike`s, `Privacy Zone`s, `provenance`) and **NEVER** includes `hk.sqlite` or HK-only `Hex`es (HealthKit PHI cannot leak into a user's iCloud Drive; on a new iPhone, HealthKit rides re-import in 1 tap from Apple Health).

### 2.2 Schema, `UUIDv7`, `Provenance` & Compact `ride_hex_set` Blobs

1. **Global Offline IDs (`UUIDv7`)**: All primary entities (`rider_id`, `ride_id`, `bike_id`, `privacy_zone_id`, reserved `maintenance_schedule_id`) use time-ordered `UUIDv7` generated offline for zero-collision Post-MVP cloud sync.
2. **Binary Format Versioning**: Every binary blob (`track_blob`, binary WAL frames, `ride_hex_set`, `ride_res7_set`) begins with a **1-byte format version header** (plus a `h3_library_version` byte on `ride_hex_set`, because Uber H3 v4 `gridPathCells` explicitly documents that path ties are not guaranteed identical across H3 versions). Planned `Route`s are stored as **encoded polylines**, never Valhalla graph edge IDs.
3. **`Ride.provenance` Contract**:
   - `source_provider`: `NATIVE_GPS` | `APPLE_HEALTHKIT` | `FILE_IMPORT_FIT` | `FILE_IMPORT_GPX` | `FILE_IMPORT_TCX` *(reserved Post-MVP: `GARMIN_CONNECT_API`, `WAHOO_CLOUD_API`, `HAMMERHEAD_API`, `COROS_PARTNER_API`, `ANDROID_HEALTH_CONNECT`)*.
   - `device_manufacturer`, `device_model`, `external_source_id`, `integrity_flag` (`CLEAN` | `TRIMMED_MOTORIZED` | `USER_OVERRIDDEN_DESCENT`), `social_visibility_eligible` (`true` for `NATIVE_GPS` & `FILE_IMPORT_*`; **`false` by default for `APPLE_HEALTHKIT`**), `imported_at`.
4. **Per-Ride `ride_hex_set` Blobs + Rebuildable `unlocked_hexes` Cache**:
   - Each `Ride` stores compact `ride_hex_set` (sorted H3 Res 10 cells, delta-varint + zstd, `~2–8 KB`/ride) and `ride_res7_set` (parent Res 7 filter index, `< 200 B`). Raw `.fit`/`.gpx`/`.tcx`/`.zip` files are discarded after import; compact 1Hz `track_blob` (`~25 KB`/ride) is retained.
   - `unlocked_hexes` (`h3_res10`, `provenance_bitmask`, `first_unlocked_at`) is a **deterministic rebuildable materialized cache** in `TraVerseCaches/` (combining `main.sqlite` + `ATTACH`ed `hk.sqlite` at read/rebuild time).
   - **Deletion & Source Revocation**: Deleting a `Ride` or revoking HealthKit decodes only that ride's `ride_hex_set`, queries intersecting rides via `ride_res7_set`, recomputes `provenance_bitmask` / `first_unlocked_at` for affected `Hex`es (milliseconds to seconds), and drops unsupported `Hex`es.
   - **HealthKit Graduation Rule**: A `Hex` backed *only* by `APPLE_HEALTHKIT` lives solely in `hk.sqlite` (and the excluded rebuildable cache). The moment a non-HK `Ride` (`NATIVE_GPS` or `FILE_IMPORT_*`) also unlocks that `Hex`, its `has_native_or_file_witness` bit is backed by `main.sqlite`, automatically promoting it to backup-eligible and `social_visibility_eligible`.
   - **CI Integrity Invariant**: Automated test asserts `rebuild_unlocked_hexes(all_ride_hex_sets) == live_unlocked_hexes` across add, deduplicate, delete, and HK-revoke sequences.

### 2.3 Confirmed 1Hz Durable WAL GPS Recording (`T-1`)

We explicitly **reject** 5-second buffered SQLite commits (a process kill destroys up to 5 seconds of unconfirmed points). Instead, `packages/ride-recording-core` implements a **confirmed 1Hz binary append-only WAL** (with mandatory `N-1` format backward-read compatibility decoupled from SDK SemVer per [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §2.3) isolated from SQLite import and `packages/offline-routing-core` routing locks:

1. **Durability Contract**: Every accepted 1Hz GPS fix is appended as a versioned, CRC32-framed record to `active_ride_<uuidv7>.wal` and **`fsync()`'d immediately** (or `SQLite synchronous=FULL` dedicated recording connection) **before** the fix is acknowledged to the UI as recorded. Every confirmed point survives process crash, Jetsam, or power loss.
2. **Idempotent Finalization & Clean Gap Recovery**:
   - Re-running crash recovery or finalization on the same `ride_id` produces **exactly one `Ride`** (idempotent on `ride_id`).
   - **Android 14/15 OEM Kill Resilience**: `FOREGROUND_SERVICE_TYPE_LOCATION` can only be started from foreground; if an OEM battery killer stops the process without callback, it cannot auto-restart in background. On next launch, WAL recovery preserves the downtime cleanly as a **separate `Track` segment** (never drawing a straight line across the gap) and notifies the `Rider` honestly.
   - **iOS Lifecycle**: Uses `CLBackgroundActivitySession` on iOS `17+` alongside background location updates, and documents honest lock/force-quit recovery UX on iOS `16.4–16.7`.
   - **I/O & Memory Isolation**: GPS WAL appends never contend with bulk ZIP imports or `Valhalla` routing. When the app moves to background **without active turn-by-turn navigation**, the `Valhalla` actor (`packages/offline-routing-core`, `tv_route_actor_close()`) and its `mmap` handle are **unloaded immediately** with zero lock contention against active 1Hz WAL `fsync()` to minimize iOS Jetsam risk.

### 2.4 Segment Anti-Cheat, Multi-Source Deduplication & Clean-Room Parsers (`D-47 A`, `T-7`)

1. **Single C++20 Segment Anti-Cheat State Machine (`packages/ride-recording-core`)**:
   - Applied identically to live recording and `Activity Import`.
   - Consumes **SRTM/DEM elevation lookup via a generic C11 callback (`tv_rec_elevation_fn`)** supplied by the host from `hex_index.bin.zst` (keeping `packages/ride-recording-core` decoupled from `Region Pack` schemas while never relying on noisy GPS altitude or barometer alone) to compute true road grade so fast paved descents (`> 45 km/h` downhill) are not falsely quarantined as motorized.
   - Thresholds (`04-constraints-and-risks.md` §2.1): sustained `> 45–50 km/h` flat/uphill for `> 25 s` or `> 75 km/h` anywhere → segment marked `suspected_motorized` (does not reveal `Fog of War` / `Hex` until post-ride user override `USER_OVERRIDDEN_DESCENT`); e-bike `≤ 45 km/h` passes cleanly; gaps `< 300 m` at `≤ 45 km/h` interpolate via H3 `gridPathCells`; jumps `> 300–500 m` or `> 90 km/h` break segment without interpolation; stationary drift (`horizontalAccuracy > 40 m` or `< 15 m` radius cluster at ~0 speed) discarded.
2. **Multi-Source Deduplication & HealthKit Rules**:
   - **Step 1 (Self-Write Filter)**: Immediately skip any `HKWorkout` whose `HKSourceRevision.source.bundleIdentifier` matches TraVerse (prevents self-duplication once `v1.1` write-back ships).
   - **Step 2 (Candidate Generation)**: Match on `(start_time ± 60s, start_h3_res8, distance ± 3%)` **OR** **`> 50%` temporal overlap** (catches partial dead-battery rides and staggered Garmin + phone starts).
   - **Step 3 (Geometry Confirmation)**: Confirm overlapping H3 Res 10 `Hex` intersection (`≥ 60%` of shorter `Ride`) before merging so two independent rides on the same afternoon are never destroyed. Preserve source identity and upgrade priority (`NATIVE_GPS > FILE_IMPORT_FIT > APPLE_HEALTHKIT > FILE_IMPORT_GPX/TCX`) without double-counting `Bike` distance.
   - **Opaque HealthKit Reads & Explicit Deletion**: Because Apple hides HealthKit read denials as empty results and throws `HKErrorDatabaseInaccessible` while locked, background `HKObserverQuery` always finishes `completionHandler()` and defers reads until `protectedDataDidBecomeAvailableNotification`. Settings provides an explicit **"Delete local HealthKit data"** action that purges `hk.sqlite` and rebuilds `unlocked_hexes`.
3. **Clean-Room C++20 FIT / GPX / TCX & Streaming Bulk ZIP Parser (`D-47 A`)**:
   - **Clean-Room Licensing**: Written from scratch in `C++20` inside `packages/ride-recording-core` from the public FIT binary protocol specification (header, definition messages, data messages, compressed timestamp headers, developer data fields, multi-session records, semicircle lat/lon `deg = raw * 180.0 / 2^31`) — **ZERO Garmin FIT SDK code and ZERO `fitparse-rs` / Garmin `Profile.xlsx` generated tables**. Extracts strictly cycling coordinates, timestamps, sport type, and `File Id` manufacturer/product strings (dropping heart-rate/power/cadence per Non-Goals).
   - **Guided Bulk ZIP (Strava / Garmin / Wahoo)**: Streams strictly `activities/*.fit[.gz]|.gpx[.gz]|.tcx[.gz]` and `activities.csv` (`Bike` name & ride title), discarding all platform social artifacts in memory (Strava ToS §19 compliant — manual user archive download only). Persists **idempotent per-activity resume checkpoints** keyed by `(archive_hash, entry_path)` so interrupted 1,000-ride imports resume cleanly without duplicates.
   - **Hardened Untrusted-Input Guards (Mandatory CI Blockers)**:
     - **`libFuzzer + ASan/UBSan`** fuzz targets in CI for FIT, GPX, TCX, GZIP, and ZIP parsers.
     - **Zip/Gzip Bomb Caps**: max compression ratio (`≤ 100:1`), max single-entry uncompressed size (`≤ 64 MB`), max total stream uncompressed bytes (`≤ 2 GB`), max archive entry count (`≤ 25,000`).
     - **Path Traversal Guard**: reject any archive entry containing `..`, leading `/`, backslash traversal, or symlinks (entries are parsed strictly in-memory via streaming descriptors — never extracted to filesystem).
     - **Resource & JNI Safety**: per-file memory cap (`≤ 32 MB`) and parse timeout (`≤ 5 s`); on Android, open `content://` URIs via `ContentResolver.openFileDescriptor(uri, "r")` and pass integer `pfd.fd` into C++ via `pread` inside `.use {}` (`android-jni-security` — zero raw path TOCTOU).

### 2.5 `Privacy Zone` Geometric Clipping & Telemetry `Redactor`

1. **`Privacy Zone` Hardened Threat Model**:
   - **Minimum Radius**: **`500 m`** minimum for Home zones (options: `500 m` default / `1 km` / `1.5 km`).
   - **Persisted Deterministic `jitter`**: Center offset generated once at zone creation and persisted in `main.sqlite` so repeated exports cannot average out the jitter.
   - **Geometric Circle-Intersection Clipping + Separate `<trkseg>`**: Do **not** merely drop points inside the circle (which leaves straight lines cutting across the home!). Compute exact segment-circle intersection points on **every entry and exit** — including mid-`Ride` passes through the zone — and emit a **new `<trkseg>`** on every exit.
   - **Per-Export Random Extra Trim (`50–150 m`)**: Apply an additional random `50–150 m` trim along the `Track` outside the circle boundary per export so an attacker cannot fit a circle to clipped endpoints and reconstruct the zone center.
   - **Unified Mask Across All Outputs**: `Privacy Zone` policy (`500 m` minimum, persisted `jitter`, Pro → Free preservation) lives in `packages/domain-core`, calling `packages/ride-recording-core`'s neutral `tv_rec_clip_circles(...)` with an injected CSPRNG/test seed to produce **one unified masked snapshot** per share/export operation across `Hex` export, `Fog of War` corridor rendering on shared Atlas postcards (rendered via an isolated offscreen renderer, never reusing the personal live `R8` cache — [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §2.2), `.gpx` export of completed `Ride`s, and future Post-MVP `Friend`/`Group Ride` payloads (enabled by default; personal planned `Route` export to the `Rider`'s own bike computer leaves start unclipped).
   - **Pro → Free Preservation**: Existing `Privacy Zone`s are **NEVER** disabled on subscription downgrade (`ADR-004`).
2. **Single Telemetry `Redactor` (`Apple 5.1.3(i)` & Home-GPS Protection)**:
   - Every log sink, crash reporter breadcrumb/payload (e.g., Sentry), and analytics event passes through one canonical `Redactor` in `platform-adapters` that strips all latitude/longitude pairs, H3 cell IDs, file paths containing user names, and all HealthKit metadata (`0` PHI / `0` GPS in external telemetry).

---

## 3. Dual-Storage, Import & Privacy Pipeline

```mermaid
flowchart TD
    subgraph IN["Data Sources"]
        GPS["1Hz Native GPS (CoreLocation / Android FGS)"]
        HK["Apple HealthKit (iOS Read-Only, Locked-Safe)"]
        FILES["FIT / GPX / TCX / Guided Bulk ZIP (FD Stream)"]
    end

    subgraph REC["packages/ride-recording-core (C++20 / C11 tv_rec_*, ZERO Valhalla)"]
        WAL["1Hz fsync'd Binary WAL (N-1 Reader, Crash & OEM-Kill Safe)"]
        PARSE["Clean-Room Parsers (libFuzzer + Bomb/Path Caps)"]
        AC["Segment Anti-Cheat (DEM Callback) + H3 v4 Codec + Circle Clip"]
    end

    subgraph STOR["packages/storage (SQLDelight 2.x, CompleteUntilFirstUserAuthentication)"]
        MAIN["TraVerseMain/main.sqlite (Backup-Eligible + v1.0 .zip Atlas Backup)"]
        HKDB["TraVerseHealthKit/hk.sqlite (Dir isExcludedFromBackup=true)"]
        CACHE["TraVerseCaches/unlocked_hexes (Rebuildable Cache, Dir Excluded)"]
    end

    subgraph OUT["Protected Outputs"]
        PZ["Privacy Zone Engine (Jitter + Circle Clip + <trkseg> + 50-150m Trim)"]
        RED["Telemetry Redactor (0 lat/lon, 0 HealthKit PHI)"]
    end

    GPS --> WAL --> AC
    FILES --> PARSE --> AC
    HK --> AC

    AC -->|NATIVE_GPS & FILE_IMPORT_*| MAIN
    AC -->|APPLE_HEALTHKIT only| HKDB
    MAIN --> CACHE
    HKDB --> CACHE

    MAIN --> PZ
    CACHE --> PZ
    MAIN -.->|No GPS / No PII| RED
    HKDB -.->|Blocked: 0 PHI| RED
```

---

## 4. Consequences

- **Positive**: Eliminates silent GPS loss (`T-1`), fully complies with Apple 5.1.3(i)–(ii) without sacrificing user data recovery (`D-47 A` `v1.0` manual `.zip` backup), removes all Garmin FIT SDK / `Profile.xlsx` legal exposure, defends C++ parsers via CI fuzzing, and closes geometric home-address leakage.
- **Trade-offs Accepted**: Dual SQLite databases (`main.sqlite` + `hk.sqlite`) add slight query/rebuild coordination in `packages/storage`, cleanly encapsulated behind `StoragePort` and verified by the CI full-rebuild equivalence test. Clean-room C++20 FIT parsing requires comprehensive fixture coverage (Garmin/Wahoo/Hammerhead/Zwift/Strava test corpus + fuzzing) during Walking Skeleton.

---

## 5. Addendum (`2026-12-28`, Founder Decision Item 62 — Option B): Apple Health On-Device Visual Export Boundary

To serve Apple Watch / Apple Health cyclists without weakening any `Apple 5.1.3(i)–(ii)` boundary, we codify a strict separation between **prohibited storage/raw-data/third-party disclosure** and **explicit user-initiated, privacy-masked, zero-biometric on-device visual rendering**:

1. **Unchanged Hard Red Lines (Fail-Closed)**:
   - `Application Support/TraVerseHealthKit/hk.sqlite` remains physically isolated with directory-level `URLResourceValues.isExcludedFromBackup = true` (zero iCloud Backup).
   - Manual `.zip` Atlas Backup strictly excludes `hk.sqlite` (0 bytes of HK data).
   - `main.sqlite` (`rides`, `saved_routes`, share-safe `unlocked_hexes`) stays 100% HK-free (`repeatRideAsRoute` remains blocked for `APPLE_HEALTHKIT`).
   - Raw `.gpx` export of `APPLE_HEALTHKIT` rides remains strictly blocked (prevents raw workout GPS/timestamps from entering iCloud Drive).
   - Sentry EU, RevenueCat, analytics, crash logs, and `Redactor` remain 100% HK-free.
   - All export planners (`TimeLapseVideoExportPlanner`, `AtlasTimeLapseEngine`, `TraVerseUiStore`, `RideDetailView`) remain **fail-closed by default** (`includeHealthKitVisualsOnDevice == false` / `allowOnDeviceHealthVisualExport == false`).
2. **Permitted Explicit Opt-In On-Device Visual Export**:
   - Only after an explicit per-session user opt-in (toggle **«Включить поездки из Apple Health»** or confirmation sheet disclosing local-only rendering, zero biometrics, and Privacy Zone masking), iOS may render a `9:16` Postcard PNG (Time-Lapse, Ride Detail, or Territory Milestone) or `9:16` Time-Lapse MP4 locally on-device.
   - Every opted-in visual export MUST enforce: **0 network requests**, **0 third-party SDKs**, **0 biometrics or HealthKit workout identifiers**, **mandatory `Privacy Zone` masking** (including post-mask Web-Mercator camera framing and compositor clipping regardless of local preview toggles), ephemeral output strictly inside `Caches/TraVerseShareTemp/` (`isExcludedFromBackup = true`, never `Documents`/iCloud) deleted immediately on `UIActivityViewController` completion, and honest `NSHealthShareUsageDescription` + App Review Notes (`docs/product/gtm/store-readiness-v1.md` §4.1).
