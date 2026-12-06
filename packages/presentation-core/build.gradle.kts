plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.skie)
}

// Layer 3 (ADR-001): Shared KMP ViewModels + StateFlow exported via Touchlab SKIE.
// DAG Invariant: L3 -> L1 ONLY (zero dependency on storage, platform-adapters, or L0 SDKs).
kotlin {
    jvm()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":packages:domain-core"))
            api(libs.androidx.lifecycle.viewmodel)
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
