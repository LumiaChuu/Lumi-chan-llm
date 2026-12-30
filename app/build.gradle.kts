plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
    alias(libs.plugins.jetbrains.kotlin.compose)
}

android {
    namespace = "dev.lumia.lumichan"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.lumia.lumichan"
        minSdk = 33
        targetSdk = 36
        versionCode = 19
        versionName = "0.14.0"

        // The upstream Android binding currently ships arm64-v8a and x86_64.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildFeatures {
        compose = true
    }

    signingConfigs {
        getByName("debug") {
            // Public debug-only key committed on purpose so every CI build uses
            // the same certificate and APK updates install without uninstalling.
            storeFile = rootProject.file("keystore/lumi-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // GGML_BACKEND_DL loads CPU backend variants with dlopen() from
    // ApplicationInfo.nativeLibraryDir, so JNI libraries must stay extracted
    // on disk. The manifest also explicitly sets android:extractNativeLibs.
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        jvmToolchain(17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation(libs.androidx.core.ktx)
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation(libs.androidx.datastore.preferences)
    implementation(project(":llama"))

    testImplementation(libs.junit)
    // Android's org.json stubs throw in local JVM tests; use the compatible
    // JSON implementation so CloudLlmEngine's real payload code is exercised.
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
