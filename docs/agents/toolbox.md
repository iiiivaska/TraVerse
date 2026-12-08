# Agent Toolbox: Skills & MCP Catalog

Reference inventory of active Stage 1 + Stage 2 skills, MCP servers, and verified `context7` library IDs for **TraVerse**'s locked mobile stack (`ADR-001`–`ADR-005`).

- **Locked Stack (`ADR-001`–`ADR-005`, `2026-12-06` / synced `2026-12-07`)**: **Kotlin Multiplatform** (`domain-core`, `presentation-core` with `StateFlow` + `SKIE` / Swift Export, `storage` via `SQLDelight`) + **Native UI** (`SwiftUI` iOS 16.4+ with iOS 26 `.glassEffect()` & `Material` fallback; `Jetpack Compose` Android API 28+) + **4 Autonomous Split-Push Layer-0 SDKs** (`packages/map-fog-engine` `MapLibre Native` Metal / `android-sdk-opengl:13.8.0` + `Protomaps PMTiles` + C++20 `fog-prep`, `packages/ride-recording-core` C++20/C11 1Hz WAL + anti-cheat + clean-room FIT/GPX/TCX/ZIP + `Uber H3` v4 + circle clip, `packages/offline-routing-core` C++20/C11 `Valhalla` + `#35` multi-pack tar assembler, `packages/design-system` Figma-backed Token SSOT + neutral SwiftUI/Compose primitives; unified C++20 app binary `TraVerseNativeCore`) + **`RevenueCat`** (`StoreKit 2` + `Google Play Billing`).

---

## 1. Active Skills (Cross-Agent Parity: `.agents/skills/` → `.claude/skills/` & `.gemini/skills/`)

All repo-local skills are tracked in [`skills-lock.json`](../../skills-lock.json) and symlinked identically for Antigravity, Claude Code, Codex, Gemini CLI, and Cursor.

### Stage 1 — Product Discovery, Strategy, Design & Verification
- **Product & Strategy** (`phuryn/pm-skills`): `identify-assumptions-new`, `strategy-red-team`, `pre-mortem`, `monetization-strategy`, `create-prd`, `product-name`
- **Market, Pricing & Growth** (`coreyhaines31/marketingskills`): `competitor-profiling`, `pricing`, `paywalls`, `onboarding`, `aso`, `marketing-loops`
- **UX & Mobile UI** (`anthropics/skills`, `wshobson/agents`): `frontend-design`, `webapp-testing`, `mobile-ios-design`, `mobile-android-design`
- **Verification & Store Review** (`obra/superpowers`, `github/awesome-copilot`): `verification-before-completion`, `apple-appstore-reviewer` *(paired with global `tdd`, `implement`, `code-review`, `diagnosing-bugs`, `codebase-design`, `domain-modeling`)*
- **TraVerse Domain Custom**: `geo-tech-spike`, `architecture-council`, `orchestrator-handoff`, `github-milestones-hygiene`

### Stage 2 — Locked Mobile Stack (Active as of `2026-12-06`, `#28`)
- **Kotlin Multiplatform & Shared Presentation** (`chrisbanes/skills`, installed in `.agents/skills/`):
  - `kotlin-api-design` — KMP `expect/actual` seams, value classes, clean Kotlin module public surfaces (`ADR-001`)
  - `kotlin-concurrency-and-flow` — structured coroutine scope ownership, `StateFlow`/`SharedFlow`, cancellation safety (`presentation-core` / `domain-core`)
- **Android Native UI & NDK/JNI Boundary** (`android/skills`, official Google LLC, installed in `.agents/skills/`):
  - `jetpack-compose-performance` — Compose stability, recomposition budgets, and 60fps HUD/map overlay discipline (`ADR-002`)
  - `android-jni-security` — bounds-checked JNI copies, TOCTOU-safe `ParcelFileDescriptor` FD handoff, zero C++ exceptions across `JNIEXPORT`, `@Keep` R8 rules (`ADR-001` / `ADR-003`)
- **iOS Native SwiftUI & Swift Concurrency** *(active globally in `~/.agents/skills/` on maintainer machines — not duplicated in `.agents/skills/` to keep context lean)*:
  - `swiftui-expert-skill` (`AvdLee/SwiftUI-Agent-Skill`) — modern SwiftUI state, `@Observable`, iOS 26 Liquid Glass + fallback patterns
  - `swift-concurrency` — `@MainActor`, `Sendable`, structured `async/await` & `AsyncSequence` interop with SKIE
  - Fresh machine setup: `npx -y skills add AvdLee/SwiftUI-Agent-Skill -g -a codex -y`

Update installed public repo skills later with `npx skills update -p`.

---

## 2. Verified `context7` Library IDs & Official Docs (Stage 2 Readiness Gate)

Every SDK and API cited in `docs/adr/001`–`004` was verified live via `context7` on **`2026-12-06`**. Always query these exact library IDs before implementing or modifying platform integrations:

