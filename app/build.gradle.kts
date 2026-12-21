import java.util.Properties

plugins {
    id("com.android.application") // AGP 9 já inclui o Kotlin
}

// Chave de assinatura fora do repositório (ver README). Sem ela, a release sai sem assinatura.
val signing = File(System.getProperty("user.home"), ".krommo/keystore.properties")
    .takeIf { it.exists() }
    ?.let { file -> Properties().apply { file.inputStream().use { load(it) } } }

android {
    namespace = "com.figurinhas.app" // pacote do código; o do app instalado é o applicationId
    compileSdk = 36

    defaultConfig {
        // não pode mudar depois do lançamento: seria outro app para o Android
        applicationId = "com.pedropaulo.krommo"
        minSdk = 24
        targetSdk = 36
        versionCode = 9
        versionName = "0.9.0"
    }

    signingConfigs {
        if (signing != null) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            // instala ao lado da versão oficial, sem misturar os dados
            applicationIdSuffix = ".debug"
            // o FFmpeg usado só existe para 64 bits; x86_64 é o do emulador
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            // celulares de 64 bits; os x86_64 são praticamente só emuladores
            ndk { abiFilters += listOf("arm64-v8a") }
        }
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
