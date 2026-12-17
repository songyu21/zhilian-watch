plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.cherycontrol"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.cherycontrol.watch"
        minSdk = 26
        targetSdk = 35
        versionCode = 8
        versionName = "0.3.4"
    }

    signingConfigs {
        val storePath = System.getenv("WATCH_KEYSTORE")
        if (!storePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(storePath)
                storePassword = System.getenv("WATCH_STORE_PASSWORD")
                keyAlias = System.getenv("WATCH_KEY_ALIAS")
                keyPassword = System.getenv("WATCH_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(files("libs/chery-full.jar"))
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.core:core:1.13.1")
}
