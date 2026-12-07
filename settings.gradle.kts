pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "TraVerse"

// Layer-0 Autonomous Split-Push SDKs (ADR-005: Gradle Composite Builds)
// Unified native linking (-Ptraverse.unifiedNative=true in gradle.properties) disables
// per-SDK externalNativeBuild so Gradle never packages duplicate .so binaries.
includeBuild("packages/ride-recording-core")
includeBuild("packages/offline-routing-core")
includeBuild("packages/map-fog-engine")

// Conditional includeBuild for Track 1B (#46) packages/design-system to ensure zero merge conflict
if (file("packages/design-system/settings.gradle.kts").exists()) {
    includeBuild("packages/design-system")
}

// Monorepo Layer 1–4 Modules (ADR-001 strict acyclic DAG)
include(":packages:domain-core")
include(":packages:storage")
include(":packages:platform-adapters")
include(":packages:presentation-core")
include(":apps:android")
include(":tests:integration-e2e")
