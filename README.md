# Offline Translator for Android

An Android app for downloading/importing two translation GGUF models and translating text locally with llama.cpp.

## Requirements

- Linux, macOS, or Windows as the build host
- Android SDK 36 and Build Tools 36.0.0
- Android NDK 27.0.12077973
- CMake 3.31.6
- JDK 17 or newer; CI uses Temurin JDK 21
- The project uses the AndroidX/Android Gradle Plugin 9.3.1 generation and Gradle 9.6.1 wrapper. AGP 9 handles Kotlin support through its built-in Kotlin integration.

All three hosts build the same Android APK for `arm64-v8a` only. The output is an Android app, not a desktop app. An Android arm64 device is needed to install and run it, but building and linting do not need a device or a working ADB connection. An offline or unavailable ADB device does not prevent these tasks.

Initialize the [llama.cpp submodule](#llamacpp-submodule) before building. The first native build compiles it. Vulkan GPU offload and runtime-dispatched KleidiAI CPU kernels are enabled by default; OpenCL is disabled. At runtime, model layers are offloaded to Vulkan when available; if GPU initialization fails, loading automatically falls back to the CPU backend.

### Android SDK setup

Install Android Studio or the standalone Android SDK Command-line Tools. In Android Studio, use SDK Manager to find the SDK directory and install the Command-line Tools. Set `JAVA_HOME` to your JDK for command-line builds.

Gradle locates the Android SDK through `ANDROID_HOME` or `sdk.dir` in the repository root's `local.properties`. Android Studio can create `local.properties` when opening the project. Use the actual SDK directory shown by SDK Manager if it differs from the examples below.

On Linux or macOS, install the required SDK packages from a Bash-compatible shell:

```bash
export ANDROID_HOME="$HOME/Android/Sdk" # Typical Linux location
# On macOS, use this instead:
# export ANDROID_HOME="$HOME/Library/Android/sdk"

"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --licenses
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" \
  "platforms;android-36" "build-tools;36.0.0" \
  "ndk;27.0.12077973" "cmake;3.31.6"
```

For example, a Linux `local.properties` can contain:

```properties
sdk.dir=/home/your-user/Android/Sdk
```

On Windows, use PowerShell:

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA/Android/Sdk"
& "$env:ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager.bat" --licenses
& "$env:ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager.bat" `
  "platforms;android-36" "build-tools;36.0.0" `
  "ndk;27.0.12077973" "cmake;3.31.6"
```

Use forward slashes for Windows paths in `local.properties`:

```properties
sdk.dir=C:/Users/your-user/AppData/Local/Android/Sdk
```

### Host dependencies for Vulkan

The default Vulkan build requires a [LunarG Vulkan SDK](https://vulkan.lunarg.com/sdk/home) for your build host and the `VULKAN_SDK` environment variable pointing to its platform directory. The SDK must contain Vulkan headers, SPIRV-Headers, and a working host `glslc` shader compiler. CI pins SDK `1.4.350.0`, which is available on all three platforms. The host also needs a C/C++ compiler to build the shader generator.

CPU-only builds (`-PenableVulkan=false`) skip the Vulkan SDK and host compiler checks; the Android SDK, NDK, CMake, and JDK are still required.

On Linux, install a host compiler, unpack the Linux Vulkan SDK, and source its environment script. For example, on Debian or Ubuntu:

```bash
sudo apt-get update
sudo apt-get install build-essential
source /path/to/1.4.350.0/setup-env.sh
# VULKAN_SDK normally points to /path/to/1.4.350.0/x86_64
```

On macOS, install Apple's Command Line Tools and the macOS Vulkan SDK, then set its platform directory:

```bash
xcode-select --install
export VULKAN_SDK="$HOME/VulkanSDK/1.4.350.0/macOS"
```

Use your actual installation path. Linux and macOS use the host `cc` and `c++` compilers. The SDK tools must run on the build host; the APK's `arm64-v8a` target ABI does not determine which host SDK to install.

On Windows:

1. Install Visual Studio 2022 Build Tools with the **Desktop development with C++** workload, including the MSVC x64/x86 build tools and a Windows SDK. The host shader generator needs `cl`, `rc`, and `mt`.
2. Install the [LunarG Vulkan SDK](https://vulkan.lunarg.com/sdk/home#windows). Prefer the default path without spaces, such as `C:/VulkanSDK/<version>`. The installer normally sets `VULKAN_SDK`; if needed, set it to your SDK directory in the build shell, for example `$env:VULKAN_SDK = "C:/VulkanSDK/1.4.350.0"`.
3. Open a new **x64 Native Tools Command Prompt for VS 2022** after installation. From that prompt, run `powershell -NoExit` to start PowerShell with the initialized MSVC and Windows SDK environment, then run the `gradlew.bat` commands below from the repository root.

Use short paths without spaces or semicolons for the Windows checkout, Android SDK, and Vulkan SDK. In particular, the upstream Windows shader generator cannot execute `glslc.exe` from a path with spaces; configuration reports this before building shaders.

After installing tools or changing environment variables, stop existing Gradle daemons so the next build receives the updated host environment:

```bash
./gradlew --stop
```

```powershell
.\gradlew.bat --stop
```

### Build and lint

Run these commands from the repository root. On Linux or macOS:

```bash
./gradlew :app:assembleDebug :app:lintDebug
```

On Windows, use PowerShell, with the initialized VS developer environment for Vulkan builds:

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug
```

Debug APKs are written to `app/build/outputs/apk/debug/`. These tasks only build and lint; they do not run device tests, call ADB, or install the app. You can also open the project in Android Studio and build `app`, provided it receives the same SDK and host tool environment.

To build without Vulkan, including on hosts without the extra Vulkan tools:

```bash
./gradlew :app:assembleDebug :app:lintDebug -PenableVulkan=false
```

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug "-PenableVulkan=false"
```

KleidiAI remains enabled in CPU-only builds. Its source is selected in this order: `third_party/kleidiai`, the repository root's `kleidiai-v1.32.0-src.tar.gz` (extracted locally), then an upstream download of the fixed `v1.32.0` release if neither local source is available. Disable it with `-PenableKleidiai=false` if needed. Initial Gradle, SDK, submodule, and native dependency setup can require network access; having no device connected does not imply a fully offline build.

An optional release build does not require a keystore:

```bash
./gradlew :app:assembleRelease
```

```powershell
.\gradlew.bat :app:assembleRelease
```

Release APKs are written to `app/build/outputs/apk/release/`. Without release signing configuration in `keystore.properties`, the APK is unsigned and must be signed before installation. If that file supplies the release signing configuration, the build signs the APK.

### Vulkan SDK configuration

CMake looks for Vulkan headers, SPIRV-Headers, and `glslc` only inside `VULKAN_SDK`. It reports missing or incomplete SDK installations before the native build starts. SDK layouts with either `include`/`bin` or Windows-style `Include`/`Bin` directories are supported. SPIRV-Headers may use `spirv/unified1/spirv.hpp`, `spirv-headers/spirv.hpp`, or `spirv.hpp`; the project supplies its CMake package interface for these headers.

Only the shader generator runs on the host. The Android Vulkan backend explicitly links the NDK's `android-28` Vulkan loader stub, not a desktop Vulkan library. No desktop Vulkan runtime is bundled in the APK; Vulkan use on the device still requires a compatible vendor driver. The nested shader build reuses the parent build's absolute Ninja path.

Gradle passes the SDK directory to CMake as a build input so changing `VULKAN_SDK` selects a new native configuration. Vulkan dependencies are not discovered from system directories, Homebrew, or `PATH`.

The backend switches are Gradle properties:

| Property | Default | Purpose |
| --- | --- | --- |
| `enableVulkan` | `true` | Set to `false` to build without Vulkan and its host tools. |
| `enableKleidiai` | `true` | Set to `false` to disable KleidiAI CPU kernels. |

### Continuous integration

The [build workflow](.github/workflows/build.yml) builds and lints release APKs in a six-job matrix: Linux, macOS, and Windows, each with Vulkan enabled and disabled. KleidiAI stays enabled in every job. Vulkan jobs use [jakoch/install-vulkan-sdk-action](https://github.com/jakoch/install-vulkan-sdk-action) to install the pinned SDK and export `VULKAN_SDK`; Windows also initializes MSVC. CI uses JDK 21 and the Android tool versions above, and uploads each successful job's release APK with the host and Vulkan setting in the artifact name. CI does not run device tests or deploy the app.

#### Build caches

The Vulkan SDK installation is already cached by the SDK action for each host and SDK version. CI also caches `llama/.cxx` and `llama/build/intermediates/cxx`, including the host shader generator, generated Vulkan shaders, native object files, and native libraries. The cache key includes the runner OS and architecture, runner image version, workspace and tool installation paths, Vulkan setting, llama.cpp commit, and hashes of the Gradle and native build configuration and project C++ sources. Native caches are restored only for matching inputs; changes to these inputs start a fresh native build.

CI sets tracked llama.cpp source timestamps to the pinned submodule commit's timestamp before restoring the cache, so a fresh checkout does not cause Ninja to regenerate unchanged Vulkan shaders. Gradle's build cache is also enabled and persisted by `setup-gradle` for cacheable Gradle tasks. The first build for each cache key populates the cache; subsequent builds can reuse it, including after changes limited to the app's Kotlin code or resources. Actual time savings depend on the cache hit and restore time.

#### Release signing with GitHub Actions secrets

Add these repository secrets under **Settings → Secrets and variables → Actions → New repository secret**:

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded contents of your release keystore file. |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password. |
| `ANDROID_KEY_ALIAS` | Alias of the signing key inside the keystore. |
| `ANDROID_KEY_PASSWORD` | Password of that key; use the keystore password if they are the same. |

Use the same release keystore and alias for future app updates. If you need a new key, create one with the JDK's `keytool` (the command prompts for passwords and certificate details):

```bash
keytool -genkeypair -keystore release.jks -alias release -keyalg RSA -keysize 4096 -validity 10000
```

Encode the keystore with Python 3, using `python3` instead of `python` if needed on your host, and copy the output into `ANDROID_KEYSTORE_BASE64`:

```bash
python -c "import base64, pathlib; print(base64.b64encode(pathlib.Path('release.jks').read_bytes()).decode('ascii'))"
```

On pushes and manual workflow runs, CI restores the keystore in the runner's temporary directory and creates `keystore.properties` for Gradle. With all four secrets configured, the uploaded release APKs are signed and can be installed directly. If all four secrets are absent, CI builds unsigned APKs; a partial signing configuration fails the job with the missing secret names. Pull request builds always produce unsigned APKs and skip the signing secrets. CI removes the temporary keystore and properties file even if the build fails.

## Models

The app downloads the selected model from ModelScope or imports a file selected through Android's document picker. Installed models are stored in the app-specific external files directory:

`Android/data/org.offlinetranslator/files/models`

The installer checks the expected byte size and SHA-256 hash before making a model available. Interrupted downloads keep a partial file and resume with HTTP Range requests when the server supports them.

- Hy-MT3 1.8B: `Hy-MT3-1.8B-Q4_K_M.gguf` (~1.35 GB)
- Index Translate 2B: `Index-Translate-2B.Q4_K_M.gguf` (~1.31 GB)

The app needs additional free RAM to load a model. A device may fail to load or run these models if available memory is insufficient.

## llama.cpp submodule

Clone the app with submodules initialized:

```bash
git clone --recurse-submodules <repository-url>
```

If the repository was cloned without submodules:

```bash
git submodule update --init --recursive
```
