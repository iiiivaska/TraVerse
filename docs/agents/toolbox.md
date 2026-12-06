# Agent Toolbox: Skills & MCP Catalog

Reference inventory of active Stage 1 skills/MCPs and vetted Stage 2 additions to activate after the mobile and backend stack ADR settles.

## Active Now (Stage 1 — Discovery, Research, Strategy, Prototyping)

### Project Skills (`.agents/skills/`, tracked in `skills-lock.json`)

- **Product & Strategy** (`phuryn/pm-skills`): `identify-assumptions-new`, `strategy-red-team`, `pre-mortem`, `monetization-strategy`, `create-prd`, `product-name`
- **Market, Pricing & Growth** (`coreyhaines31/marketingskills`): `competitor-profiling`, `pricing`, `paywalls`, `onboarding`, `aso`, `marketing-loops`
- **UX & Mobile UI** (`anthropics/skills`, `wshobson/agents`): `frontend-design`, `webapp-testing`, `mobile-ios-design`, `mobile-android-design`
- **Verification & Store Review** (`obra/superpowers`, `github/awesome-copilot`): `verification-before-completion`, `apple-appstore-reviewer` *(pairs with global `tdd`, `implement`, `code-review`, `diagnosing-bugs`)*
- **TraVerse Domain Custom**: `geo-tech-spike`

Update installed public skills later with `npx skills update -p`.

### Active MCP Servers (Zero Secrets in Git)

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

## Stage 2 Catalog (Activate Only After Tech-Stack ADR)

Keep these uninstalled until the mobile stack and backend are chosen so agent context windows stay lean.

### Mobile Stack Skills & MCPs

- **If React Native + Expo**:
  - `npx skills add expo/skills -s eas-app-stores expo-deployment -a codex -y` *(covers EAS Build + EAS Submit for both TestFlight & Google Play)*
  - `npx skills add callstackincubator/agent-skills -a codex -y`
- **If Native iOS + Android**:
  - `npx skills add AvdLee/SwiftUI-Agent-Skill -a codex -y` *(plus global `swiftui-expert-skill`, `swift-concurrency`, official `android/skills` and Antigravity `android-cli` plugin)*
  - Apple Developer Docs + HIG MCP (**Sosumi**, keyless): `https://sosumi.ai/mcp`
  - iOS Build & Simulator MCP (**XcodeBuildMCP**): `npx -y xcodebuildmcp@latest`
- **If Flutter**:
  - Use already-installed Antigravity official `flutter` plugin + install Flutter SDK locally.
- **Cross-platform Simulator / Emulator / Device Control** (any mobile stack):
  - **Mobile MCP** (`mobile-next/mobile-mcp`): `npx -y @mobilenext/mobile-mcp@latest`

### Store Release & Distribution (TestFlight, App Store Connect & Google Play Tracks)

Use **CLI + cherry-picked skills** instead of bloated 200+ tool store MCP servers (zero baseline context overhead, identical across Gemini/Claude/Codex and GitHub Actions CI/CD, and Google Play has no mature MCP yet):

- **Apple — App Store Connect & TestFlight** (`rorkai/App-Store-Connect-CLI`, `asc` + `rorkai/app-store-connect-cli-skills`):
  - Install CLI: `brew install asc`
  - Install 5 focused skills (skipping the other 21 to keep context lean):
    ```bash
    npx -y skills add rorkai/app-store-connect-cli-skills \
      -s asc-cli-usage asc-testflight-orchestration asc-release-flow asc-metadata-sync asc-submission-health \
      -a codex -y
    ```
  - Covers: TestFlight builds/beta groups/testers, signing, store listing metadata & localizations, screenshots, IAP/subscriptions, and App Store review submission.
- **Android — Google Play Console & Testing Tracks (Internal / Closed / Open Testing)** (`tamtom/play-console-cli`, `gplay` + `tamtom/gplay-cli-skills`):
  - Install CLI: `brew tap tamtom/tap && brew install tamtom/tap/gplay`
  - Install 4 focused skills (skipping the other 13 to keep context lean):
    ```bash
    npx -y skills add tamtom/gplay-cli-skills \
      -s gplay-cli-usage gplay-testers-orchestration gplay-release-flow gplay-metadata-sync \
      -a codex -y
    ```
  - Covers: AAB uploads, Internal/Closed/Open testing tracks (Android equivalent of TestFlight), staged rollouts, Play Store listing metadata/screenshots, Android Vitals, and review responses.
- **Pre-submission compliance** (already active in Stage 1): `apple-appstore-reviewer` + `aso`.

### Backend, Maps, Monetization & Telemetry

- **Supabase / PostGIS** (if selected): `npx skills add supabase/agent-skills -a codex -y` + Antigravity `supabase` plugin / Supabase MCP
- **Mapbox** (if selected): Mapbox Docs MCP `https://mcp-docs.mapbox.com/mcp`
- **Subscriptions (RevenueCat)**: RevenueCat MCP `https://mcp.revenuecat.ai/mcp`
- **Product Analytics (PostHog)**: PostHog MCP `https://mcp.posthog.com/mcp`
- **Crash Monitoring (Sentry)**: `npx skills add getsentry/skills -a codex -y` + Antigravity `sentry` plugin
