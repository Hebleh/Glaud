import org.gradle.internal.os.OperatingSystem
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

val os: OperatingSystem = OperatingSystem.current()
val jdk = libs.versions.jdk.get().toInt()

kotlin { jvmToolchain(jdk) }

val llama = configurations.create("llama") { isCanBeConsumed = false }

dependencies {
    implementation(project(":shared"))
    if (findProject(":localModels") != null) {
        runtimeOnly(project(":localModels"))
        llama(project(":localModels:llama", if (os.isMacOsX) "macos" else "windows"))
    }
    implementation(libs.compose.ui)
    implementation(libs.coroutines.swing)
    implementation(libs.zxing.core)
    implementation("org.jetbrains.compose.desktop:desktop-jvm-${if (os.isMacOsX) "macos-arm64" else "windows-x64"}:${libs.versions.compose.get()}")
    runtimeOnly(if (os.isMacOsX) libs.sherpa.native.mac else libs.sherpa.native.windows)
    testImplementation(libs.kotlin.test)
}

// The small Rust program that records what the computer plays. Without Rust the app still builds, but only records the microphone.
val helperSource = rootProject.layout.projectDirectory.dir("native/capture")
val helperBuild = if (os.isMacOsX) helperSource.dir("macos") else helperSource
val helperName = if (os.isWindows) "glaud-capture.exe" else "glaud-capture"
val cargo = (System.getenv("PATH").split(File.pathSeparator) + "${System.getProperty("user.home")}/.cargo/bin")
    .map { File(it, if (os.isWindows) "cargo.exe" else "cargo") }.firstOrNull { it.exists() }

val buildCaptureHelper = tasks.register<Exec>("buildCaptureHelper") {
    enabled = cargo != null
    workingDir = helperBuild.asFile
    commandLine(cargo?.path ?: "cargo", "build", "--release", "--locked")
    inputs.files(helperSource.dir("src"), helperBuild.file("Cargo.toml"), helperBuild.file("Cargo.lock"))
    outputs.file(helperBuild.file("target/release/$helperName"))
}
if (cargo == null) logger.warn("Rust is not installed, so Glaud will not be able to record calls. See docs/DEVELOPING.md.")

// What shows notifications on a Mac. Whoever has the code there through git also has Apple's compiler.
val buildNotifications = tasks.register<Exec>("buildNotifications") {
    val source = rootProject.file("native/notify/notify.m")
    val library = layout.buildDirectory.file("notify/libglaud-notify.dylib").get().asFile
    enabled = os.isMacOsX
    commandLine("clang", "-dynamiclib", "-fobjc-arc", "-Os", "-Wall", "-Werror", "-mmacosx-version-min=14.6", "-framework", "Foundation", "-framework", "UserNotifications", source.path, "-o", library.path)
    inputs.file(source)
    outputs.file(library)
}

val appResources = tasks.register<Sync>("appResources") {
    from(buildCaptureHelper)
    if (os.isMacOsX) from(buildNotifications)
    from(llama) { into("llama") }
    into(layout.buildDirectory.dir("appResources/${if (os.isMacOsX) "macos" else "windows"}"))
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(appResources) }

// A search on a Mac leaves out folders with this ending. Without it, people find two Glauds, and the next build replaces this one
// while they use it.
val packages = layout.buildDirectory.dir(if (os.isMacOsX) "compose/binaries.noindex" else "compose/binaries")

// Packaging forgets which files are programs. Glaud repairs that when it can, but not for a second person on the same Mac.
tasks.matching { it.name.startsWith("createDistributable") && os.isMacOsX }.configureEach {
    val packaged = packages.get().dir("main/app/Glaud.app/Contents/app/resources")
    doLast { listOf("glaud-capture", "llama/llama-server").map { packaged.file(it).asFile }.filter { it.exists() }.forEach { it.setExecutable(true, false) } }
}

// The packaging tool signs the app in the installer once more, without what is in mac.entitlements. So the installer is made
// again here, from the app that check-mac.sh tests. Only rm may clean up: Kotlin would follow the link and empty /Applications.
tasks.matching { it.name == "packageDmg" && os.isMacOsX }.configureEach {
    val app = packages.get().dir("main/app/Glaud.app").asFile
    val installers = packages.get().dir("main/dmg").asFile
    val contents = layout.buildDirectory.dir("installer")
    doLast {
        fun run(vararg command: String) = check(ProcessBuilder(*command).inheritIO().start().waitFor() == 0) { command.joinToString(" ") }
        val folder = contents.get().asFile.path
        run("/bin/rm", "-rf", folder)
        run("ditto", app.path, "$folder/Glaud.app")
        run("ln", "-s", "/Applications", "$folder/Applications")
        val installer = installers.listFiles()!!.single { it.extension == "dmg" }
        run("hdiutil", "create", "-quiet", "-ov", "-volname", "Glaud", "-srcfolder", folder, "-format", "UDZO", installer.path)
        run("/bin/rm", "-rf", folder)
    }
}

tasks.processResources { from(rootProject.file("relay/Code.gs")) }

tasks.test {
    dependsOn("prepareAppResources")
    systemProperty("compose.application.resources.dir", layout.buildDirectory.dir("compose/tmp/prepareAppResources").get().asFile.path)
    systemProperty("glaud.fakeMicrophone", "1") // tests never listen in on anyone
    maxParallelForks = 2
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

compose.desktop {
    application {
        mainClass = "app.glaud.MainKt"
        javaHome = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(jdk) }.get().metadata.installationPath.asFile.path
        jvmArgs("--enable-native-access=ALL-UNNAMED")

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi)
            outputBaseDir = packages
            packageName = "Glaud"
            packageVersion = "1.0.0" // macOS rejects a major version of 0
            // Not includeAllModules: that asks for jdk.jlink, which Temurin 25 cannot repackage.
            modules("java.se", "jdk.accessibility", "jdk.charsets", "jdk.httpserver", "jdk.management", "jdk.unsupported", "jdk.zipfs")
            appResourcesRootDir = layout.buildDirectory.dir("appResources")
            windows {
                iconFile = file("icons/icon.ico")
                menu = true
                perUserInstall = true
                upgradeUuid = "5b0c4c4e-7a53-4a0e-9a5c-0f6a2f1d8b61"
            }
            macOS {
                iconFile = file("icons/icon.icns")
                bundleID = "app.glaud"
                minimumSystemVersion = "14.6" // first version that lets an app record system audio this way
                // Without the entry for the microphone in there, macOS gives the app silence and asks nobody.
                entitlementsFile.set(project.file("mac.entitlements"))
                runtimeEntitlementsFile.set(project.file("mac.entitlements"))
                infoPlist {
                    // Without these keys macOS kills the app, or hands it silence, the first time it records.
                    extraKeysRawXml = """
                        <key>NSMicrophoneUsageDescription</key>
                        <string>Glaud records audio so it can transcribe and summarize it on this Mac.</string>
                        <key>NSAudioCaptureUsageDescription</key>
                        <string>Glaud records the other side of your calls when you ask it to.</string>
                        <key>NSLocalNetworkUsageDescription</key>
                        <string>Glaud receives recordings from your paired phone.</string>
                    """.trimIndent()
                }
            }
        }
    }
}

// Prints a pairing link for the emulator. See docs/DEVELOPING.md.
tasks.register<JavaExec>("emulatorReceiver") {
    mainClass = "app.glaud.EmulatorReceiverKt"
    classpath = sourceSets.test.get().runtimeClasspath
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(jdk) }
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    args(layout.buildDirectory.dir("emulatorReceiver").get().asFile.path)
    standardInput = System.`in`
}
