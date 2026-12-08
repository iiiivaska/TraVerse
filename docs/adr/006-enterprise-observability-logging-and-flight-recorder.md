# ADR-006: Enterprise Observability, Agent-Debuggable Structured Logging & Flight Recorder

- **Status**: Accepted *(Founder Decision `D-63 A`; Dual-Model Architecture Advisory Council verified — Claude Opus 5.5 `medium` + ChatGPT Astra 6.2 `high`, both `APPROVE WITH CHANGES`, all `[P0]`/`[P1]` resolved)*
- **Date**: `2026-12-07`
- **Driving Issue**: [#82](https://github.com/iiiivaska/TraVerse/issues/82) (Part of [#42](https://github.com/iiiivaska/TraVerse/issues/42))
- **Founder Decisions**:
  - **`D-63 A` (`2026-12-07`)**: Adopt a zero-coupling, offline-first enterprise observability architecture combining (1) independent prefixed C11 POD logging contracts across Layer-0 native SDKs, (2) a lock-free Vyukov MPSC Flight Recorder with unified monotonic clocks and zero idle wakeups, (3) a two-echelon structural **Allowlist Privacy Firewall** enforcing `ADR-003` and `Apple 5.1.3(i)`, (4) Agent-Debuggable JSONL `v=1` + `scripts/inspect-logs.py` + single-binary runtime environment detection, (5) **Sentry EU (`de.sentry.io`, strict allowlist)** + **Apple `MetricKit`** behind a thin L2 port, (6) an optional Phase 2 Beta `1–2 MiB` `mmap` WARN+ black box, and (7) mandatory CI **Gate 9** (Privacy Canary & Physical Acceptance Gate).
- **Amends / Extends**:
  - [`ADR-001`](./001-mobile-stack-and-modular-workspace.md) (§5 SSOT Ownership Table & §6.1 Split Versioned C11 ABIs): adds optional prefixed C11 log registration and static event-name decoders (`tv_rec_log_*`, `tv_route_log_*`, `tv_fog_log_*`) while preserving `L0 → ∅` acyclicity and the exact exported-symbol allowlist (`tv_rec_* | tv_route_* | tv_fog_*`).
  - [`ADR-003`](./003-local-storage-wal-gps-provenance-and-imports.md) (§2.5 Telemetry `Redactor`): upgrades the single-layer `Redactor` into a two-echelon **Allowlist Privacy Firewall** (structural write-time drop + `TraVerseRedactor` defense-in-depth), defines total diagnostic disk caps honoring the `150 MiB` WAL safety reserve, and strictly separates redacted Diagnostic `.zip` exports from `Atlas Backup` (`.zip`).
  - [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) (§2–§3 Layer-0 SDKs & `B1-split` GLES, §6 Mandatory CI Enforcement Gates): specifies zero-coupling C11 logging across all 4 autonomous SDKs, numeric-only diagnostics across `libtraverse_mapfog_gl.so`, and adds **Gate 9 (Observability Privacy & Physical Acceptance Gate)**.
- **Specs & Inputs**: [`00-product-spec.md`](../product/00-product-spec.md) (§7.3), [`04-constraints-and-risks.md`](../product/04-constraints-and-risks.md) (`T-1`, `T-4`, `T-5`, §5), [`ADR-001`](./001-mobile-stack-and-modular-workspace.md)–[`ADR-005`](./005-split-push-sdk-repos-and-design-system.md), [`CONTEXT.md`](../../CONTEXT.md), [`SECURITY.md`](../../SECURITY.md)

---

## 1. Context

TraVerse `v1.0` runs 100% locally on iOS (`16.4+`) and Android (`API 28+`) with zero custom backend servers, combining 1Hz `fsync()`-backed GPS WAL recording (`packages/ride-recording-core`), on-device C++20 `Valhalla` routing (`packages/offline-routing-core`), a 60fps custom GPU `Fog of War` shader (`packages/map-fog-engine`), and dual-database Apple 5.1.3 storage (`packages/storage`).

Without an enterprise observability architecture defined before Track 2.8 implementation, five concrete hazards threaten both reliability and store approval:

1. **Silent Field Failures & Unreproducible `T-1` / `T-4` / `E-1` Bugs**: Android OEM battery killers terminating background `Ride` recording without callbacks, iOS Jetsam terminations under `Valhalla` + `MapLibre` memory pressure, cross-pack `Valhalla` error `171` failures, and `Fog of War` frame drops cannot be diagnosed from unindexed console text alone — especially by AI coding agents (`Antigravity`, `Codex`, `Claude`) operating in Simulator/Emulator/TestFlight loops.
2. **Layer-0 Split-Push Coupling Hazard (`ADR-005` Gate 1)**: Introducing a shared logging SDK or passing C++ `std::string` / `const char*` pointers across `packages/ride-recording-core`, `packages/offline-routing-core`, `packages/map-fog-engine`, and Android's isolated `libtraverse_mapfog_gl.so` (`B1-split`) would violate `L0 → ∅` autonomy, risk ABI/STL crashes, and introduce hot-path heap allocations.
3. **Android NDK `beforeSend` Bypass & Multi-Encoding Geo/PHI Leakage (`ADR-003`, Apple 5.1.3)**: Relying solely on a managed-layer Sentry `beforeSend` hook fails catastrophically on native crashes — Android NDK **`inproc`** crash handling serializes scope tags/breadcrumbs directly from C/C++ without invoking Kotlin `beforeSend`. Furthermore, raw `crashpad`/`minidump` stack dumps contain `double lat/lon` registers, `Region Pack` IDs reveal Coarse Location, and Apple HealthKit `HKWorkout` counts/durations/distances violate Apple App Review Guideline `5.1.3(i)`.
4. **Hot-Path Contention, Battery Drain (`T-5`) & iOS Jetsam**: Blocking mutexes, synchronous `FATAL` disk flushes on WAL/Valhalla/60fps threads, 250–500 ms background timer wakeups, unthrottled GPS-loss error storms in tunnels, or unguarded `mmap` sparse files (`SIGBUS` on `ENOSPC`) directly degrade `T-1`, `T-4`, and `T-5`.
5. **Single-Binary TestFlight vs. Production Drift**: App Store Release and TestFlight execute the identical compiled binary (and Play Internal Testing vs. Production share release signing), rendering `#if DEBUG`-only observability splits blind during beta field tests.

---

## 2. End-to-End Observability Architecture

```mermaid
flowchart TB
    subgraph L0["Layer 0: 4 Autonomous Split-Push SDKs (Zero Inter-SDK Coupling)"]
        REC["ride-recording-core\ntv_rec_log_* POD callback\n(per-channel atomic level)"]
        RTE["offline-routing-core\ntv_route_log_* POD callback\n+ Valhalla midgard clamp (ERROR)"]
        FOG["map-fog-engine / fog-prep\ntv_fog_log_* POD callback\n+ MapLibre Log clamp (ERROR)"]
        GL["Android B1-split GLES\nlibtraverse_mapfog_gl.so\n(Numeric POD codes only, 0 strings)"]
        DS["design-system\nMinimal / deferred enum sink\n(Off in Release)"]
    end

    subgraph L1L4["Layers 1-4: KMP Core & Native Apps"]
        KMP["domain-core / storage (main, hk, backup) / presentation-core"]
        APPS["apps/ios (SwiftUI, MetricKit, KMP UnhandledHook)\napps/android (Compose, ApplicationExitInfo API 30+, R8 strip)"]
    end

    subgraph HUB["packages/platform-adapters (Layer 2): TraVerse Observability Hub"]
        RL["Producer-Side Rate Limiter\n(Per event_id tunnel storm guard)"]
        RING["Lock-Free Vyukov MPSC Ring Buffer\n(CLOCK_BOOTTIME / mach_continuous_time,\ndrop-and-count, 0 sync flush)"]
        DRAIN["Threshold & Lifecycle Drainer\n(0 idle 250-500ms timers)"]
        JSONL["Debug / Sim Rotated JSONL v1\n(8-16 MiB ring + local disk)"]
        MMAP["Phase 2 Beta Optional 1-2 MiB mmap\nWARN+ Black Box (Preallocated + CRC,\nisExcludedFromBackup=true)"]
        FW["Echelon 1: Structural Allowlist Catalog\n(Drops GEO/PHI/PATH & free text at write time;\ncore.storage.hk = status codes only)"]
        RED["Echelon 2: TraVerseRedactor\n(Multi-encoding geo/H3/path/HK scrubber)"]
        DZIP["1-Tap Redacted Diagnostic .zip\n(Strictly separate from Atlas Backup)"]
    end

    subgraph REMOTE["Remote Backends (D-63 A, Ride-Deferred Non-Fatal Flush)"]
        PORT["TelemetryBackendPort (Thin L2 Port\nfor Gate 9 Fake Transport & GlitchTip path)"]
        SENTRY["Sentry EU (de.sentry.io)\nStrict Allowlist: Crashes, NDK inproc,\nANR, App Hang, Watchdog (0 minidump/PII)"]
        MK["Apple MetricKit\n(24h Crash/Hang/Battery/Jetsam Diagnostics)"]
    end

    CLI["AI-Agent CLI: scripts/inspect-logs.py\n(simctl | adb | Diagnostic .zip | Sentry EU API)"]

    REC & RTE & FOG & GL & DS --> RL
    KMP & APPS --> RL
    RL --> RING --> DRAIN
    DRAIN -->|"Debug / Simulator"| JSONL
    DRAIN -.->|"Phase 2 Beta (WARN+)"| MMAP
    DRAIN --> FW --> RED
    RED --> DZIP
    RED --> PORT
    PORT --> SENTRY
    APPS -->|"Filtered via Allowlist"| MK --> PORT

    JSONL -.-> CLI
    DZIP -.-> CLI
    SENTRY -.-> CLI
```

---

## 3. Zero-Coupling Layer-0 SDK C11 Log Contract

Per [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §2–§3 and Gate 1 (`L0 → ∅`), no Layer-0 SDK may import a shared logging library, depend on a sibling SDK, or leak TraVerse domain identifiers (`Quest`, `Bike`, `Achievement`, `TraVersePro`, `Rider`, `Friend`, `Group Ride`).

### 3.1 Independent Prefixed C11 POD Contracts (`tv_rec_*`, `tv_route_*`, `tv_fog_*`)

Each C++20 Layer-0 SDK (`packages/ride-recording-core`, `packages/offline-routing-core`, `packages/map-fog-engine/fog-prep`) declares its **own prefixed C11 logging types and functions** directly inside its canonical public header (`tv_rec_core.h`, `tv_route_core.h`, `tv_fog_core.h`) — zero shared `#ifdef`-guarded structs across SDKs, zero `const char*` borrowed pointers, and zero `kv_json` string formatting on the hot path.

Canonical contract (shown for `tv_rec_*`; `tv_route_*` and `tv_fog_*` mirror the exact layout with their own prefixes and `TV_ROUTE_API` / `TV_FOG_API` visibility macros):

```c
#define TV_REC_LOG_ABI_VERSION  1u
#define TV_REC_LOG_DICT_VERSION 1u
#define TV_REC_LOG_MAX_KV       6u /* Fixed 4-6 scalar KV slots; zero heap allocation */

typedef enum tv_rec_log_level_t {
    TV_REC_LOG_TRACE = 0,
    TV_REC_LOG_DEBUG = 1,
    TV_REC_LOG_INFO  = 2,
    TV_REC_LOG_WARN  = 3,
    TV_REC_LOG_ERROR = 4,
    TV_REC_LOG_FATAL = 5,
    TV_REC_LOG_OFF   = 6
} tv_rec_log_level_t;

typedef enum tv_rec_log_kv_type_t {
    TV_REC_KV_NONE     = 0,
    TV_REC_KV_I64      = 1,
    TV_REC_KV_U64      = 2,
    TV_REC_KV_F64      = 3,
    TV_REC_KV_BOOL     = 4,
    TV_REC_KV_ENUM_U32 = 5
} tv_rec_log_kv_type_t;

typedef enum tv_rec_log_sensitivity_t {
    TV_REC_SENS_NONE = 0, /* Safe scalar metric/status code */
    TV_REC_SENS_GEO  = 1, /* Coordinates, H3 cell, distance/bbox derived from location */
    TV_REC_SENS_PHI  = 2, /* Health/biometric-adjacent signal */
    TV_REC_SENS_PATH = 3  /* Filesystem path or user-named resource hash */
} tv_rec_log_sensitivity_t;

typedef struct tv_rec_log_kv_t {
    uint16_t key_id;      /* Static dictionary key ID; never raw string pointer */
    uint8_t  type;        /* tv_rec_log_kv_type_t */
    uint8_t  sensitivity; /* tv_rec_log_sensitivity_t */
    uint32_t reserved;    /* Explicit padding; zero-initialized */
    union {
        int64_t  i64;
        uint64_t u64;
        double   f64;
    } value;
} tv_rec_log_kv_t;

typedef struct tv_rec_log_record_t {
    uint32_t struct_size;  /* sizeof(tv_rec_log_record_t) == 128 B (zero implicit padding) */
    uint16_t abi_version;  /* TV_REC_LOG_ABI_VERSION */
    uint16_t dict_version; /* TV_REC_LOG_DICT_VERSION */
    uint16_t channel_id;   /* Per-SDK numeric channel ID */
    uint16_t event_id;     /* Per-SDK numeric event ID (0 borrowed const char*) */
    uint8_t  level;        /* tv_rec_log_level_t */
    uint8_t  kv_count;     /* [0..TV_REC_LOG_MAX_KV] */
    uint16_t reserved;
    int32_t  status_code;  /* SDK tv_rec_status_t or OS errno */
    uint32_t tid_hash;     /* Opaque numeric thread identifier */
    uint64_t mono_ns;      /* CLOCK_BOOTTIME (Android) / mach_continuous_time (iOS) */
    tv_rec_log_kv_t kvs[TV_REC_LOG_MAX_KV];
} tv_rec_log_record_t;

typedef void (*tv_rec_log_sink_fn)(const tv_rec_log_record_t* record, void* ctx);

/* Register immutable process-lifetime sink strictly BEFORE creating any SDK handle. */
TV_REC_API tv_rec_status_t tv_rec_log_register_sink(tv_rec_log_sink_fn fn, void* ctx);

/* Atomically updates minimum emit level for a numeric channel_id. */
TV_REC_API void tv_rec_log_set_channel_level(uint16_t channel_id, tv_rec_log_level_t min_level);

/* Static string decoders backed by compile-time tables (never allocate, never return NULL). */
TV_REC_API const char* tv_rec_log_event_name(uint16_t event_id);
TV_REC_API const char* tv_rec_log_channel_name(uint16_t channel_id);
TV_REC_API const char* tv_rec_log_key_name(uint16_t key_id);
TV_REC_API uint16_t    tv_rec_log_dict_version(void);
```

**Mandatory C11 Contract Invariants**:
1. **Zero-Allocation Hot Path (`< 2 ns` When Disabled)**: Each SDK maintains a fixed array `std::atomic<uint8_t> g_channel_levels[MAX_CHANNELS]`. Emit macros check `g_channel_levels[ch].load(std::memory_order_relaxed) <= level` **before** evaluating any argument expression, sampling the monotonic clock, or constructing `tv_*_log_record_t`:
   ```cpp
   #define TV_REC_LOG_EMIT(ch, lvl, ev, status, ...)                                       \
     do {                                                                                  \
       if (::traverse::rec::detail::log_level_enabled((ch), (lvl))) [[unlikely]] {         \
         ::traverse::rec::detail::log_emit_impl((ch), (lvl), (ev), (status), __VA_ARGS__); \
       }                                                                                   \
     } while (0)
   ```
2. **One-Time Immutable Registration Before `init`**: `tv_<sdk>_log_register_sink(fn, ctx)` MUST be called once during process startup before any WAL, `Valhalla` actor, or `fog-prep` handle is created. `{fn, ctx}` is immutable for the lifetime of the process (zero reader locks, zero teardown use-after-free races). A second registration returns `TV_*_ERR_INVALID_ARG` without mutating the sink.
3. **Strict Sink Reentrancy & Non-Blocking Contract**: The host-supplied `fn` MUST be wait-free / lock-free, MUST complete in microseconds without disk/network I/O or mutex acquisition, and MUST be **non-reentrant** (never calling back into `tv_rec_*`, `tv_route_*`, or `tv_fog_*`).
4. **Static Dictionary Versioning (`dict_v`)**: Every `event_id`, `channel_id`, and `key_id` is mapped in a compile-time `constexpr` table decoded via `tv_<sdk>_log_event_name(event_id)` and stamped with `dict_version` (`dict_v`). Numeric IDs are append-only (never renumbered within a `dict_v`).

### 3.2 Policy for `packages/design-system` & Android `B1-split` GLES (`libtraverse_mapfog_gl.so`)

- **`packages/design-system` (Deferred / Minimal Policy)**: `packages/design-system` is a pure token SSOT and domain-neutral UI primitive SDK (`ADR-005` §5). It ships **zero** background threads, zero native logging libraries, and zero runtime telemetry in Phase 1 (correctness is enforced at build time via `tools/generate_tokens.py --check` and the AST zero-hardcode linter). In Phase 2, if runtime diagnostics are needed (e.g., font fallback or Reduce Transparency activation), `design-system` may expose a minimal optional Swift protocol / Kotlin functional interface accepting strictly enum codes (`off` by default in Release).
- **Android `B1-split` GLES (`libtraverse_mapfog_gl.so`)**: Per `ADR-005` §3.1, `libtraverse_mapfog_gl.so` compiles separately with NDK r28 `c++_static` to match `libmaplibre.so` (`android-sdk-opengl:13.8.0`). **Zero C++ objects, zero `std::string`, and zero `const char*` strings cross the `.so` boundary.** `libtraverse_mapfog_gl.so` emits strictly numeric POD diagnostics (`event_id`, `gl_error_code`, `frame_us`, `slot_index`, `dropped_stale_frames`) via its own minimal one-time `tv_fog_gl_log_sink_fn` registered at renderer init (or folded into the flat POD frame-stats return struct) with zero allocations on the 60fps GL thread.

### 3.3 Interception & Release Clamp of Third-Party Native Loggers

Unfiltered third-party logs inside `Valhalla` and `MapLibre Native` can spam `Logcat`/`os_log` on every route or tile fetch and accidentally emit raw coordinates or tile `z/x/y` URLs. Both are explicitly intercepted and clamped:

1. **`Valhalla` (`midgard::logging` in `packages/offline-routing-core`)**:
   - At `tv_route_actor_open()`, install a custom `valhalla::midgard::logging::Logger` factory that suppresses direct `stdout`/`stderr`/`__android_log_print` output.
   - Map `midgard` severity + known failure signatures into numeric `sdk.route.midgard` `event_id`s and `status_code`s, **discarding arbitrary free-text message strings** (which may contain request coordinates or geometry dumps).
   - **Hard Release Clamp**: Force `midgard` threshold to **`ERROR`** in Release builds (`WARN` in TestFlight / 24h Diagnostic Mode; `INFO`/`DEBUG` strictly in Debug builds).
2. **`MapLibre Native` (`MLNLoggingConfiguration` / `mbgl::Log` in `packages/map-fog-engine`)**:
   - **iOS**: Configure `MLNLoggingConfiguration.shared.loggingBlock` at map host initialization to forward strictly structural numeric event codes into `sdk.fog.maplibre` while discarding raw URLs/tile coordinates/messages, and set `loggingLevel = .error` in Release.
   - **Android**: Install `Logger.setLoggerDefinition(...)` (and native `mbgl::Log::setObserver` where exposed) routing strictly numeric error categories into `sdk.fog.maplibre`, and **hard-clamp** MapLibre verbosity to **`ERROR`** in Release builds.

---

## 4. Lock-Free Vyukov MPSC Flight Recorder, Clocks, Battery & Jetsam Budget

All Layer-0 C11 sinks, Layer 1–3 KMP channels, and Layer 4 Swift/Kotlin callers feed one canonical in-process **Flight Recorder** owned by `packages/platform-adapters` (`L2`).

### 4.1 Lock-Free Vyukov MPSC Ring Buffer Protocol

1. **Per-Slot Sequence Ownership (Dmitry Vyukov Bounded MPSC)**:
   - The ring is a fixed power-of-2 capacity array (`capacity = 2^k`) of cache-line-aligned (`alignas(64)`) fixed-size POD slots (`192 B` = `3 × 64 B` cache lines per slot: `64 B` header line holding `std::atomic<uint64_t> seq` + source metadata, followed by the `128 B` `tv_*_log_record_t`-equivalent payload; e.g., `16,384` slots = `3.0 MiB` in Release, `65,536` slots = `12.0 MiB` in Debug). Each slot's `seq` is initialized to its slot index `i`, paired with a cache-line-padded atomic `enqueue_pos` (shared by producers) and a consumer-owned `dequeue_pos`.
   - **Producer Path**: Loads `pos = enqueue_pos.load(relaxed)`, computes `int64_t diff = static_cast<int64_t>(slot.seq.load(acquire) - pos)`. If `diff == 0`, claims the slot via `enqueue_pos.compare_exchange_weak(pos, pos + 1, relaxed)`, copies the fixed `128 B` POD record into the slot (zero heap allocations), and publishes ownership via `slot.seq.store(pos + 1, release)`. If `diff > 0`, another producer claimed `pos` and the producer reloads `pos` (bounded CAS retry).
   - **Consumer Path (Single Drainer Thread)**: Checks `slot.seq.load(acquire) == dequeue_pos + 1`, reads the POD record, releases the slot via `slot.seq.store(dequeue_pos + capacity, release)`, and advances `dequeue_pos`.
2. **Overflow Policy (`drop-and-count`)**:
   - If the ring is full (`diff < 0`), the producer **NEVER spins, NEVER acquires a mutex, and NEVER blocks**. It immediately performs `dropped_count.fetch_add(1, std::memory_order_relaxed)` (plus per-channel drop counter) and returns.
   - Every drained record carries the current cumulative `dropped_count`, making ring saturation immediately visible to engineers and AI agents.
3. **Zero Synchronous Flush Invariant (Even on `FATAL`)**:
   - Critical real-time threads — **1Hz GPS WAL (`tv_rec_wal_append_fix`)**, **`Valhalla` 16 MB stack worker**, **`fog-prep` CPU culling worker**, and **60fps Metal / GLES render thread** — MUST **NEVER** execute synchronous `write()`, `fsync()`, or network sends on log emission, **even when `level == FATAL`**.
   - On `FATAL`, the record is enqueued into the lock-free ring (and in Phase 2 Beta, copied into the lock-free `mmap` WARN+ black box if enabled) without blocking, allowing OS/Sentry crash handlers to capture the crash cleanly without risking deadlocks or lost WAL frames.

### 4.2 Unified Monotonic Clocks (`CLOCK_BOOTTIME` / `mach_continuous_time`)

Wall-clock timestamps can jump backward or forward due to NTP, timezone transitions, or manual edits (`ADR-004` §2.3). To keep events from C++20, KMP, Swift, and Kotlin strictly comparable across pocket-mode sleep, **every** log record carries a nanosecond monotonic timestamp `mono_ns` from the OS sleep-inclusive boot clock:

| Platform | C++20 / Native Clock API | Managed (Kotlin / Swift) Clock API | Advances During Sleep / Doze? |
| --- | --- | --- | --- |
| **Android (`API 28+`)** | `clock_gettime(CLOCK_BOOTTIME, &ts)` | `android.os.SystemClock.elapsedRealtimeNanos()` | **Yes** (identical kernel clocksource) |
| **iOS (`16.4+`)** | `mach_continuous_time()` scaled via `mach_timebase_info` | `mach_continuous_time()` scaled via `mach_timebase_info` | **Yes** (matches `CLOCK_BOOTTIME`) |

Wall-clock `ts` (UTC ISO-8601 milliseconds) is attached by the drainer solely for human readability; `scripts/inspect-logs.py` always orders events by `(sess, mono_ns, seq)`.

### 4.3 Zero Idle Wakeups, Producer-Side Rate Limiter & Ride-Deferred Network (`T-5`)

1. **Zero 250–500 ms Periodic Polling Timers**: Periodic background wakeups prevent CPU deep sleep and violate `T-5` (`≤ 12–15%/hr` pocket battery budget). The single consumer drainer sleeps indefinitely until signaled by one of three event-driven triggers:
   - **High-Watermark Fill**: Ring occupancy crosses `75%`.
   - **Severity Escalation**: First `WARN`/`ERROR`/`FATAL` record since last drain (coalesced with a minimum debounce window so bursts do not thrash).
   - **Lifecycle / Explicit Flush**: App background transition, `Ride` start/finish, or `Rider`-initiated Diagnostic `.zip` export.
2. **Producer-Side Rate Limiter (Tunnel / Error-Storm Guard)**:
   - To prevent a GPS-signal loss in a long tunnel, repeated GL error, or bad sensor callback from flooding the ring buffer and wasting CPU, each producer checks a lightweight per-`event_id` fixed-window counter before enqueuing (default: **max `5` identical `event_id` records per `10 s` window**; `FATAL` exempt from suppression).
   - Suppressed emissions increment a per-key counter and emit a single summary KV (`suppressed_count`) on the next allowed window rollover.
3. **Ride-Deferred Non-Fatal Network Flush**:
   - While a `Ride` is actively recording, **zero** non-fatal telemetry network requests are initiated (avoiding cellular radio tail-energy wakeups in weak-signal rural/forest terrain). Non-fatal crash-free diagnostics and `MetricKit` payloads defer upload until the `Ride` finishes and normal connectivity is present. Fatal crash envelopes persist to Sentry's disk cache and upload on next app launch.

### 4.4 Memory (iOS Jetsam), Storage Quota & Phase 2 Beta `mmap` Black Box (`D-63 A`)

Memory and storage budgets are explicitly sized against `ADR-002` (`150 MiB` WAL safety reserve, `Valhalla` `+26 MiB` dirty anon) and `ADR-003` (iOS Jetsam ceiling, locked-screen durability, iCloud exclusion):

| Build / Runtime Profile | RAM Ring Buffer | Local Disk JSONL | Phase 2 `mmap` WARN+ Black Box | Steady-State Disk I/O |
| --- | --- | --- | --- | --- |
| **Debug / Simulator** | `8–16 MiB` (eager) | Rotated JSONL `v=1` (`5 × 4 MiB`, cap `20 MiB`) | Optional (for testing) | Local dev logging only |
| **Release / TestFlight (Phase 1 MVP)** | **`2–4 MiB` lazily allocated** on first emit (shrinks/clears on `didReceiveMemoryWarning` / `onTrimMemory`) | **Disabled** (`0` bytes written unless 24h Diagnostic Mode active) | **Disabled** in Phase 1 | **`0 B/s`** in normal operation |
| **Release + Phase 2 Beta `mmap` (`D-63 A`)** | **`2–4 MiB` lazy RAM ring** | **Disabled** (unless 24h Diagnostic Mode active) | **`1–2 MiB` circular `mmap` WARN+ only** | `WARN`/`ERROR`/`FATAL` slots only |

**Phase 2 Beta `1–2 MiB` `mmap` WARN+ Black Box Safety Contract (`D-63 A`)**:
1. **Storage Location & Protection**: Lives under `Application Support/TraVerseDiagnostics/blackbox.bin` with **directory-level `URLResourceValues.isExcludedFromBackup = true`** (iOS) and explicit **`dataExtractionRules` exclusion** (Android), plus **`NSFileProtectionCompleteUntilFirstUserAuthentication`** on iOS (surviving locked-screen pocket recording per `ADR-003` §2.1).
2. **Physical Preallocation & Zero-Fill (Zero `SIGBUS` on `ENOSPC`)**:
   - **iOS**: `fcntl(fd, F_PREALLOCATE, ...)` + explicit sequential write of zeroes across the full `1–2 MiB` file + `fsync(fd)` before `mmap()`.
   - **Android**: `posix_fallocate(fd, 0, size)` (with explicit zero-fill write fallback for filesystems lacking `fallocate`) + `fsync(fd)` before `mmap()`.
3. **CRC-Committed Slots**: Each fixed-size slot stores `(magic, generation_seq, record_bytes, crc32c)`. On next launch after a silent Jetsam/`SIGKILL`, the reader scans slots and recovers every CRC-valid record in `mono_ns` order while silently ignoring any torn/incomplete slot.
4. **Silent Fallback to RAM & Zero Custom Signal Handlers**: Any `ENOSPC`, permission, `fcntl`, or `mmap` failure silently falls back to the RAM ring — **never** crashing or delaying GPS WAL recording. TraVerse **NEVER** registers custom POSIX signal handlers (`SIGSEGV`/`SIGBUS`/`SIGABRT`) to flush the black box (avoiding non-async-signal-safe UB and conflict with Sentry's NDK `inproc` / Mach handlers).

**Total Diagnostic Disk Cap & Strict `Atlas Backup` Separation**:
- All diagnostic files combined (rotated JSONL, Phase 2 `mmap` black box, Sentry offline envelope cache, temporary export staging) are hard-capped at **`≤ 20 MiB`**.
- Every diagnostic file write checks available free space against **`150 MiB` (`TV_ROUTE_DEFAULT_WAL_RESERVE_BYTES`, `ADR-002` §2.3)**. If free space drops near the reserve, diagnostic caches are pruned immediately; **1Hz GPS WAL always holds absolute disk priority**.
- **Strict Separation from `Atlas Backup` (`ADR-003` §2.1)**: Diagnostic `.zip` exports contain **only** redacted JSONL diagnostics, anonymized device/OS/app build metadata, and `ApplicationExitInfo` / `MetricKit` summaries. They **NEVER** contain `main.sqlite`, `hk.sqlite`, `Track`s, `Hex`es, `Privacy Zone`s, or `Bike` data, and use a distinct UI action & filename (`traverse-diagnostics-<utc>.zip` vs. `traverse-atlas-backup-<utc>.zip`).

---

## 5. Structural Allowlist Privacy Firewall (`ADR-003` + Apple 5.1.3)

### 5.1 Two-Echelon Defense-in-Depth (Why `beforeSend` Alone Is Insufficient)

On Android, **Sentry NDK `inproc`** captures native C++ crashes directly in native code and serializes previously attached scope tags, contexts, and breadcrumbs straight to disk — **completely bypassing Kotlin `beforeSend`**. Therefore, privacy cannot be an afterthought in `beforeSend`:

1. **Echelon 1 — Structural Allowlist Drop at Write Time (Primary Hard Boundary)**:
   - Every event channel and `event_id` is governed by a compile-time **Allowlist Event Catalog** defining which `(channel_id, event_id, key_id)` tuples are eligible for remote Sentry scope/breadcrumbs/events and Diagnostic `.zip` export.
   - Any KV with `sensitivity != NONE` (`GEO`, `PHI`, `PATH`) and any free-form `message` text is **structurally dropped before writing** to Sentry's in-memory/NDK scope, breadcrumbs, or Diagnostic `.zip`. Sensitive fields never enter the Sentry SDK boundary in the first place.
   - **`core.storage.hk` (Apple App Review Guideline `5.1.3(i)`)**: Remote events emitted from `core.storage.hk` may carry **strictly opaque numeric status/error codes** (e.g., `HK_LOCKED_DEFERRED`, `HK_AUTH_EMPTY`, `HK_DB_OPEN_ERR`). **Zero** HealthKit `HKWorkout` counts, durations, distances, timestamps, source names, or derived `Hex` counts are ever emitted remotely or into Diagnostic `.zip`.
   - **Hard Ban on `crashpad` / `minidump`**: Native C++ stack frames and CPU registers in `ride-recording-core` and `offline-routing-core` actively hold WGS84 `double lat_deg` / `lon_deg` and H3 `uint64_t` values. Uploading raw stack/memory minidumps leaks `Rider` home coordinates. Only symbolic instruction-pointer stack traces (resolved server-side via CI-uploaded dSYM/NDK symbols) are permitted.
   - **Hard Ban on `Region Pack` IDs/Names & Free-Form Text (Coarse Location Protection)**: Transmitting `pack_id` or `pack_name` (e.g., `de-berlin-brandenburg`) discloses a `Rider`'s Coarse Location. Remote events emit only anonymized structural counters (`installed_pack_count`, `pack_schema_ver`, `epoch_mismatch`, `status_code`), and **never** emit `Region Pack` IDs/names, `Privacy Zone` names, `Bike` names, or arbitrary filenames.
2. **Echelon 2 — `TraVerseRedactor` (Defense-in-Depth Scrubber)**:
   - The canonical `TraVerseRedactor` (`packages/platform-adapters`, `ADR-003` §2.5) runs as a mandatory second pass on every Diagnostic `.zip` line and every managed Sentry `beforeSend` / `beforeBreadcrumb` hook, scrubbing any residual coordinate pattern (decimal WGS84, fixed-point `E7`, FIT semicircles, Web Mercator pairs, slippy `z/x/y` paths), H3 hex or decimal `uint64` IDs, encoded polylines, absolute OS filesystem paths (`/Users/...`, `/var/mobile/Containers/...`, `/data/user/0/...`), and HealthKit markers.

### 5.2 Compile-Time & Build-Time Privacy Lint Invariants

1. **Redacted `toString()` / `CustomStringConvertible` Overrides**: Every KMP and native geo/health type (`GeoPoint`, `TrackPoint`, `Track`, `H3Cell`, `PrivacyZone`, `RegionPackId`, `HealthKitWorkoutSummary`) MUST override `toString()` (Kotlin) and `CustomStringConvertible` / `CustomDebugStringConvertible` (Swift) to return a static placeholder (e.g., `"GeoPoint(<redacted>)"`), eliminating accidental coordinate leaks in exception messages or debugger logs.
2. **SwiftLint & Detekt Privacy Rules**:
   - **iOS (SwiftLint)**: Forbid `privacy: .public` interpolation of `CLLocation`, `CLLocationCoordinate2D`, `GeoPoint`, `H3Cell`, `lat`/`lon`, or `HKWorkout` identifiers in `os.Logger`, and ban raw `print()` / `NSLog()` in production targets.
   - **Android (Detekt / Android Lint)**: Forbid direct `android.util.Log.*` and `println()` calls outside `packages/platform-adapters` observability sinks.
3. **Android R8 Release Logcat Stripping**: Production `proguard-rules.pro` / `consumer-rules.pro` enforces `-assumenosideeffects` stripping `android.util.Log.v`, `Log.d`, and `Log.i` from release DEX bytecode so zero debug statements leak into device `Logcat` in production.

---

## 6. Channel Hierarchy, Agent JSONL Schema `v=1`, Runtime Profiles & CLI

### 6.1 Canonical Channel Hierarchy

| Channel Prefix | Owner Module | Layer | Remote Eligibility | Notes |
| --- | --- | --- | --- | --- |
| `sdk.rec.*` (`wal`, `parser`, `anticheat`, `h3`, `clip`) | `packages/ride-recording-core` | `L0` | Allowlisted `WARN+` & crash breadcrumbs | All `GEO`/`PATH` KVs structurally stripped |
| `sdk.route.*` (`actor`, `multipack`, `midgard`) | `packages/offline-routing-core` | `L0` | Allowlisted `WARN+` & crash breadcrumbs | `midgard` clamped to `ERROR` in Release |
| `sdk.fog.*` (`prep`, `metal`, `gles`, `maplibre`) | `packages/map-fog-engine` | `L0` | Allowlisted `WARN+` & crash breadcrumbs | `MapLibre` clamped to `ERROR` in Release; `gles` numeric-only |
| `sdk.ds.*` *(Phase 2 optional)* | `packages/design-system` | `L0` | Local Debug only | Zero logging in Phase 1; enum-only if added |
| `core.domain.*` (`quest`, `entitlements`, `privacy`, `pack`) | `packages/domain-core` | `L1` | Allowlisted `WARN+` | Zero `Region Pack` IDs or `Privacy Zone` names |
| `core.storage.main`, `core.storage.backup` | `packages/storage` | `L2` | Allowlisted `WARN+` | Schema/migration/SQLite error codes only |
| `core.storage.hk` | `packages/storage` | `L2` | **Status codes ONLY (`Apple 5.1.3(i)`)** | **0** `HKWorkout` counts, durations, distances, or dates |
| `core.adapter.*` (`gps`, `billing`, `observability`) | `packages/platform-adapters` | `L2` | Allowlisted `WARN+` | Includes ring `dropped_count` & redactor health |
| `core.vm.*` | `packages/presentation-core` | `L3` | Allowlisted `ERROR+` | State machine transition anomalies only |
| `app.ios.*`, `app.android.*` (`lifecycle`, `fgs`, `metrickit`, `exitinfo`, `ui`) | `apps/ios`, `apps/android` | `L4` | Allowlisted `WARN+` & crashes | OEM kill `ApplicationExitInfo`, `MetricKit`, `setUnhandledExceptionHook` |

### 6.2 Agent-Debuggable JSONL Schema `v=1`

Every line in local Debug/Simulator JSONL files and redacted Diagnostic `.zip` files conforms strictly to **JSONL Schema `v=1`** (single-line NDJSON, UTF-8, flat scalar `kv` map):

| Field | Type | Description |
| --- | --- | --- |
| `v` | `int` (`1`) | Schema version (`1`) |
| `seq` | `uint64` | Strictly monotonic per-launch sequence number assigned by drainer |
| `dropped_count` | `uint64` | Cumulative count of ring-overflow drops since process launch |
| `mono_ns` | `uint64` | Unified monotonic boot clock (`CLOCK_BOOTTIME` / `mach_continuous_time`) |
| `ts` | `string` | UTC ISO-8601 timestamp (`YYYY-MM-DDTHH:MM:SS.mmmZ`, informational only) |
| `lvl` | `string` | `TRACE` \| `DEBUG` \| `INFO` \| `WARN` \| `ERROR` \| `FATAL` |
| `ch` | `string` | Canonical channel name (`sdk.rec.wal`, `core.storage.hk`, etc.) |
| `ev` | `string` | Decoded static event name from `tv_<sdk>_log_event_name(event_id)` |
| `tid` | `uint32` | Opaque numeric thread ID hash |
| `sess` | `string` | Ephemeral per-launch `UUIDv7` (discarded on exit; never a persistent user ID) |
| `build` | `string` | `"<semver>+<build>-<profile>"` (e.g., `"0.1.0+42-testflight"`) |
| `dict_v` | `uint16` | Event/key dictionary version for forward-compatible decoding |
| `kv` | `object` | Flat scalar key-value map (numbers/booleans/static enum strings; `0` `GEO`/`PHI`/`PATH` in exports) |

Example redacted JSONL `v=1` records:
```json
{"v":1,"seq":1042,"dropped_count":0,"mono_ns":8429104421000,"ts":"2026-12-07T10:14:22.104Z","lvl":"INFO","ch":"sdk.rec.wal","ev":"WAL_FSYNC_SLOW","tid":4019,"sess":"019af1d2-7c00-7000-8000-000000000001","build":"0.1.0+42-testflight","dict_v":1,"kv":{"fsync_us":18420,"frame_ver":1,"status":0}}
{"v":1,"seq":1043,"dropped_count":0,"mono_ns":8429210004120,"ts":"2026-12-07T10:14:22.210Z","lvl":"WARN","ch":"core.storage.hk","ev":"HK_READ_DEFERRED","tid":1001,"sess":"019af1d2-7c00-7000-8000-000000000001","build":"0.1.0+42-testflight","dict_v":1,"kv":{"status_code":6}}
{"v":1,"seq":1044,"dropped_count":0,"mono_ns":8429500112900,"ts":"2026-12-07T10:14:22.500Z","lvl":"WARN","ch":"app.android.exitinfo","ev":"PREV_PROCESS_EXIT","tid":1001,"sess":"019af1d2-7c00-7000-8000-000000000001","build":"0.1.0+42-release","dict_v":1,"kv":{"exit_reason":3,"importance":125,"active_wal_found":true}}
```

### 6.3 Runtime Environment Matrix (Single Binary for TestFlight & Production)

Because TestFlight and App Store Release ship the exact same signed iOS binary (and Play Internal/Closed tracks share release builds on Android), observability profiles are resolved **at runtime**:
- **iOS (`16.4+`)**: StoreKit 2 `AppTransaction.shared` (`environment == .sandbox` distinguishes TestFlight from `.production` App Store builds; unknown/offline defaults safely to Production-strict).
- **Android (`API 28+`)**: `PackageManager.getInstallSourceInfo(packageName)` (`installingPackageName` / signing track metadata; unknown defaults safely to Production-strict).
- **Hidden 24-Hour Diagnostic Mode**: Activated by the `Rider` in Settings (e.g., Diagnostics toggle / build-version tap), automatically expires after **24 hours**, elevates local ring verbosity to `DEBUG` (never elevating remote telemetry verbosity and never disabling `GEO`/`PHI`/`PATH` redaction), and enables **1-tap Export Diagnostic `.zip`**.

| Capability | Debug / Simulator | TestFlight / Play Beta | Production Release (Default) | Production + 24h Diagnostic Mode |
| --- | --- | --- | --- | --- |
| **Detection** | Compile-time `DEBUG` | Runtime `AppTransaction` / install source | Runtime default (fail-safe) | Explicit `Rider` toggle (auto-expires 24h) |
| **Default Local Level** | `DEBUG` (`TRACE` opt-in) | `INFO` | `WARN` | `DEBUG` (local ring only) |
| **RAM Ring Size** | `8–16 MiB` | `2–4 MiB` (lazy) | `2–4 MiB` (lazy) | `4 MiB` (lazy) |
| **Local Disk JSONL** | Enabled (`≤ 20 MiB` rotated) | Disabled (RAM ring) | Disabled (`0` disk I/O) | Enabled (`≤ 10 MiB` temp rotated, purged on expiry) |
| **Phase 2 `mmap` WARN+** | Optional | Enabled (`1–2 MiB`) | Enabled (`1–2 MiB`) | Enabled (`1–2 MiB`) |
| **`Valhalla` / `MapLibre` Clamp** | `INFO` / `DEBUG` | `WARN` | **`ERROR` (hard clamp)** | `WARN` (redacted local only) |
| **Remote Sentry EU** | Disabled (local console/JSONL) | Allowlisted crashes / ANR / Hang / Watchdog | Allowlisted crashes / ANR / Hang / Watchdog *(opt-out respected)* | Same as Production (no extra remote data) |
| **1-Tap Diagnostic `.zip`** | Enabled | Enabled | Enabled in Settings → Diagnostics | Enabled (includes 24h redacted ring/JSONL) |

### 6.4 OEM Kill Diagnostics, Kotlin/Native Unhandled Hook & CI Symbolication

1. **Android `ApplicationExitInfo` (API 30+, Guarding `T-1`)**: On cold launch on Android 11+ (`Build.VERSION.SDK_INT >= 30`), `app.android.exitinfo` inspects `ActivityManager.getHistoricalProcessExitReasons(packageName, 0, 5)` for the prior session, emitting strictly numeric exit metadata (`reason`, `subreason`, `importance`, `pss_kb`, `rss_kb`, `active_wal_found`) to surface OEM battery-killer kills (`REASON_LOW_MEMORY`, `REASON_ANR`, `REASON_EXCESSIVE_RESOURCE_USAGE`) without collecting PII or stack text.
2. **Kotlin/Native `setUnhandledExceptionHook` (iOS)**: Installed at `apps/ios` startup so uncaught Kotlin exceptions crossing `domain-core`/`presentation-core`/`storage` are captured with structured Kotlin frames, scrubbed by the Allowlist Privacy Firewall, and flushed to Sentry before OS termination.
3. **CI Symbolication Uploads**: Release and TestFlight GitHub Actions workflows upload:
   - **iOS**: App + `TraVerseNativeCore.xcframework` + KMP framework **dSYMs**.
   - **Android**: Unstripped NDK debug symbols (`libtraverse_native_core.so`, `libtraverse_mapfog_gl.so`) and **R8 `mapping.txt`**.
   - Upload credentials live strictly in CI secrets (`SECURITY.md`); zero auth tokens are embedded in client bundles.

### 6.5 AI-Agent Inspection CLI (`scripts/inspect-logs.py`)

A pure Python 3 stdlib CLI (`scripts/inspect-logs.py`) gives AI agents and engineers one deterministic inspection workflow across all four telemetry sources:
- `--source simctl` — pulls rotated JSONL `v=1` from the active iOS Simulator app container (`xcrun simctl get_app_container`).
- `--source adb` — pulls rotated JSONL `v=1` from a connected Android emulator/device (`adb exec-out run-as`).
- `--source zip <path>` — unpacks and validates a `Rider`-exported TestFlight/Production Diagnostic `.zip`.
- `--source sentry --issue <id>` — fetches sanitized crash stack/tag summaries from Sentry EU (`de.sentry.io`) using a read-only local `.env` token.
- Supports `--channel`, `--level`, `--event`, `--since-mono-ns`, `--check-drops` (flags `dropped_count > 0`), and `--format jsonl|table` so agents can verify bug fixes and reproduce failures deterministically.

---

## 7. Remote Telemetry Backend (`D-63 A`): Sentry EU + Apple `MetricKit`

### 7.1 Chosen Backend Configuration & Guardrails

We adopt **Sentry EU (`https://*.ingest.de.sentry.io`)** configured in **strict allowlist mode** paired with native **Apple `MetricKit`**, abstracted behind a thin **`TelemetryBackendPort`** interface in `packages/platform-adapters`:

| Configuration Axis | Mandatory Setting (`D-63 A`) | Rationale |
| --- | --- | --- |
| **Data Residency** | **EU (`de.sentry.io`)** | GDPR-aligned European ingestion for global & EU cycling cohort |
| **Explicitly ENABLED Integrations** | Unhandled Swift/Kotlin/KMP crashes, Android **NDK `inproc`** native crashes, iOS Mach/signal native crashes (instruction pointers only), Android **ANR**, iOS **App Hang**, iOS **Watchdog / Jetsam termination** heuristics, Apple **`MetricKit`** (`MXDiagnosticPayload` / `MXMetricPayload` filtered through Allowlist) | High-signal reliability telemetry covering `T-1`, `T-4`, native C++20 ABI stability, and background kills |
| **Explicitly DISABLED Integrations** | `sendDefaultPii = false`; auto `user.id` OFF; server-side & client-side IP storage OFF; `attachScreenshot = false`; `attachViewHierarchy = false`; **Session Replay** OFF; **user-interaction breadcrumbs** OFF; **HTTP/network breadcrumbs** OFF; **Gradle Logcat auto-instrumentation** OFF; **console/system-log breadcrumbs** OFF; **Performance Tracing / Profiling** (`tracesSampleRate = 0.0`, `profilesSampleRate = 0.0`); **`crashpad` / `minidump`** OFF | Eliminates PII, screenshots of `Privacy Zone`s, HTTP URLs, raw stack coordinates, and `Logcat` leaks |
| **`Rider` Opt-Out** | Settings toggle (*"Share anonymous crash diagnostics"*) | Immediately halts remote Sentry & MetricKit forwarding while preserving local 1-tap Diagnostic `.zip` |
| **16 KB `PT_LOAD` & APK Size** | CI verifies `readelf -l` `p_align >= 0x4000` on every `libsentry*.so` + `zipalign -c -P 16` + total compressed IPA/AAB **`≤ 55 MB`** (`ADR-001`, `ADR-005` Gate 3) | Zero Google Play 16 KB page-size regressions and strict binary budget discipline |
| **Portability & Testability** | Thin `TelemetryBackendPort` in `packages/platform-adapters` | Enables fake-transport CI tests (Gate 9) and clean migration to self-hosted **GlitchTip** (Sentry-wire-compatible) without touching L0/L1/L3/L4 |
| **Economic & Quota Controls** | Client cap (`≤ 10` non-fatal events/launch; `1` fatal envelope/crash) + Sentry EU server-side monthly spike protection + tracked KPI: **events & bytes per 1K active devices** (`target ≤ 15 events / 1K devices / mo`, `< 20 KB` avg envelope) | Keeps `v1.0` on Sentry Developer Free / Team (`$26/mo`) with zero runaway bill shocks |

### 7.2 Rejected Remote Telemetry Alternatives

| Option | Privacy & Apple 5.1.3 Posture | Native C++20 / NDK / KMP Symbolication | Offline-First & Zero-Backend Fit (`v1.0`) | Portability & Unit Economics | Verdict |
| --- | --- | --- | --- | --- | --- |
| **Sentry EU (`de.sentry.io`, strict allowlist) + Apple `MetricKit` *(Chosen)*** | **Strong**: EU residency, explicit opt-in allowlist, zero IP/PII/minidump, clean App Store Privacy Nutrition posture | **Best-in-class**: dSYM (`TraVerseNativeCore` + KMP), Android NDK `inproc` + R8 mapping, ANR/App Hang/Watchdog | **Zero custom backend**; disk-buffered offline envelopes; ride-deferred non-fatal flush | Thin L2 port + **GlitchTip** self-hosted escape hatch; `$0–$26/mo` early scale with spike caps | **Chosen (`D-63 A`)** |
| **AppMetrica** | **Unacceptable Risk**: analytics/attribution-first SDK with heavy device-profiling defaults, jurisdiction friction for EU/global privacy-first `Rider`s, and App Store Nutrition Label / `5.1.3` audit overhead | **Weak**: poor C++20 NDK + KMP + multi-dSYM ergonomics compared to Sentry | Zero custom backend, but brings unnecessary marketing/analytics telemetry surface | High vendor lock-in; incompatible wire protocol | **Rejected** |
| **Firebase Crashlytics + Custom Cloudflare R2 Log Upload** | **Medium-Weak**: Google/Firebase SDK coupling, no strict EU-only crash-processing guarantee, plus custom R2 upload endpoints risk accidental unredacted log ingestion | **Partial**: Crashlytics handles basic crashes well, but custom R2 logs lack automated grouping, dedup, and multi-binary symbolication | **Violates `v1.0` zero-backend principle** (`ADR-004`): requires custom presigned-URL auth worker, abuse/DDoS protection, and bespoke retention/indexing infra | High engineering tax for R2 ingestion + Firebase lock-in for Crashlytics | **Rejected** |

---

## 8. Mandatory CI Privacy & Physical Acceptance Gate (Gate 9)

Extending [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §6 (Gates 1–8), **Gate 9** is a mandatory CI and pre-beta release blocker:

### 8.1 Automated Fake-Transport Privacy Canary Gate (Blocking on Every PR)

1. **Multi-Encoding Synthetic Canary Corpus**: An automated integration suite injects synthetic canary payloads through **every** channel (`sdk.rec.*`, `sdk.route.*`, `sdk.fog.*`, `core.domain.*`, `core.storage.{main,hk,backup}`, `core.adapter.*`, `core.vm.*`, `app.*`) into both a fake `TelemetryBackendPort` (capturing serialized Sentry envelopes + simulated NDK scope/breadcrumbs) and the Diagnostic `.zip` exporter:
   - Decimal WGS84 lat/lon (`52.516275, 13.377704`)
   - Fixed-point `E7` integers (`525162750`, `133777040`)
   - FIT semicircles (`626489142`, `159641802`)
   - Web Mercator meters (`1489200.4`, `6894012.8`)
   - Slippy map tile coordinates (`14/8801/5374`)
   - H3 Res 10 & Res 7 cell IDs in **both** hexadecimal (`8a1f1d48a4b7fff`) and decimal `uint64` (`622042599581679615`)
   - Encoded polylines (`polyline5` & `polyline6`)
   - Absolute OS filesystem paths (`/Users/demo/...`, `/var/mobile/Containers/...`, `/data/user/0/...`)
   - `Privacy Zone` names, `Region Pack` IDs/names (`de-berlin-brandenburg`), and HealthKit PHI markers (`HKWorkout`, `HKWorkout` counts/durations/distances)
2. **Blocking Assertions**:
   - **Strictly `0` canary matches** across all captured remote envelopes, native scope caches, breadcrumbs, and Diagnostic `.zip` files.
   - `core.storage.hk` remote assertions confirm **only** allowlisted status codes appear (`0` counts/durations/distances).
   - `readelf -l` confirms `p_align >= 0x4000` (`16 KB`) on all `libsentry*.so` binaries and compressed IPA/AAB remains `≤ 55 MB`.
   - Static checks pass: redacted `toString()` tests on geo/health models, SwiftLint `Logger` privacy rule, Detekt `Logcat` ban, and R8 `-assumenosideeffects` verification on release DEX.

### 8.2 Physical-Device Acceptance Gate (Track 2.8 / Pre-Beta Exit)

Executed on a real mid-tier iPhone and a 4 GB RAM budget Android device before closing Beta:
1. **2–3h Pocket & HUD Battery Audit (`T-5`)**: Incremental observability overhead `< 1%`; total drain remains `≤ 12–15%/hr` (pocket) and `≤ 20–25%/hr` (HUD) with `0` idle timer wakeups verified via Xcode Instruments Energy Log / Android Battery Historian.
2. **Hot-Path Latency & Frame Budget (`T-1`, `T-4`)**: `tv_rec_wal_append_fix` p99 latency unaffected (`0` blocking calls on WAL thread); `40K Hex` `pitch 60°` `Fog of War` maintains `p95 ≤ 16.7 ms`.
3. **End-to-End Symbolicated Crash Drill**: Trigger controlled native C++ crash and unhandled KMP exception on physical iOS and Android → verify symbolicated stack traces in Sentry EU with `0` minidumps, `0` IP/PII, and `0` GPS coordinates.
4. **Error-Storm & `ENOSPC` Resilience Drill**: Inject `10,000 events/s` tunnel storm → verify producer-side rate limiter + `drop-and-count` (`0` stalls/OOM). Fill device storage to `< 150 MiB` free → verify diagnostics drop/prune silently (`0 SIGBUS`, `0` crash) while 1Hz GPS WAL recording continues uninterrupted.
5. **2-Hour Physical Memory & Native Leak Profiling Checklist (Pre-`v1.0.0` Exit, Issue #115)**:
   - **iOS (`Xcode Instruments` — Leaks + Allocations on physical iPhone)**:
     - Run a continuous 2-hour live `Ride` recording (`1Hz WAL` active) combined with repeated map pan/zoom across `40K Hex` `Fog of War`, background/foreground transitions (`Valhalla` actor unload/reload), style reloads, and a bulk `.zip` activity import.
     - Assert **0 leaked native/Swift objects** in the Leaks instrument, flat persistent-bytes / Generations growth plateau after initial warm-up (no monotonic RSS slope), stable open FD count, and **0 Jetsam terminations**.
   - **Android (`Android Studio Memory Profiler` — Native Memory + Java/Kotlin Heap on 4 GB RAM physical device)**:
     - Run the identical 2-hour continuous `Ride` + pan/zoom + `styleReload`/`surfaceRecreate` (`B1-split` `libtraverse_mapfog_gl.so`) + bulk `.zip` SAF FD import + background/foreground cycle.
     - Capture native heap snapshots at `t = 15m`, `60m`, and `120m`; assert **0 monotonic native RSS growth** in `libtraverse_native_core.so` / `libtraverse_mapfog_gl.so`, **0 leaked JNI local/global refs**, **0 leaked FDs** (`/proc/<pid>/fd`), and **0 OOM / LMKD kills**.

---

## 9. Phased Rollout: Phase 1 (Track 2.8 MVP) vs. Phase 2 (Beta / Post-MVP)

| Deliverable | Phase 1 — Track 2.8 (Walking Skeleton / MVP) | Phase 2 — Closed Beta / Post-MVP |
| --- | --- | --- |
| **Layer-0 C11 Log Contracts** | `tv_rec_log_*`, `tv_route_log_*`, `tv_fog_log_*` + `B1-split` numeric GLES bridge + `Valhalla`/`MapLibre` Release `ERROR` clamp | Optional minimal enum-only diagnostic sink in `packages/design-system` if needed |
| **Flight Recorder & Clocks** | Vyukov MPSC RAM ring (`8–16 MiB` Debug + JSONL `v=1`; `2–4 MiB` lazy RAM ring in Release, `0` disk I/O), `CLOCK_BOOTTIME` / `mach_continuous_time`, threshold/lifecycle drainer, producer rate limiter, ride-deferred network | Optional **`1–2 MiB` `mmap` WARN+ black box** (`F_PREALLOCATE`/`posix_fallocate` + zero-fill, `NSFileProtectionCompleteUntilFirstUserAuthentication`, `isExcludedFromBackup = true`, CRC-committed slots, silent RAM fallback, zero custom signal handlers) |
| **Privacy Firewall & Lint** | Two-echelon Allowlist + `TraVerseRedactor`, `core.storage.hk` status-only, `0` minidump/pack IDs, safe `toString()`, SwiftLint/Detekt, R8 `-assumenosideeffects` | Continuous corpus expansion for Post-MVP social/cloud payloads (`Friend`, `Group Ride`) |
| **Runtime Profiles & OS Diagnostics** | Runtime `AppTransaction` / install source, 24h Diagnostic Mode, 1-tap Diagnostic `.zip`, Android `ApplicationExitInfo` (API 30+), Kotlin/Native `setUnhandledExceptionHook` | Expanded beta field dashboards & OEM kill taxonomy tracking |
| **Remote Backend & Agent Tooling** | Sentry EU (`de.sentry.io`, strict allowlist, NDK `inproc`) via `TelemetryBackendPort` + Apple `MetricKit` + CI dSYM/NDK/R8 symbol uploads + `scripts/inspect-logs.py` + Gate 9 fake-transport CI | Physical 2–3h pocket/HUD battery & `ENOSPC` acceptance sign-off; evaluate self-hosted **GlitchTip** migration only if volume/cost warrants |

---

## 10. Dual-Model Architecture Advisory Council Synthesis

`ADR-006` was independently critiqued via `scripts/arch-council.py` by **Claude Opus 5.5 (`medium`)** and **ChatGPT Astra 6.2 (`high`)**. Both advisors returned **`APPROVE WITH CHANGES`**, validating the zero-coupling Layer-0 C11 contract, lock-free MPSC Flight Recorder, JSONL `v=1` agent workflow, and Sentry EU + `MetricKit` selection (`D-63 A`), while surfacing critical `[P0]`/`[P1]` hazards resolved directly in §§2–9:

| Council Finding | Source | Severity | Decision | Resolution / Rationale |
| --- | --- | --- | --- | --- |
| Android Sentry NDK `inproc` crash handler bypasses Kotlin `beforeSend`, leaking any coordinate/PHI previously placed in scope/breadcrumbs | **Both** | `[P0]` | **Accept** | Enforced Echelon 1 structural allowlist drop **at write time** before anything enters Sentry scope/breadcrumbs/export; `TraVerseRedactor` operates as Echelon 2 (§5.1). |
| `crashpad` / `minidump` stack memory dumps contain raw `double lat/lon` and H3 `uint64` registers | **Both** | `[P0]` | **Accept** | Hard-banned `crashpad`/`minidump`; only symbolic instruction-pointer stack traces + CI dSYM/NDK symbolication allowed (§5.1, §7.1). |
| `core.storage.hk` emitting HealthKit counts, durations, or distances violates Apple `5.1.3(i)` | **Both** | `[P0]` | **Accept** | Restricted `core.storage.hk` remote telemetry strictly to opaque numeric status codes (`0` counts/durations/distances; §5.1, §6.1, Gate 9). |
| `Region Pack` IDs/names and free-text `message` strings leak Coarse Location & PII | **Both** | `[P0]` | **Accept** | Hard-banned `Region Pack` IDs/names and arbitrary text remotely; Layer-0 uses numeric `event_id` + static decoder + scalar `kv` with `sensitivity` tags (§3.1, §5.1). |
| Layer-0 Split-Push coupling & Android `B1-split` `libtraverse_mapfog_gl.so` C++/string boundary hazard (`ADR-005` Gate 1) | **Both** | `[P0]` | **Accept** | Independent prefixed C11 POD structs (`tv_rec_*`, `tv_route_*`, `tv_fog_*`), `0` borrowed `const char*`, `0` `kv_json`, one-time immutable `{fn, ctx}` before `init`, numeric-only GLES bridge, deferred/minimal `design-system` policy (§3.1–§3.2). |
| Spin-locks or synchronous `FATAL` flush blocking 1Hz GPS WAL, `Valhalla`, or 60fps render threads | **Both** | `[P0]` | **Accept** | Adopted Vyukov lock-free MPSC with `drop-and-count` and strict `0` synchronous disk/network flush on hot threads even on `FATAL` (§4.1). |
| 250–500 ms background drain timer burns pocket battery (`T-5`) + GPS tunnel error storms flood ring | **Both** | `[P1]` | **Accept** | Eliminated periodic idle timers in favor of watermark/severity/lifecycle drain, added producer-side per-`event_id` rate limiter, and deferred non-fatal network uploads until end of `Ride` (§4.3). |
| TestFlight and App Store Release ship the same binary (`#if DEBUG` cannot distinguish them) | **Both** | `[P1]` | **Accept** | Runtime detection via `AppTransaction.shared` (`environment`, iOS) and install source (Android) + hidden 24h Diagnostic Mode + separate 1-tap redacted Diagnostic `.zip` (§6.3). |
| Unfiltered `Valhalla` (`midgard`) and `MapLibre Native` (`mbgl::Log` / `MLNLoggingConfiguration`) leak raw URLs/coords and spam logs | **Both** | `[P1]` | **Accept** | Explicit native logger interception into hub with free-text stripping and hard `ERROR` clamp in Release (§3.3). |
| Oversized RAM rings trigger iOS Jetsam; sparse `mmap` files trigger `SIGBUS` on `ENOSPC` or conflict with signal handlers | **Both** | `[P1]` | **Accept** | `2–4 MiB` lazy RAM ring in Release (Phase 1); deferred `1–2 MiB` `mmap` WARN+ black box to Phase 2 Beta with `F_PREALLOCATE`/`posix_fallocate` + physical zero-fill + CRC + `isExcludedFromBackup = true` + silent RAM fallback + zero custom signal handlers + `150 MiB` WAL reserve priority (§4.4, §9). |
| Clock skew across C++/KMP/Swift/Kotlin, silent Android OEM kills (`T-1`), uncaught KMP iOS exceptions, and `libsentry*.so` 16 KB alignment | **Both** | `[P1]` | **Accept** | Unified `CLOCK_BOOTTIME` / `mach_continuous_time` (§4.2), Android `ApplicationExitInfo` API 30+ & Kotlin/Native `setUnhandledExceptionHook` (§6.4), and mandatory `16 KB PT_LOAD` + `≤ 55 MB` check on `libsentry*.so` (§7.1, Gate 9). |
| Multi-encoding coordinate leaks (`E7`, FIT semicircles, Web Mercator, `z/x/y`, H3 hex/decimal, polylines) & accidental `toString()`/`Logger`/`Logcat` leaks | **Both** | `[P1]` | **Accept** | Formalized Gate 9 multi-encoding canary corpus against fake transport & Diagnostic `.zip`, plus redacted `toString()` overrides, SwiftLint/Detekt rules, and R8 `-assumenosideeffects` (§5.2, §8.1). |
| Shipping `mmap` black box or custom POSIX signal handler in Phase 1 MVP / standing up a custom OTLP backend | Claude / Astra *(scope trade-off)* | `[P1]` | **Defer / Reject** | Deferred `mmap` WARN+ black box to Phase 2 Beta (`D-63 A`); permanently rejected custom POSIX signal handlers (unsafe & conflicts with Sentry NDK/Mach) and custom OTLP/R2 ingestion backends (violates `v1.0` zero-backend architecture). |

---

## 11. Consequences

- **Positive**:
  - Zero coupling across all 4 autonomous Split-Push Layer-0 SDKs (`ADR-005` Gate 1 preserved) with `< 2 ns` disabled-path overhead and zero hot-path allocations or thread stalls on 1Hz WAL, `Valhalla`, and 60fps `Fog of War`.
  - Provable privacy compliance (`ADR-003` + Apple `5.1.3(i)` + Coarse Location protection) verified mechanically on every PR by Gate 9's multi-encoding canary suite — closing the Android NDK `inproc` `beforeSend` bypass and `minidump` stack-leak vectors.
  - First-class AI-agent debugging workflow (`JSONL v=1` + `scripts/inspect-logs.py` across Simulator, `adb`, Diagnostic `.zip`, and Sentry EU) alongside production-grade OEM kill (`ApplicationExitInfo`) and iOS (`MetricKit` + `setUnhandledExceptionHook`) visibility.
  - Predictable unit economics (`$0–$26/mo` Sentry EU with spike caps) and zero vendor lock-in via `TelemetryBackendPort` (clean GlitchTip escape hatch).
- **Trade-offs Accepted**:
  - Static numeric event/key dictionaries (`tv_<sdk>_log_event_name`) add minor boilerplate when introducing new Layer-0 SDK events, repaid immediately by zero hot-path string allocations, ABI stability, and structural privacy enforcement.
  - Deferring the `1–2 MiB` `mmap` WARN+ black box to Phase 2 Beta means Phase 1 Release relies on Sentry NDK/Mach crash envelopes, `MetricKit`, and `ApplicationExitInfo` for fatal kills rather than pre-kill `WARN` trails from silent Jetsam events — an intentional lean MVP trade-off (`D-63 A`) that keeps Phase 1 steady-state Release disk I/O at `0 B/s`.
  - Disabling `crashpad`/`minidump`, screenshots, and HTTP breadcrumbs reduces ad-hoc debugging richness on production crashes, compensated by full CI dSYM/NDK/R8 symbolication, structured allowlisted breadcrumbs, and the `Rider`-initiated 24h Diagnostic Mode `.zip` export.
