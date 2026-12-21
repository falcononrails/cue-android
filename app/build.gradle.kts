import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val sherpaAarVersion = "2.0.4"
val sherpaAarFile = layout.projectDirectory.file("libs/sherpa-onnx-$sherpaAarVersion.aar").asFile
val sherpaAarUrl =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaAarVersion/sherpa-onnx-$sherpaAarVersion.aar"

val downloadSherpaAar by tasks.registering {
    description = "Downloads sherpa-onnx Android AAR into app/libs/ if missing."
    group = "setup"
    outputs.file(sherpaAarFile)
    doLast {
        if (!sherpaAarFile.exists() || sherpaAarFile.length() < 1_000_000L) {
            sherpaAarFile.parentFile.mkdirs()
            logger.lifecycle("Downloading $sherpaAarUrl ...")
            URI(sherpaAarUrl).toURL().openStream().use { input ->
                sherpaAarFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(downloadSherpaAar)
}

android {
    namespace = "com.skydive.pixel"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.skydive.pixel"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Required so litert-npu-runtime-google-tensor .so libraries are extracted
            // into nativeLibraryDir for Backend.NPU(nativeLibraryDir = ...).
            useLegacyPackaging = true
            pickFirsts += listOf("**/libc++_shared.so")
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)

    // LiteRT-LM on-device VLM + Google Tensor NPU runtime
    implementation(libs.litertlm.android)
    implementation(libs.litert.npu.google.tensor)

    // Local ultra-fast STT + VAD (Parakeet TDT v3 / Moonshine + Silero VAD)
    implementation(files("libs/sherpa-onnx-$sherpaAarVersion.aar"))

    // Model download + .tar.bz2 extraction + JSON
    implementation(libs.okhttp)
    implementation(libs.gson)
    implementation(libs.commons.compress)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
