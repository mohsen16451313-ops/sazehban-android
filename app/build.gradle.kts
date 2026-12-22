plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "ir.sazehban.app"
    compileSdk = 35

    defaultConfig {
        // شناسه برنامه را برای سازگاری با نصب‌های قبلی تغییر ندهید.
        // نسخه انتشار 1.30.0 (versionCode: 130)؛ هر انتشار باید versionCode بزرگ‌تر داشته باشد.
        // نسخه‌های 1.29.0 با کد 129 منتشر شده‌اند؛ این خروجی عمداً 130 است تا به‌روزرسانی نصب‌شده پذیرفته شود.
        applicationId = "ir.sazehban.mobile"
        minSdk = 26
        targetSdk = 34
        versionCode = 130
        versionName = "1.30.0"
    }

    // امضای ثابت انتشار از متغیرهای محیطی CI خوانده می‌شود.
    // کلید امضا نباید داخل مخزن یا فایل APK قرار گیرد.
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
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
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
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// Keep Room's exported schema under version control for reviewed, explicit migrations.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
