plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Layer 4 (ADR-001 / ADR-005): Thin Native Jetpack Compose App & Composition Root.
// DAG Invariant: L4 -> {L3, L2, L0}
//
// GATE #29 Stage B [READY FOR DEV]:
// NO production UI screens or Composables may be created in apps/android until
// corresponding Figma sections reach [READY FOR DEV] on page "03 · Готово к разработке".
android {
    namespace = "com.traverse.app"
    compileSdk = libs.versions.android.compile.sdk.get().toInt()
    ndkVersion = libs.versions.android.ndk.get()

    defaultConfig {
        applicationId = "com.traverse.app"
        minSdk = libs.versions.android.min.sdk.get().toInt()
        targetSdk = libs.versions.android.target.sdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":packages:presentation-core"))
    implementation(project(":packages:storage"))
    implementation(project(":packages:platform-adapters"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
