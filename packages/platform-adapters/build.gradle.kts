import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.testing.Test

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// INVARIANT: L2 -> {L1, L0}; RevenueCat SDK is bridged via RevenueCatClient so jvm() tests run without Android/iOS runtime.
kotlin {
    jvm()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":packages:domain-core"))
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

tasks.named<Copy>("jvmProcessResources") {
    from(layout.projectDirectory.file("proguard/consumer-rules.pro")) {
        into("META-INF/proguard")
        rename { "traverse-platform-adapters.pro" }
    }
}

tasks.withType<Test>().configureEach {
    System.getProperty("traverse.jni.lib.dir")?.let { dir ->
        jvmArgs("-Djava.library.path=$dir")
        systemProperty("traverse.jni.lib.dir", dir)
    }
    System.getProperty("traverse.jni.lib.path")?.let {
        systemProperty("traverse.jni.lib.path", it)
    }
}
