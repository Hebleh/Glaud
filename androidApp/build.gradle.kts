import javax.inject.Inject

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

    // llama.cpp runs as a program of its own, and Android only starts programs that were unpacked at installation.
    packaging.jniLibs.useLegacyPackaging = true

    buildTypes {
        debug {
            ndk { abiFilters += "x86_64" } // for the emulator
        }
    }
}

abstract class PackageLlama @Inject constructor(private val files: FileSystemOperations) : DefaultTask() {
    @get:InputFiles abstract val llama: ConfigurableFileCollection
    @get:OutputDirectory abstract val folder: DirectoryProperty

    @TaskAction
    fun copy() {
        files.sync {
            from(llama) {
                include("*.so", "llama-server")
                rename("^llama-server$", "libllama-server.so") // Android only packages files with names like this
            }
            into(folder.dir("arm64-v8a"))
        }
    }
}

val llama = configurations.create("llama") { isCanBeConsumed = false }
val packageLlama = tasks.register<PackageLlama>("packageLlama") { this.llama.from(configurations.named("llama")) }
androidComponents.onVariants { it.sources.jniLibs?.addGeneratedSourceDirectory(packageLlama, PackageLlama::folder) }

dependencies {
    llama(project(":llama", "android"))
    implementation(project(":shared"))
    implementation(libs.activity.compose)
    implementation(libs.coroutines.android)
    implementation(libs.work.runtime)
    implementation(libs.zxing.scanner)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
}
