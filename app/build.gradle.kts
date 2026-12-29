plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// GitHub Actions assigns a monotonically increasing run number for every build.
val ciVersionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.takeIf { it > 130 } ?: 131
// Optional ABI restriction is used only for the owner device-test APK; emulator instrumentation stays universal.
val ownerDeviceAbi = providers.gradleProperty("sazehbanOwnerDeviceAbi").orNull?.trim()?.takeIf { it.isNotEmpty() }

android {
    namespace = "ir.sazehban.app"
    compileSdk = 36

    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Keep the application ID stable for updates to existing installations.
        // Increment versionName for each reviewed product release; CI supplies a unique versionCode.
        applicationId = "ir.sazehban.mobile"
        // The owner-only Vulkan test build uses Vulkan 1.1 (Android 10/API 29+); regular builds retain API 26.
        minSdk = if (ownerDeviceAbi != null) 29 else 26
        targetSdk = 34
        versionCode = ciVersionCode
        versionName = "1.34.0"
        ownerDeviceAbi?.let { abi -> ndk { abiFilters.add(abi) } }
    }

    // Stable release signing is loaded from CI environment variables.
    // Never store signing keys in the repository or APK.
    val signingStorePath = System.getenv("ANDROID_KEYSTORE_PATH")
    if (!signingStorePath.isNullOrBlank()) {
        signingConfigs {
            create("stableRelease") {
                storeFile = file(signingStorePath)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
        buildTypes {
            getByName("release") {
                signingConfig = signingConfigs.getByName("stableRelease")
                isMinifyEnabled = false
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

// Kotlin 2.4 uses the typed compilerOptions DSL; keep bytecode target aligned with Java 17.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    androidTestImplementation(composeBom)
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // Room 2.8.5 supports modern Kotlin/KSP2 processing; keep runtime, KTX and compiler aligned.
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Bundled on-device image labeling model; no cloud image upload is performed.
    implementation("com.google.mlkit:image-labeling:17.0.9")
    // Optional on-device Persian/Arabic OCR; language models are downloaded on demand.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("androidx.media3:media3-transformer:1.9.0")
    implementation("androidx.media3:media3-effect:1.9.0")
    // On-device generative language model runtime; model weights are imported separately, never bundled in the APK.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    // Native on-device Stable Diffusion runtime. Owner-device APK builds must use the
    // Vulkan-enabled AAR produced and verified by the pinned native workflow; never
    // silently fall back to the published CPU-only Maven artifact for device testing.
    val localVulkanAar = file("libs/library-release.aar")
    if (ownerDeviceAbi != null) {
        check(localVulkanAar.isFile && localVulkanAar.length() > 1_000_000L) {
            "Owner-device APK requires the verified local Vulkan AAR at app/libs/library-release.aar."
        }
        implementation(files(localVulkanAar))
    } else {
        implementation("com.llamatik:library:1.10.1")
    }
    // Fully offline speech recognition/synthesis runtime; voice models execute in-process.
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v2.0.4")
    // OkHttp DNS pinning prevents DNS rebinding between address validation and connection.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// Keep Room's exported schema under version control for reviewed, explicit migrations.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
