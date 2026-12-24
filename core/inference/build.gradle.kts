plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// The engine lives outside the repo: libs/llama.cpp is fetched by
// scripts/fetch-llama-cpp.sh. When it is absent the module still compiles and
// the app still runs — it just reports "engine not built" instead of crashing.
val llamaCppDir = rootProject.file("libs/llama.cpp")

// Two ways to have the engine: the source tree (Gradle builds it), or a
// prebuilt library already sitting in jniLibs (built by
// scripts/build-native.sh). Both mean "this APK can run a model".
val prebuiltEngine = rootProject
    .file("app/src/main/jniLibs/arm64-v8a/liblocalmind_llama.so")
    .exists()
val hasSources = File(llamaCppDir, "CMakeLists.txt").exists()
val hasEngine = hasSources || prebuiltEngine
val buildFromSource = hasSources && !prebuiltEngine
val useVulkan = (project.findProperty("localmind.vulkan") as String?)?.toBoolean() ?: false

android {
    namespace = "dev.localmind.inference"
    compileSdk = 35
    ndkVersion = "27.0.12077973"

    defaultConfig {
        minSdk = 26
        buildConfigField("boolean", "NATIVE_ENGINE", hasEngine.toString())
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        if (buildFromSource) {
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DLLAMA_CPP_DIR=$llamaCppDir",
                        "-DANDROID_STL=c++_shared",
                        "-DCMAKE_BUILD_TYPE=Release",
                        "-DLM_VULKAN=${if (useVulkan) "ON" else "OFF"}",
                    )
                    cppFlags += listOf("-O3", "-fexceptions", "-frtti")
                }
            }
        }
    }

    if (buildFromSource) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        // libc++_shared is shipped by the app once; the engine links against it.
        jniLibs.useLegacyPackaging = false
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation("junit:junit:4.13.2")
}
