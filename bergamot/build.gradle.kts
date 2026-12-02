// Firefox Translations (Bergamot) on-device NMT, from PlayTranslate (github.com/dominostars/playtranslate, GPL-3.0):
// its :bergamot module (JNI wrapper + CMake) with the same patched slimt fork as a submodule. Kept in PlayTranslate's
// package so the JNI symbol names stay as upstream wrote them.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.playtranslate.bergamot"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 29
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            // arm64-v8a only: slimt's int8 kernels (gemmology on NEON) are aarch64-only. Shiori ships arm64 only too.
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += "-DCMAKE_BUILD_TYPE=Release"
                arguments += "-DANDROID_STL=c++_static"
                arguments += "-DANDROID_ARM_NEON=TRUE"
                // 16 KB page alignment for Android 15+.
                arguments += "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384"
                // Build only the JNI library and its static chain, not slimt's CLI and tools.
                targets += "bergamot_jni"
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
}
