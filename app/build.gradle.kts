import java.net.HttpURLConnection
import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val appVersionName = (project.findProperty("versionName") as String?) ?: "1.4.0"
val appVersionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 5

// Auto-fetch official sherpa-onnx Android AAR (Kokoro ONNX TTS runtime) if missing
val sherpaAarVersion = "1.12.21"
val sherpaAarFile = file("libs/sherpa-onnx-$sherpaAarVersion.aar")
if (!sherpaAarFile.exists() || sherpaAarFile.length() < 100_000L) {
    sherpaAarFile.parentFile.mkdirs()
    val aarUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaAarVersion/sherpa-onnx-$sherpaAarVersion.aar"
    println("Axiom: Downloading sherpa-onnx Android AAR from $aarUrl ...")
    var currentUrl = aarUrl
    var redirects = 0
    while (redirects < 6) {
        val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 30_000
            readTimeout = 120_000
            setRequestProperty("User-Agent", "Axiom-Gradle-Build")
        }
        val code = conn.responseCode
        if (code in 300..399) {
            currentUrl = conn.getHeaderField("Location") ?: error("Redirect without Location header")
            conn.disconnect()
            redirects++
        } else if (code == 200) {
            conn.inputStream.use { input ->
                sherpaAarFile.outputStream().use { output -> input.copyTo(output) }
            }
            conn.disconnect()
            println("Axiom: Downloaded sherpa-onnx AAR (${sherpaAarFile.length()} bytes)")
            break
        } else {
            conn.disconnect()
            error("Failed downloading sherpa-onnx AAR: HTTP $code from $currentUrl")
        }
    }
}

android {
    namespace = "com.yashraj.axiom"
    compileSdk = 35
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.yashraj.axiom"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName

        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                // Force -O3 + ARMv8.2-A dotprod/fp16 SIMD on BOTH C and C++ (ggml quant kernels are pure C!)
                cFlags += listOf("-O3", "-DNDEBUG", "-fno-finite-math-only", "-funroll-loops", "-march=armv8.2-a+dotprod+fp16")
                cppFlags += listOf("-std=c++17", "-O3", "-DNDEBUG", "-fno-finite-math-only", "-funroll-loops", "-march=armv8.2-a+dotprod+fp16", "-fexceptions", "-frtti")
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DANDROID_STL=c++_shared",
                    "-DGGML_NATIVE=OFF",
                    "-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16",
                    "-DGGML_OPENMP=OFF",
                    "-DLLAMA_CURL=OFF",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DLLAMA_BUILD_COMMON=OFF",
                    "-DBUILD_SHARED_LIBS=OFF"
                )
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            isDebuggable = true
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

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            pickFirsts += listOf("**/libc++_shared.so")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.webkit:webkit:1.12.1")

    // On-device Kokoro ONNX TTS runtime (sherpa-onnx)
    implementation(files("libs/sherpa-onnx-$sherpaAarVersion.aar"))

    debugImplementation("androidx.compose.ui:ui-tooling")
}
