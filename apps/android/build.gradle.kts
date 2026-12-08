plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// INVARIANT: DAG L4 -> {L3, L2, L0}.
android {
    namespace = "com.traverse.app"
    compileSdk = libs.versions.android.compile.sdk.get().toInt()
    ndkVersion = libs.versions.android.ndk.get()

    defaultConfig {
        applicationId = "com.traverse.app"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = libs.versions.android.min.sdk.get().toInt()
        targetSdk = libs.versions.android.target.sdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"

        val revenueCatAndroidKey = (
            providers.gradleProperty("traverse.revenueCatAndroidKey").orNull
                ?: System.getenv("TRAVERSE_REVENUECAT_ANDROID_KEY")
                ?: ""
            ).trim()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "TRAVERSE_REVENUECAT_ANDROID_KEY", "\"$revenueCatAndroidKey\"")

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                val valhallaSdkDir = (
                    providers.gradleProperty("traverse.androidValhallaSdkDir").orNull?.takeIf { it.isNotBlank() }
                        ?: System.getenv("TRAVERSE_ANDROID_VALHALLA_SDK_DIR")?.takeIf { it.isNotBlank() }
                        ?: "${System.getProperty("user.home")}/.cache/traverse/android-valhalla-sdk/3.9.3-ndk28-arm64-v8a"
                    )
                // INVARIANT: NDK r28 c++_static + 16 KB ELF flexible page sizes + static Valhalla 3.9.3 SDK (ADR-005 §3.1, Gate 3).
                arguments(
                    "-DANDROID_STL=c++_static",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                    "-DTV_ROUTE_WITH_VALHALLA=ON",
                    "-DValhalla_DIR=${file(valhallaSdkDir).resolve("lib/cmake/Valhalla").absolutePath}",
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    packaging {
        jniLibs {
            // INVARIANT: uncompressed 16 KB aligned .so storage required for zipalign -c -P 16.
            useLegacyPackaging = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// WHY: compress DEX only in Debug so Debug APK stays well below Gate 3 55 MiB while Release keeps direct ART mmap DEX (~23 MiB).
androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.packaging.dex.useLegacyPackaging.set(true)
    }
}

val hostJniDir = layout.buildDirectory.dir("test-jni").get().asFile
val hostNativeSource = rootProject.file("packages/platform-adapters/native")
val configureTestJni by tasks.registering(Exec::class) {
    commandLine("cmake", "-S", hostNativeSource, "-B", hostJniDir,
        "-DTV_JNI_ENABLE_ASAN=OFF", "-DTV_JNI_BUILD_TESTS=OFF")
    environment("JAVA_HOME", System.getProperty("java.home"))
}
val buildTestJni by tasks.registering(Exec::class) {
    dependsOn(configureTestJni)
    commandLine("cmake", "--build", hostJniDir, "--target", "traverse_platform_jni", "--parallel", "3")
}
tasks.withType<Test>().configureEach {
    dependsOn(buildTestJni)
    val library = hostJniDir.resolve(System.mapLibraryName("traverse_platform_jni"))
    inputs.file(library)
    systemProperty("traverse.jni.lib.path", library.absolutePath)
    jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED")
}

dependencies {
    implementation(project(":packages:presentation-core"))
    implementation("com.traverse.sdk:android:0.2.1-SNAPSHOT")
    implementation(project(":packages:storage")) {
        // WHY: Android runtime uses sqldelight-android-driver; exclude desktop sqlite-jdbc native JAR from APK budget.
        exclude(group = "org.xerial", module = "sqlite-jdbc")
    }
    implementation(project(":packages:platform-adapters"))
    implementation("com.traverse.designsystem:traverse-design-system:0.2.1")

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.sqldelight.android.driver)
    implementation(libs.revenuecat.purchases)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.sqldelight.sqlite.driver)
}
