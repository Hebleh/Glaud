import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    android {
        namespace = "app.glaud.shared"
        compileSdk {
            version = release(libs.versions.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.minSdk.get().toInt()
        withHostTest {}
        compilerOptions.jvmTarget = JvmTarget.JVM_21
    }
    jvm()

    // Both targets are JVMs, so commonMain uses java.io, java.net and java.time directly.
    sourceSets {
        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            api(libs.compose.material3)
            api(libs.coroutines.core)
            api(libs.serialization.json)
            implementation(libs.concentus)
        }
        androidMain.dependencies {
            implementation("${libs.sherpa.android.get()}@aar")
        }
        jvmMain.dependencies {
            implementation(libs.sherpa.jvm)
            implementation(libs.bouncycastle)
            implementation(libs.jmdns)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        jvmTest.dependencies {
            runtimeOnly(libs.sherpa.native.windows)
            runtimeOnly(libs.sherpa.native.mac)
        }
    }
}

tasks.withType<Test>().configureEach {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

val jvmTest = tasks.named<Test>("jvmTest") {
    filter.excludeTestsMatching("*.Real*")
    maxParallelForks = 3
    // For StructureTest, which compares the documents with the code.
    systemProperty("glaud.root", rootDir.path)
    inputs.files(rootProject.fileTree(rootDir) { include("*.md", "docs/*.md", "localModels/README.md", "scripts/**", "*/src/**/*.kt") })
}

// Runs the actual speech models. Slower, and needs them in models/ (see docs/DEVELOPING.md).
tasks.register<Test>("modelTest") {
    testClassesDirs = jvmTest.get().testClassesDirs
    classpath = jvmTest.get().classpath
    filter.includeTestsMatching("*.Real*")
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
}

// Scores the transcript of a real recording: gradlew :shared:evaluate --args="..." (see docs/DEVELOPING.md).
tasks.register<JavaExec>("evaluate") {
    mainClass = "app.glaud.speech.EvaluateKt"
    classpath(jvmTest.map { it.classpath })
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(libs.versions.jdk.get().toInt()) }
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    systemProperty("glaud.models", findProperty("models")?.toString() ?: rootProject.file("models").path)
}
