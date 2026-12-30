import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// INVARIANT: DAG L4 -> {L3, L2, L0}.
fun resolveAndroidConfig(
    propName: String,
    envName: String,
    defaultValue: String = "",
): String {
    val fromProp = providers.gradleProperty(propName).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: providers.gradleProperty(envName).orNull?.trim()?.takeIf { it.isNotEmpty() }
    val fromEnv = System.getenv(envName)?.trim()?.takeIf { it.isNotEmpty() }
    return fromProp ?: fromEnv ?: defaultValue
}

fun escapeBuildConfigString(raw: String): String =
    raw
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\r", "\\r")
        .replace("\n", "\\n")

android {
    namespace = "com.traverse.app"
    compileSdk = libs.versions.android.compile.sdk.get().toInt()
    ndkVersion = libs.versions.android.ndk.get()

    val releaseKeystorePathRaw = resolveAndroidConfig("traverse.androidKeystorePath", "TRAVERSE_ANDROID_KEYSTORE_PATH")
    val releaseKeystorePassword = resolveAndroidConfig("traverse.androidKeystorePassword", "TRAVERSE_ANDROID_KEYSTORE_PASSWORD")
    val releaseKeyAlias = resolveAndroidConfig("traverse.androidKeyAlias", "TRAVERSE_ANDROID_KEY_ALIAS")
    val releaseKeyPassword = resolveAndroidConfig("traverse.androidKeyPassword", "TRAVERSE_ANDROID_KEY_PASSWORD")
    val releaseKeystoreFile = releaseKeystorePathRaw
        .takeIf { it.isNotEmpty() }
        ?.let { raw ->
            if (raw.startsWith("~/")) {
                File(System.getProperty("user.home"), raw.removePrefix("~/"))
            } else {
                file(raw)
            }
        }
    val hasReleaseSigning = releaseKeystoreFile != null &&
        releaseKeystoreFile.isFile &&
        releaseKeystorePassword.isNotEmpty() &&
        releaseKeyAlias.isNotEmpty() &&
        releaseKeyPassword.isNotEmpty()

    defaultConfig {
        applicationId = "com.traverse.app"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = libs.versions.android.min.sdk.get().toInt()
        targetSdk = libs.versions.android.target.sdk.get().toInt()
        versionCode = 2
        versionName = "1.0.0"

        val revenueCatAndroidKey = resolveAndroidConfig(
            propName = "traverse.revenueCatAndroidKey",
            envName = "TRAVERSE_REVENUECAT_ANDROID_KEY",
        )
        val regionPackCdnUrl = resolveAndroidConfig(
            propName = "traverse.regionPackCdnUrl",
            envName = "TRAVERSE_REGION_PACK_CDN_URL",
            defaultValue = "https://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev",
        )
        val privacyPolicyUrl = resolveAndroidConfig(
            propName = "traverse.privacyPolicyUrl",
            envName = "TRAVERSE_PRIVACY_POLICY_URL",
            defaultValue = "https://traverse-bike.pages.dev/privacy",
        )
        val termsOfUseUrl = resolveAndroidConfig(
            propName = "traverse.termsOfUseUrl",
            envName = "TRAVERSE_TERMS_OF_USE_URL",
            defaultValue = "https://traverse-bike.pages.dev/terms",
        )
        val sentryEuDsn = resolveAndroidConfig(
            propName = "traverse.sentryEuDsn",
            envName = "TRAVERSE_SENTRY_EU_DSN",
        )

        buildConfigField("String", "TRAVERSE_REVENUECAT_ANDROID_KEY", "\"${escapeBuildConfigString(revenueCatAndroidKey)}\"")
        buildConfigField("String", "TRAVERSE_REGION_PACK_CDN_URL", "\"${escapeBuildConfigString(regionPackCdnUrl)}\"")
        buildConfigField("String", "TRAVERSE_PRIVACY_POLICY_URL", "\"${escapeBuildConfigString(privacyPolicyUrl)}\"")
        buildConfigField("String", "TRAVERSE_TERMS_OF_USE_URL", "\"${escapeBuildConfigString(termsOfUseUrl)}\"")
        buildConfigField("String", "TRAVERSE_SENTRY_EU_DSN", "\"${escapeBuildConfigString(sentryEuDsn)}\"")
        manifestPlaceholders["traverseRegionPackCdnUrl"] = regionPackCdnUrl.replace("\r", "").replace("\n", "")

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

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = releaseKeystoreFile
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    packaging {
        jniLibs {
            // INVARIANT: uncompressed 16 KB aligned .so storage required for zipalign -c -P 16.
            useLegacyPackaging = false
        }
    }

    androidResources {
        // INVARIANT: keep bundled world-overview-z0-z6.pmtiles and studio WebP turntable frames uncompressed for fast AssetManager streaming.
        noCompress += listOf("pmtiles", "webp")
    }

    sourceSets {
        getByName("main") {
            assets.srcDirs("src/main/assets", "../../assets/basemap", "../../assets/map-resources")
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

abstract class SyncGarageBikeAssetsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fsOps: FileSystemOperations

    @TaskAction
    fun sync() {
        val target = File(outputDir.get().asFile, "garage-bikes")
        fsOps.sync {
            from(sourceDir.get().asFile)
            into(target)
        }
    }
}

// WHY: compress DEX only in Debug so Debug APK stays well below Gate 3 55 MiB while Release keeps direct ART mmap DEX (~23 MiB).
androidComponents {
    onVariants { variant ->
        val capName = variant.name.replaceFirstChar { it.uppercaseChar() }
        val syncTask = tasks.register<SyncGarageBikeAssetsTask>("sync${capName}GarageBikeAssets") {
            sourceDir.set(rootProject.layout.projectDirectory.dir("assets/garage-bikes"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(
            syncTask,
            SyncGarageBikeAssetsTask::outputDir,
        )
    }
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
    implementation("com.traverse.sdk:android:1.0.0")
    implementation(project(":packages:storage")) {
        // WHY: Android runtime uses sqldelight-android-driver; exclude desktop sqlite-jdbc native JAR from APK budget.
        exclude(group = "org.xerial", module = "sqlite-jdbc")
    }
    implementation(project(":packages:platform-adapters"))
    implementation("com.traverse.designsystem:traverse-design-system:1.0.0")

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.sqldelight.android.driver)
    implementation(libs.revenuecat.purchases)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.sqldelight.sqlite.driver)
}
