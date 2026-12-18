plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.media.companion"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.media.companion"
        minSdk = 26
        targetSdk = 34
        // CI (GitHub Actions) stamps every build with a rising number, so each push
        // is automatically "newer" than the last and phones can update themselves
        // without anybody editing a version by hand. 1000 is above every build ever
        // installed in the field (codes 16 and 27), so Android accepts the update.
        val ciRun = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        versionCode = if (ciRun != null) 1000 + ciRun else 16
        versionName = if (ciRun != null) "2.6.$ciRun" else "2.6-local"
    }

    // Release signing key comes from CI secrets (never committed — this repo is
    // public). Without it the release build is simply left unsigned and CI
    // falls back to the debug APK exactly as before.
    val ksPath = System.getenv("RELEASE_KEYSTORE_PATH")
    signingConfigs {
        if (!ksPath.isNullOrEmpty()) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isDebuggable = false
            if (!ksPath.isNullOrEmpty()) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions { jvmTarget = "1.8" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    // Schedules the optional 12-hour follow-up SMS so it survives Doze and
    // reboots without needing an always-exact alarm.
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