| Technology / Role | Verified `context7` Library ID (Primary) | Secondary / Companion `context7` ID | Official Primary Documentation | Spot-Verified APIs (`2026-12-06`) |
| --- | --- | --- | --- | --- |
| **Kotlin Multiplatform** | `/jetbrains/kotlin-multiplatform-dev-docs` | `/websites/developer_android_kotlin_multiplatform` | [kotlinlang.org/docs/multiplatform](https://kotlinlang.org/docs/multiplatform.html) | `expect/actual`, `androidx.lifecycle:lifecycle-viewmodel` (`api` export to iOS framework), `cinterop` |
| **Touchlab SKIE** | `/websites/skie_touchlab_co` | `/touchlab/skie` | [skie.touchlab.co](https://skie.touchlab.co/) | `FlowInterop.Enabled(true)` converting `StateFlow<T>` → Swift `AsyncSequence` with structured `.task` cancellation |
| **SQLDelight 2.x** | `/websites/sqldelight_github_io_sqldelight` | `/sqldelight/sqldelight` | [sqldelight.github.io/sqldelight](https://sqldelight.github.io/sqldelight/latest/) | `schemaOutputDirectory`, `verifyMigrations.set(true)`, `verifySqlDelightMigration` Gradle check |
| **Jetpack Compose (Android)** | `/websites/developer_android_develop_ui_compose` | `/websites/developer_android_reference_kotlin_androidx_compose` | [developer.android.com/compose](https://developer.android.com/develop/ui/compose) | `collectAsStateWithLifecycle()` (`androidx.lifecycle:lifecycle-runtime-compose`), Material 3 |
| **SwiftUI / Apple SDKs (iOS)** | `/websites/developer_apple_swiftui` | Sosumi MCP (`https://sosumi.ai/mcp`) | [developer.apple.com/documentation/swiftui](https://developer.apple.com/documentation/swiftui) | `.glassEffect(_:in:)` & `GlassEffectContainer` (iOS 26.0+ only) + `.ultraThinMaterial` fallback (iOS 16.4–25) |
| **MapLibre Native** | `/maplibre/maplibre-native` | `/websites/maplibre_maplibre-native_ios_maplibre` | [maplibre.org/maplibre-native](https://maplibre.org/maplibre-native/docs/book/) | `MLNCustomStyleLayer` (`didMove(to:)`, `willMove(from:)`, `draw(in:with:)`, `MLNStyleLayerDrawingContext.projectionMatrix`, `#if MLN_RENDER_BACKEND_METAL`) |
| **Protomaps PMTiles** | `/protomaps/pmtiles` | `/websites/deepwiki_protomaps_pmtiles` | [docs.protomaps.com/pmtiles](https://docs.protomaps.com/pmtiles/) | `pmtiles://` archive header/range addressing & MapLibre vector source integration |
| **Valhalla (C++20 Routing)** | `/valhalla/valhalla` | `/websites/valhalla_github_io_valhalla` | [valhalla.github.io/valhalla](https://valhalla.github.io/valhalla/) | `mjolnir.tile_extract` (`TarballGraphMemory` `mmap` = `AVERAGE_MM_TILE_SIZE` 1 KB cache entry), `search_cutoff`, `steps_factor`, `bicycle` costing |
| **Uber H3 (v4 C Library)** | `/uber/h3` | `/websites/deepwiki_uber_h3` | [h3geo.org/docs](https://h3geo.org/docs/) | `latLngToCell`, `gridPathCells`, `cellToParent`, `gridDisk`, `cellToBoundary` (`H3Error` / `E_SUCCESS == 0`) |
| **RevenueCat (KMP / iOS / Android)** | `/revenuecat/purchases-kmp` | `/websites/revenuecat`, `/revenuecat/purchases-ios-spm`, `/revenuecat/purchases-android` | [revenuecat.com/docs](https://www.revenuecat.com/docs/) | `Purchases.configure` (`StoreKitVersion.STOREKIT_2`), `EntitlementInfo.isActive`, `CustomerInfo` 3-day offline cache limit |

---

## 3. Active MCP Servers (Zero Secrets in Git)

| Server | Purpose | Claude Code (`.mcp.json`) | Codex (`~/.codex/config.toml`) | Antigravity |
| --- | --- | --- | --- | --- |
| **Context7** | Live SDK & API docs | `https://mcp.context7.com/mcp` | `https://mcp.context7.com/mcp` | Official plugin `context7` |
| **Exa** | Deep neural web & community search | `https://mcp.exa.ai/mcp` | `https://mcp.exa.ai/mcp` | `~/.gemini/config/mcp_config.json` |
| **Firecrawl** | Clean page/pricing/ToS Markdown scrape (keyless 3-tool profile) | `https://mcp.firecrawl.dev/v2/mcp` | `https://mcp.firecrawl.dev/v2/mcp` | `~/.gemini/config/mcp_config.json` |
| **Figma** | Inspect/create Figma designs & tokens | `https://mcp.figma.com/mcp` | `https://mcp.figma.com/mcp` | Official plugin `figma` |
| **Playwright** | Render & verify HTML prototypes / pages | `npx -y @playwright/mcp@latest` | `npx -y @playwright/mcp@latest` | Built-in browser + `chrome-devtools` plugin |

**One-time OAuth sign-in notes**:
- Codex: run `codex mcp login figma` (and optionally `codex mcp login context7` / `codex mcp login exa` for higher quotas).
- Claude Code: approve project `.mcp.json` on first session and sign in when prompted by Figma/Exa OAuth.
- Antigravity: authenticate `Figma` plugin in Plugins Manager when ready; `Exa` and `Firecrawl` keyless endpoints activate on reload.

---

## 4. Stage 2.5 & Store Release Tooling (Activate When Walking Skeleton / Beta Starts)

Keep these uninstalled until their matching implementation milestone starts so agent context windows stay lean:

### Mobile Simulator, Build & Apple Docs MCPs (Activate at Walking Skeleton)
- **Apple Developer Docs + HIG MCP (Sosumi, keyless)**: `https://sosumi.ai/mcp`
- **iOS Build & Simulator MCP (XcodeBuildMCP)**: `npx -y xcodebuildmcp@latest`
- **Android Emulator & Device CLI**: Antigravity `android-cli` plugin + `android/skills` (`android-cli`)
- **Cross-platform Device Control (Mobile MCP)**: `npx -y @mobilenext/mobile-mcp@latest`

### Store Release & Distribution (Activate Before TestFlight / Play Internal Track)
Use **CLI + cherry-picked skills** instead of bloated 200+ tool store MCP servers (zero baseline context overhead, identical across Gemini/Claude/Codex and GitHub Actions CI/CD):

- **Apple — App Store Connect & TestFlight** (`rorkai/App-Store-Connect-CLI`, `asc` + `rorkai/app-store-connect-cli-skills`):
  - Install CLI: `brew install asc`
  - Install 5 focused skills:
    ```bash
    npx -y skills add rorkai/app-store-connect-cli-skills \
      -s asc-cli-usage asc-testflight-orchestration asc-release-flow asc-metadata-sync asc-submission-health \
      -a codex -y
    ```
- **Android — Google Play Console & Testing Tracks** (`tamtom/play-console-cli`, `gplay` + `tamtom/gplay-cli-skills`):
  - Install CLI: `brew tap tamtom/tap && brew install tamtom/tap/gplay`
  - Install 4 focused skills:
    ```bash
    npx -y skills add tamtom/gplay-cli-skills \
      -s gplay-cli-usage gplay-testers-orchestration gplay-release-flow gplay-metadata-sync \
      -a codex -y
    ```
- **Pre-submission compliance (iOS & Android)**:
  - `apple-appstore-reviewer` + `aso` (already active in `.agents/skills/`).
  - **[`mjmirza/app-store-compliance`](https://github.com/mjmirza/app-store-compliance)** (OpenRoots ORA 2.3 — free root tier ≤ `$20M` revenue; kept external in `~/repositories/app-store-compliance`, never vendored into repo/SDKs):
    - Wrapper & bootstrap: `./scripts/check-store-compliance.sh --bootstrap --platform ios` (or `android` / `both`)
    - Automated enforcement: `.agents/hooks/secret-guard.py` (pre-submit guard across all 5 agents) + `.github/workflows/store-compliance.yml` (`release/v*` + `workflow_dispatch`)
    - Manual checklists & templates: `~/repositories/app-store-compliance/docs/PRE-SUBMISSION-CHECKLIST.md` & `templates/REVIEW-NOTES-TEMPLATE.md`.

### Subscriptions & Telemetry (Activate When Billing / Crash Reporting Integrates)
- **Subscriptions (RevenueCat)**: RevenueCat MCP `https://mcp.revenuecat.ai/mcp`
- **Crash Monitoring (Sentry)**: `npx skills add getsentry/skills -a codex -y` + Antigravity `sentry` plugin *(all events MUST pass through the `ADR-003` `Redactor` — zero lat/lon, zero HealthKit metadata)*
- **Product Analytics (PostHog, optional)**: PostHog MCP `https://mcp.posthog.com/mcp` *(zero PII / zero coordinates / zero HealthKit)*

---

## 5. Archived / Unselected Stack Options (Not Used in `v1.0`)

Recorded for traceability against `ADR-001`–`ADR-004` — do **not** install these for `v1.0`:
- **Flutter** (`flutter` plugin / `dart:ffi`) — rejected in `ADR-001` (`D-45 A`) due to `PlatformView` risk on custom Metal/Vulkan `Fog of War` shaders (`T-4`) and non-native iOS 26 Liquid Glass.
- **React Native + Expo** (`expo/skills`, `callstackincubator/agent-skills`) — rejected in `ADR-001` (`D-45 A`) due to 3-language glue tax (TS + C++ + Swift/Kotlin).
- **Mapbox Docs MCP** — rejected in `ADR-002` due to Mapbox Navigation SDK `$0.47/MAU` cost trap and offline tile caps.
- **Supabase / PostGIS** (`supabase/agent-skills`) — deferred to **Post-MVP (`v2.0+`)** once cloud sync / `Friend` / `Group Ride` activates at `≥ 2–3K MAU`.
