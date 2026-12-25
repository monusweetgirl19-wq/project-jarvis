import java.net.URI

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

val sherpaAarFile = file("libs/sherpa-onnx-2.0.4.aar")
val sherpaAarUrl =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"

if (!sherpaAarFile.exists()) {
    sherpaAarFile.parentFile.mkdirs()
    logger.lifecycle("Downloading sherpa-onnx 2.0.4 Android AAR for offline 'Hey Cyrus' wake word...")
    URI(sherpaAarUrl).toURL().openStream().use { input ->
        sherpaAarFile.outputStream().use { output ->
            input.copyTo(output)
        }
    }
}

android {
    namespace = "com.jarvis.wakeword"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    androidResources {
        noCompress += listOf("onnx", "txt")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(files(sherpaAarFile))

    testImplementation(libs.junit)
}
