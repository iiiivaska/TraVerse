plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// Layer 2 (ADR-001 / ADR-005): Platform adapters (cinterop/JNI bridges, GPS, HealthKit, RevenueCat, Redactor).
// DAG Invariant: L2 -> {L1, L0}
kotlin {
    jvm()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":packages:domain-core"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.revenuecat.kmp.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
