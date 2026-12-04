plugins {
    alias(libs.plugins.android.library)
}

val kleidiaiDir = rootProject.layout.projectDirectory.dir("third_party/kleidiai")
val kleidiaiTarball = rootProject.layout.projectDirectory.file("kleidiai-v1.32.0-src.tar.gz")
val useLocalKleidiai = kleidiaiDir.file("CMakeLists.txt").asFile.isFile || kleidiaiTarball.asFile.isFile
val enableVulkan = providers.gradleProperty("enableVulkan").orNull != "false"
val enableKleidiai = providers.gradleProperty("enableKleidiai").orNull != "false"
val vulkanSdk = providers.environmentVariable("VULKAN_SDK").orNull
    ?.takeIf { it.isNotBlank() }?.let { rootProject.file(it).invariantSeparatorsPath }.orEmpty()

val extractKleidiai by tasks.registering {
    onlyIf { !kleidiaiDir.file("CMakeLists.txt").asFile.isFile && kleidiaiTarball.asFile.isFile }
    doLast {
        val staging = layout.buildDirectory.dir("kleidiai-extract").get().asFile
        staging.deleteRecursively()
        staging.mkdirs()
        project.copy {
            from(tarTree(kleidiaiTarball.asFile))
            into(staging)
        }
        val root = staging.listFiles()?.firstOrNull { it.isDirectory && it.resolve("CMakeLists.txt").isFile }
            ?: error("KleidiAI tarball does not contain a CMakeLists.txt")
        kleidiaiDir.asFile.deleteRecursively()
        root.copyRecursively(kleidiaiDir.asFile, overwrite = true)
        staging.deleteRecursively()
    }
}

tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") }.configureEach {
    dependsOn(extractKleidiai)
}

android {
    namespace = "org.offlinetranslator.llama"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        minSdk = 26
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DCMAKE_CXX_STANDARD=17",
                    "-DCMAKE_ANDROID_STL_TYPE=c++_shared",
                    "-DBUILD_SHARED_LIBS=ON",
                    "-DLLAMA_BUILD_APP=OFF",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_TOOLS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DLLAMA_BUILD_COMMON=ON",
                    "-DLLAMA_OPENSSL=OFF",
                    "-DLLAMA_SUBPROCESS=OFF",
                    "-DGGML_NATIVE=OFF",
                    "-DGGML_BACKEND_DL=$enableVulkan",
                    "-DGGML_CPU_ALL_VARIANTS=OFF",
                    "-DGGML_LLAMAFILE=OFF",
                    "-DGGML_VULKAN=$enableVulkan",
                    "-DGGML_OPENCL=OFF",
                    "-DGGML_OPENMP=OFF",
                    "-DGGML_CPU_KLEIDIAI=$enableKleidiai",
                    "-DGGML_USE_CPU_REPACK=ON",
                    "-DTRANSLATOR_VULKAN=$enableVulkan"
                )
                if (useLocalKleidiai) {
                    arguments += "-DFETCHCONTENT_SOURCE_DIR_KLEIDIAI=${kleidiaiDir.asFile.invariantSeparatorsPath}"
                }
                if (enableVulkan) {
                    arguments += "-DTRANSLATOR_VULKAN_SDK=$vulkanSdk"
                }
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets {
        named("main") {
            java.srcDir("${rootProject.projectDir}/third_party/llama.cpp/examples/llama.android/lib/src/main/java")
        }
    }
    buildFeatures { buildConfig = true }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
}
