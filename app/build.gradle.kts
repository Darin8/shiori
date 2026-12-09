plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.shiori"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.retromine"
        minSdk = 33
        targetSdk = 36
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "0.1-dev"
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing is configured only when all four env vars are set (CI);
    // otherwise assembleRelease still works and produces an unsigned APK.
    val signingEnv = listOf(
        "SIGNING_KEYSTORE_PATH", "SIGNING_STORE_PASSWORD",
        "SIGNING_KEY_ALIAS", "SIGNING_KEY_PASSWORD",
    ).associateWith { System.getenv(it).orEmpty() }
    val hasReleaseSigning = signingEnv.values.all { it.isNotBlank() }
    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(signingEnv.getValue("SIGNING_KEYSTORE_PATH"))
                storePassword = signingEnv.getValue("SIGNING_STORE_PASSWORD")
                keyAlias = signingEnv.getValue("SIGNING_KEY_ALIAS")
                keyPassword = signingEnv.getValue("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false // reflection, JNI and ONNX runtime make R8 risky
            isDebuggable = false
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    // The AnkiDroid API artifact ships a lint rule (meant for AnkiDroid itself) that is
    // fatal and blocks lintVitalRelease; it is irrelevant for this app.
    lint { disable += "DirectSystemCurrentTimeMillisUsage" }

    testOptions { unitTests { isReturnDefaultValues = true; isIncludeAndroidResources = true } }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.github.ankidroid:Anki-Android:api-v1.1.0")
    implementation("androidx.core:core:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-adaptive-navigation-suite")
    implementation("androidx.activity:activity-compose:1.11.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
