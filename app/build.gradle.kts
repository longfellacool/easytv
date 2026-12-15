plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.easytv"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.easytv"
        minSdk = 24
        targetSdk = 36
        // Every online build gets the next number, so the app can tell when a newer one exists.
        val build = providers.environmentVariable("BUILD_NUMBER").orNull?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "1.$build"
        // Where the app looks for updates: the GitHub repository this was built from.
        val repo = providers.environmentVariable("GITHUB_REPOSITORY").orNull ?: "longfellacool/easytv"
        buildConfigField("String", "UPDATE_REPO", "\"$repo\"")
        // TV boxes, Fire TV and phones are ARM; leaving out x86 keeps the download smaller.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }

    // Two apps from the same code: Easy TV for TVs and Easy TV Mobile for phones and tablets.
    // They have different package names, so both can be installed and each updates itself.
    flavorDimensions += "device"
    productFlavors {
        create("tv") {
            dimension = "device"
            resValue("string", "app_name", "Easy TV")
            buildConfigField("boolean", "IS_MOBILE", "false")
            buildConfigField("String", "APK_NAME", "\"EasyTV.apk\"")
        }
        create("mobile") {
            dimension = "device"
            applicationIdSuffix = ".mobile"
            resValue("string", "app_name", "Easy TV Mobile")
            buildConfigField("boolean", "IS_MOBILE", "true")
            buildConfigField("String", "APK_NAME", "\"EasyTVMobile.apk\"")
        }
    }

    signingConfigs {
        // The permanent key. Android only accepts an update signed with the same key as the
        // installed app, so every build must use this one. Provided by GitHub secrets.
        create("release") {
            val path = providers.environmentVariable("KEYSTORE_PATH").orNull
            if (path != null) {
                storeFile = file(path)
                storeType = "PKCS12"
                storePassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
                keyAlias = "easytv"
                keyPassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (providers.environmentVariable("KEYSTORE_PATH").orNull != null) {
                signingConfigs.getByName("release")
            } else {
                // No permanent key available (e.g. building on your own computer).
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        // Native libraries are compressed in the APK to keep the update download small.
        jniLibs { useLegacyPackaging = true }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.zxing.core)
    // Phone and tablet app only: Google's QR scanner for "Link another device" (no camera permission needed).
    "mobileImplementation"(libs.code.scanner)
    // Phone and tablet app only: Chromecast / Google TV casting.
    "mobileImplementation"("com.google.android.gms:play-services-cast-framework:22.0.0")
    "mobileImplementation"("androidx.mediarouter:mediarouter:1.7.0")
    // Nuvio's FFmpeg audio decoder for Media3 (from NuvioPlusIPTV, GPL-3.0; see libs/NUVIO-FFMPEG-NOTICE.md):
    // plays Dolby Digital, Dolby Digital Plus, DTS and TrueHD sound that TV boxes can't decode themselves.
    implementation(libs.media3.decoder)
    implementation(files("libs/nuvio-decoder-ffmpeg.aar"))
}
