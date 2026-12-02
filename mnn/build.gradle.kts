// On-device LLM runtime (Alibaba MNN), from PlayTranslate (github.com/dominostars/playtranslate, GPL-3.0): its :mnn
// module (JNI + CMake + Kotlin engine wrapper) with the same patched MNN fork as a submodule. Kept in PlayTranslate's
// package so the JNI symbol names stay as upstream wrote them.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.playtranslate.mnn"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 29
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            // arm64 only, like Shiori and :bergamot.
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += "-DCMAKE_BUILD_TYPE=Release"
                arguments += "-DBUILD_SHARED_LIBS=ON"
                arguments += "-DMNN_BUILD_LLM=ON"
                arguments += "-DMNN_LOW_MEMORY=ON"
                arguments += "-DMNN_CPU_WEIGHT_DEQUANT_GEMM=ON"
                arguments += "-DMNN_SUPPORT_TRANSFORMER_FUSE=ON"
                arguments += "-DMNN_ARM82=ON"
                arguments += "-DMNN_USE_LOGCAT=ON"
                // 16 KB page alignment for Android 15+.
                arguments += "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384"
            }
        }
    }
    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
