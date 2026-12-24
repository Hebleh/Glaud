import javax.inject.Inject
import org.gradle.internal.os.OperatingSystem
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

val os: OperatingSystem = OperatingSystem.current()

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    android {
        namespace = "app.glaud.local"
        compileSdk {
            version = release(libs.versions.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.minSdk.get().toInt()
        androidResources { enable = true }
        withHostTest {}
        compilerOptions.jvmTarget = JvmTarget.JVM_21
        // Installs an app of its own, so it can run on a phone with real recordings without touching them.
        withDeviceTest { instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
        packaging.jniLibs.useLegacyPackaging = true // Android only starts programs that were unpacked at installation
    }
    jvm()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":shared"))
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        jvmTest.dependencies {
            implementation("org.jetbrains.compose.desktop:desktop-jvm-${if (os.isMacOsX) "macos-arm64" else "windows-x64"}:${libs.versions.compose.get()}")
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.test.runner)
            implementation(libs.test.junit)
        }
    }
}

/** Puts the llama.cpp server where Android unpacks programs. */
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

val llamaForAndroid = configurations.create("llamaForAndroid") { isCanBeConsumed = false }
val packageLlama = tasks.register<PackageLlama>("packageLlama") { llama.from(llamaForAndroid) }
androidComponents.onVariants { it.sources.jniLibs?.addGeneratedSourceDirectory(packageLlama, PackageLlama::folder) }

// The packaged llama.cpp and a 1 MB model, so that every test run checks that the two still work together.
val testLlama = configurations.create("testLlama") { isCanBeConsumed = false }
val testModel = configurations.create("testModel") { isCanBeConsumed = false }

dependencies {
    llamaForAndroid(project(":localModels:llama", "android"))
    testLlama(project(":localModels:llama", if (os.isMacOsX) "macos" else "windows"))
    testModel("ggml-org.models:stories260K:${libs.versions.toyModel.get()}@gguf")
}

/** Tells a program where to find the packaged llama.cpp and the toy model. */
class LlamaPaths(@get:Classpath val folder: FileCollection, @get:Classpath val model: FileCollection) : CommandLineArgumentProvider {
    override fun asArguments() = listOf("-Dglaud.llama=${folder.singleFile}", "-Dglaud.testModel=${model.singleFile}")
}

val jvmTest = tasks.named<Test>("jvmTest") {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    jvmArgumentProviders += LlamaPaths(testLlama, testModel)
    filter.excludeTestsMatching("*.Real*")
}

// Summarizes a lecture with the phone's model. Needs it in models/ (see README.md).
tasks.register<Test>("modelTest") {
    testClassesDirs = jvmTest.get().testClassesDirs
    classpath = jvmTest.get().classpath
    jvmArgumentProviders += LlamaPaths(testLlama, testModel)
    filter.includeTestsMatching("*.Real*")
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
}

// Scores the summary of a real recording: gradlew :localModels:evaluate --args="..." (see README.md).
tasks.register<JavaExec>("evaluate") {
    mainClass = "app.glaud.local.eval.EvaluateKt"
    classpath(jvmTest.map { it.classpath })
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(libs.versions.jdk.get().toInt()) }
    systemProperty("glaud.models", rootProject.file("models").path)
    jvmArgumentProviders += LlamaPaths(testLlama, testModel)
}
