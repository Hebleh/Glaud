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
        applicationId = "app.glaud"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
    }

    // Android only starts programs that were unpacked at installation, and the localModels module comes with one.
    packaging.jniLibs.useLegacyPackaging = true

    buildTypes {
        debug {
            ndk { abiFilters += "x86_64" } // for the emulator
        }
    }
}

dependencies {
    implementation(project(":shared"))
    findProject(":localModels")?.let { runtimeOnly(it) }
    implementation(libs.activity.compose)
    implementation(libs.coroutines.android)
    implementation(libs.work.runtime)
    implementation(libs.zxing.scanner)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
}
