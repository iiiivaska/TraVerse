plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
}

// Layer 2 (ADR-001 / ADR-003): SQLDelight persistence (main.sqlite + isolated hk.sqlite +
// rebuildable unlocked_hexes cache + manual .zip Atlas Backup/Restore).
// DAG Invariant: L2 -> {L1, L0}
kotlin {
    jvm()
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "TraVerseStorage"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":packages:domain-core"))
            implementation(libs.sqldelight.runtime)
            implementation(libs.sqldelight.coroutines)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        iosMain.dependencies { implementation(libs.sqldelight.native.driver) }
        jvmMain.dependencies {
            implementation(libs.sqldelight.sqlite.driver)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest.dependencies {
            implementation(libs.sqldelight.sqlite.driver)
        }
    }
}

sqldelight {
    databases {
        create("MainDatabase") {
            packageName.set("com.traverse.storage.db.main")
            srcDirs.setFrom("src/commonMain/sqldelight/main")
            schemaOutputDirectory.set(file("src/commonMain/sqldelight/main/databases"))
            verifyMigrations.set(true)
        }
        create("HealthKitDatabase") {
            packageName.set("com.traverse.storage.db.hk")
            srcDirs.setFrom("src/commonMain/sqldelight/hk")
            schemaOutputDirectory.set(file("src/commonMain/sqldelight/hk/databases"))
            verifyMigrations.set(true)
        }
        create("UnlockedHexCacheDatabase") {
            packageName.set("com.traverse.storage.db.cache")
            srcDirs.setFrom("src/commonMain/sqldelight/cache")
            schemaOutputDirectory.set(file("src/commonMain/sqldelight/cache/databases"))
            verifyMigrations.set(true)
        }
    }
}
