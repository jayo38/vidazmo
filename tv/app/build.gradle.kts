plugins {
    id("com.android.application")
}

// Firma: las mismas variables que la app del móvil. Sin ellas solo se puede hacer la versión de prueba
val almacen: String? = System.getenv("KEYSTORE_FILE")

android {
    namespace = "io.github.jayo38.vidazmo.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.jayo38.vidazmo.tv"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "tv-v1"
    }

    signingConfigs {
        if (almacen != null) {
            create("release") {
                storeFile = file(almacen)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.leanback:leanback-grid:1.0.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.8.0")
    // AC3, DTS y TrueHD por programa: muchos aparatos baratos no los abren, y sin esto habría que convertir
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.8.0+1")
    implementation("io.coil-kt.coil3:coil:3.4.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
