plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "app.glaud"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        // With -Ptrial, a second app that keeps its own recordings, to try things on a phone that has real ones on it.
        val trial = providers.gradleProperty("trial").isPresent
        applicationId = if (trial) "app.glaud.trial" else "app.glaud"
        manifestPlaceholders["name"] = if (trial) "Glaud Trial" else "Glaud"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
    }

    // Android only starts programs that were unpacked at installation, and the localModels module comes with one.
    packaging.jniLibs.useLegacyPackaging = true

    // The phone only takes updates with the key of the first installation. A computer that has it in this file can update the
    // app, see docs/DEVELOPING.md. All others use a key of their own.
    val sharedKey = File(providers.systemProperty("user.home").get(), ".glaud-signing/android.keystore")
    if (sharedKey.exists()) signingConfigs.getByName("debug").storeFile = sharedKey

    buildTypes {
        debug {
            ndk { abiFilters += "x86_64" } // for the emulator
        }
        release {
            // The one to use every day: Android compiles it properly, so recording takes less power. It has the same key as
            // the debug build, so that either can replace the other without losing recordings.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(project(":shared"))
    if (findProject(":localModels") != null) runtimeOnly(project(":localModels"))
    implementation(libs.activity.compose)
    implementation(libs.coroutines.android)
    implementation(libs.work.runtime)
    implementation(libs.zxing.scanner)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
}
