# ADR-004: Billing, `Entitlements` Module & 14-Day Offline Grace

- **Status**: Accepted
- **Date**: `2026-12-06`
- **Driving Issue**: [#28](https://github.com/iiiivaska/TraVerse/issues/28)
- **Founder Decisions**: `D-26`–`D-32`
- **Specs & Inputs**: [`03-monetization-and-unit-economics.md`](../product/03-monetization-and-unit-economics.md), [`04-constraints-and-risks.md`](../product/04-constraints-and-risks.md) (§6), [`CONTEXT.md`](../../CONTEXT.md)
- **Verified `context7` Libraries (`2026-12-06`)**: `/revenuecat/purchases-kmp`, `/websites/revenuecat`, `/revenuecat/purchases-ios-spm`, `/revenuecat/purchases-android` (see [`docs/agents/toolbox.md`](../agents/toolbox.md))

---

## 1. Context

TraVerse `v1.0` operates with **zero custom backend servers** (`~$16–$26/mo` static Cloudflare R2 only) and monetizes via **Freemium + `TraVerse Pro`** (`$29.99/yr` with 14-day free trial, `$4.99/mo`) plus a launch-window **`Founding Lifetime` (`$79.99` non-consumable)**.

Because TraVerse is an offline-first cycling app used in forests, mountains, and international roaming, three hard billing constraints apply:
1. **RevenueCat's 3-Day Offline Cache Limit**: Official RevenueCat documentation (verified via `context7` on `2026-12-06`) explicitly states that active cached entitlements expire after **up to 3 days offline**. A 5-to-14-day bikepacking trip without cellular signal would lock out paying `TraVerse Pro` riders if we relied naively on `EntitlementInfo.isActive` alone.
2. **No Server-Side Signing Key**: Without a TraVerse backend in `v1.0`, an app-generated "signed offline lease" would embed its signing key in the client binary (pure obfuscation, zero security gain).
3. **Zero Data Lock-In & Store Review Compliance**: Canceling Pro or going offline must never erase data, break an active `Ride`, disable existing `Privacy Zone`s, or violate App Store / Google Play subscription disclosures and `Apple 5.1.3(i)` HealthKit privacy.

---

## 2. Decision

### 2.1 Billing Stack & Pure KMP `Entitlements` Seam

1. **Managed Billing SDK**: **RevenueCat** (`purchases-kmp` wrapping native **StoreKit 2** via `StoreKitVersion.STOREKIT_2` on iOS and **Google Play Billing** on Android). Zero custom billing server and zero web-checkout in `v1.0`.
2. **Single Source of Truth (`packages/domain-core` → `Entitlements`)**:
   - All product access rules, Free quota math, trial reminder scheduling triggers, and offline grace logic live in one pure KMP module in `packages/domain-core` behind an injectable **`EntitlementProvider`** port and **`Clock`** abstraction.
   - `platform-adapters` provides `RevenueCatEntitlementAdapter` (backed by RevenueCat + native StoreKit 2 / Play Billing local verification). Unit tests exercise every transition deterministically with fake clocks and offline stubs.
3. **Store Product SKUs (`v1.0`)**:
   - `traverse_pro_annual`: Auto-renewable subscription, `$29.99/yr` USD baseline, **14-day Free Trial**, schedules local notification reminder on **Day 11** (3 days before renewal).
   - `traverse_pro_monthly`: Auto-renewable subscription, `$4.99/mo` USD baseline.
   - `traverse_founding_lifetime`: Non-consumable IAP, `$79.99` USD baseline, **remote-gated and default-closed** (shown ONLY when an explicit enabled flag is fetched from RevenueCat Offerings metadata or a static Cloudflare R2 JSON config; defaults to hidden when offline or unconfigured so the launch window can be closed cleanly at 35–40% purchase share or before Post-MVP commercial APIs).

### 2.2 Fail-Open 14-Day Offline Entitlement Grace Policy

We explicitly **reject** a fake client-signed lease and adopt a transparent, platform-verified **fail-open 14-day grace policy** built on top of OS store verification:

1. **Primary Offline Proof**:
   - **iOS**: StoreKit 2 `Transaction.currentEntitlements` performs cryptographic JWS signature verification **on-device while offline**.
   - **Android**: Google Play Billing's local Play Store cache (`queryPurchasesAsync`) plus RevenueCat's cached `CustomerInfo`.
2. **Deterministic Grace Formula**:
   - Whenever an online RevenueCat verification (`getCustomerInfo()` or purchase/restore) confirms an active `TraVerse Pro` subscription, persist `(plan_type, paid_through_epoch_ms, last_verified_online_epoch_ms)` locally in `main.sqlite` (and iOS Keychain for quota durability).
   - **Critical Anti-Loop Rule**: Reading cached/stale `CustomerInfo` while offline **NEVER** updates `last_verified_online_epoch_ms`.
   - **Subscription Grace Window**: While offline, Pro remains active until:
     $$\text{grace\_until} = \max(\text{paid\_through},\ \text{last\_verified\_online} + 14\text{ days})$$
   - **`Founding Lifetime`**: Once verified as purchased/restored, persisted locally **without an expiration timer** (revalidated silently on next online refresh).
   - **Never Downgrade Mid-`Ride`**: Even if a subscription expires or grace elapses during an active `Ride`, active GPS recording, turn-by-turn navigation on the current `Route`, and all `Privacy Zone`s continue uninterrupted until the `Ride` finishes.
   - **`PENDING` & Refunds**: Store `PENDING` transactions (e.g., Ask-to-Buy, slow Android payment methods) **never** grant Pro until confirmed. Refunds and chargebacks revoke Pro immediately upon the next successful online verification (accepted residual offline window for a `$29.99/yr` consumer app).

### 2.3 Local Free Quotas & Pro → Free Degradation (Zero Data Lock-In)

1. **Tamper-Resistant Local Quota Clock**:
   - Monotonic OS clocks (`mach_continuous_time` / `elapsedRealtime`) reset on device reboot, and local signatures cannot prove wall-clock time without a server. Therefore, local Free quotas are explicitly modeled as **soft on-device limits** protected by a **high-water-mark wall clock (`max_seen_wall_clock_ms`)**:
     - On every launch/check, `effective_now = max(system_wall_clock, max_seen_wall_clock_ms)`.
     - If the device clock rolls backward, quotas are **never refunded**, yet the app is **never locked out** or broken.
   - **Quota Counters**:
     - **Smart `Quest`s**: **First `Quest` (onboarding) is permanently excluded** from the monthly counter. Free allows **3 smart `Quest`s per rolling/calendar month**; **failed `Quest` generations never decrement quota**.
     - **Home `Region Pack` Switch**: Free allows 1 active Home `Region Pack`, changeable once every **30 days** (tracked against `effective_now`).
   - **Persistence Across Reinstall**: Stored in **iOS Keychain** on iOS (survives reinstall). On Android, stored in `main.sqlite` (and optionally Block Store; accepting reinstall reset as an acceptable low-impact trade-off for a zero-backend app).
2. **Explicit Pro → Free Multi-Pack & Privacy Degradation Rules**:
   - **Zero Data Lock-In**: All recorded/imported `Ride`s, `Track`s, unlocked `Hex`es, `Achievement`s, `Bike`s, and manual `.zip` Atlas Backups remain 100% accessible forever.
   - **Previously Downloaded `Region Pack`s**: Every `Region Pack` already downloaded during Pro/Trial remains **100% viewable offline** (vector map + `Fog of War` + `Hex` progress + `Track` recording). Free limits gate **only** generating new `Quest`s outside the designated Home `Region Pack` and downloading additional new packs.
   - **Existing `Privacy Zone`s**: Every `Privacy Zone` created during Pro (up to 3) remains **permanently active and editable/deletable** after downgrade (`ADR-003` safety invariant — privacy is never downgraded). Free limits gate only creating *new* zones when `active_zones >= 1`.
   - **Existing `Bike`s**: All saved `Bike`s and their mileage remain visible; 1 primary `Bike` remains active for new `Ride`s while additional `Bike`s require Pro to edit or attach `v1.1` `Maintenance Schedule`s.

---

## 3. Complete Entitlement State-Transition Table

| Scenario / State | Trigger | Resulting Access State | Exact Behavior & Invariants |
| --- | --- | --- | --- |
| **Free (Default)** | Fresh install, no entitlement | `FREE` | 1 Home `Region Pack` (30d switch), First `Quest` (free) + `3` smart `Quest`s/mo, `1` `Privacy Zone`, `1` `Bike`, unlimited GPS recording + `Activity Import` + `.zip` backup |
| **Trial Day 1** | Starts 14d trial (`traverse_pro_annual`) | `PRO_TRIAL` | Full Pro access; local notification scheduled for **Day 11** (`trial_end - 3 days`); `last_verified_online` recorded |
| **Trial Day 11** | Scheduled local notification fires | `PRO_TRIAL` | Non-intrusive reminder: *"3 days left in your TraVerse Pro trial ($29.99/yr)"* with link to OS subscription management |
| **Trial Day 14 → 15 (Renewed)** | Store converts trial to paid annual | `PRO_ACTIVE` | `paid_through` updated `+1 year`; `last_verified_online` updated; uninterrupted Pro |
| **Trial Day 14 → 15 (Canceled)** | Trial ends without renewal | `FREE` (Zero Lock-In) | Graceful downgrade after any active `Ride` finishes; all downloaded packs remain viewable; all existing `Privacy Zone`s remain active |
| **Active Sub (Online)** | Verified active monthly/annual | `PRO_ACTIVE` | Full Pro; background cache refresh per RevenueCat policy (`5 min` fg / `25 hr` bg) |
| **Offline Grace (Day 1–14)** | Device offline, `effective_now <= grace_until` | `PRO_OFFLINE_GRACE` | Full Pro preserved seamlessly (overrides RevenueCat's 3-day cache cutoff); stale cache reads do **not** extend `last_verified_online` |
| **Offline Grace Expired (Day 15+)** | Offline past `max(paidThrough, lastVerified + 14d)` | `FREE` *(soft notice)* | If mid-`Ride`, stays active until `Ride` ends; afterward shows calm offline-recheck banner (no data loss, packs viewable, `Privacy Zone`s active) |
| **`Founding Lifetime`** | Verified non-consumable purchase | `PRO_LIFETIME` | Permanent Pro without offline expiration timer; remote offering flag checked only for *purchasing*, never for *honoring* existing owners |
| **Pending Purchase** | Ask-to-Buy / pending Play payment | `FREE` (`PENDING_UI`) | **Never grants Pro** prematurely; shows non-blocking pending status until store settles |
| **Refunded / Chargeback** | Store revokes entitlement | `FREE` (on next online check) | Revokes `PRO_ACTIVE` / `PRO_LIFETIME` upon next online verification; Zero Data Lock-In applies |
| **Account Switch / New Device** | User switches Apple ID / Google account or installs on new phone | Re-evaluated from store | Offline new device has no local receipt until online `Restore Purchases` or StoreKit 2 sync; `logOut` / account change clears prior cached entitlement |
| **`Restore Purchases`** | User taps Restore on Paywall/Settings | Syncs store + RevenueCat | Restores active subscription or `Founding Lifetime` cleanly; updates `paid_through` & `last_verified_online` |
| **Clock Rollback** | Device system clock moved backward | Unchanged (`effective_now` held) | `max_seen_wall_clock_ms` prevents quota reset and prevents extending expired grace; never crashes or blocks app |
| **App Reinstall** | Uninstall & reinstall | Re-evaluated + Keychain | iOS Keychain preserves Free quota counters; `Restore Purchases` / StoreKit 2 restores Pro entitlements |

---

## 4. Store Review & Zero-PII Telemetry Contract

1. **App Store & Google Play Mandatory Paywall Disclosures**:
   - Clearly display final billed price (`$29.99/year` / `$4.99/month` / `$79.99 one-time`, localized via StoreKit/Play product objects — never hardcoded strings), trial duration (`14 days`), and auto-renewal terms before the purchase CTA.
   - Visible **`Continue Free`** / close button with zero timer delay, zero fake countdowns, zero abandon popups (`D-31`), working **`Restore Purchases`** button, and direct links to **`Terms of Use (EULA)`** and **`Privacy Policy`**.
2. **Zero-PII / Zero-HealthKit Billing Telemetry (`Apple 5.1.3(i)`)**:
   - RevenueCat uses anonymous random `appUserId` (not email, not name, not `rider_id` tied to HealthKit).
   - Funnel events (`paywall_viewed`, `trial_started`, `subscription_started`, `lifetime_purchased`, `variant_id`) pass through the canonical **`Redactor`** (`ADR-003`) and contain **zero GPS coordinates, zero H3 cells, zero PII, and zero HealthKit signals**.

---

## 5. Consequences

- **Positive**: Zero billing server maintenance (`$0/mo` RevenueCat under `$2.5K` MTR, then `1%`); solves RevenueCat's 3-day offline gap with a deterministic 14-day fail-open grace window; protects `Rider` trust through Zero Data Lock-In and preserved `Privacy Zone`s; 100% unit-testable in KMP `domain-core`.
- **Trade-offs Accepted**: On a brand-new device with zero connectivity, restoring an existing subscription requires at least one online verification; local Free quotas on Android can reset on full reinstall unless Block Store is enabled — an intentional lean trade-off for a zero-backend `v1.0`.
