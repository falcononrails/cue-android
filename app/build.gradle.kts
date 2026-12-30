import java.net.URI
import java.security.DigestInputStream
import java.security.MessageDigest
import java.io.OutputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val sherpaAarVersion = "2.0.4"
val sherpaAarFile = layout.projectDirectory.file("libs/sherpa-onnx-$sherpaAarVersion.aar").asFile
val sherpaAarUrl =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaAarVersion/sherpa-onnx-$sherpaAarVersion.aar"

val downloadSherpaAar = tasks.register("downloadSherpaAar") {
    description = "Downloads sherpa-onnx Android AAR into app/libs/ if missing."
    group = "setup"
    val expected = "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc"
    inputs.property("sha256", expected)
    outputs.file(sherpaAarFile)
    doLast {
        fun verified(file: File): Boolean {
            if (!file.isFile) return false
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(file.inputStream(), digest).use { it.transferTo(OutputStream.nullOutputStream()) }
            return digest.digest().joinToString("") { "%02x".format(it) } == expected
        }
        if (!verified(sherpaAarFile)) {
            sherpaAarFile.parentFile.mkdirs()
            val part = File(sherpaAarFile.parentFile, "${sherpaAarFile.name}.part")
            try {
                URI(sherpaAarUrl).toURL().openStream().use { input ->
                    part.outputStream().use { output -> input.copyTo(output) }
                }
                check(verified(part)) { "Sherpa AAR verification failed" }
                part.copyTo(sherpaAarFile, overwrite = true)
            } finally {
                part.delete()
            }
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(downloadSherpaAar)
}

android {
    namespace = "io.github.falcononrails.cue"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.falcononrails.cue"
        minSdk = 31
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 3
        versionName = "0.2.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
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
    // Bundle the Latin text model so pointing at text in an image works offline.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    // LiteRT-LM on-device VLM + Google Tensor NPU runtime
    implementation(libs.litertlm.android)
    implementation(libs.litert.npu.google.tensor)

    // Local ultra-fast STT + VAD (Parakeet TDT v3 / Moonshine + Silero VAD)
    implementation(files("libs/sherpa-onnx-$sherpaAarVersion.aar"))

    // Model download + .tar.bz2 extraction + JSON
    implementation(libs.okhttp)
    implementation(libs.gson)
    implementation(libs.commons.compress)

    androidTestImplementation(libs.androidx.test.runner)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
