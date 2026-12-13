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
    implementation(libs.anki.api)
    implementation(libs.androidx.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.onnxruntime.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.activity.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // The desktop runtime lets unit tests run the bundled speech model on the JVM.
    testImplementation(libs.onnxruntime.jvm)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    // MlKitOcrEngine is an OCR comparison benchmark (OcrBenchmark, AlignmentDebug); the app itself uses Meiki.
    androidTestImplementation(libs.mlkit.text.recognition.japanese)
}
