plugins {
    id("com.android.application") // AGP 9 já inclui o Kotlin
}

android {
    namespace = "com.figurinhas.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.figurinhas.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 6
        versionName = "0.6"
        // o FFmpeg usado só existe para 64 bits
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.activity:activity:1.11.0")
    // remover fundo: o modelo é baixado pelo Google Play Services, não vai no APK
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-video:8.1.9")
}
