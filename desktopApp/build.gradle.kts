import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.compose.ui)
}

compose.desktop {
    application {
        mainClass = "app.glaud.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = "Glaud"
            packageVersion = "1.0.0" // macOS rejects a major version of 0
            macOS {
                bundleID = "app.glaud"
                infoPlist {
                    // Without this key macOS kills the app the first time it opens the microphone.
                    extraKeysRawXml = """
                        <key>NSMicrophoneUsageDescription</key>
                        <string>Glaud records audio so it can transcribe and summarize it on this Mac.</string>
                    """.trimIndent()
                }
            }
        }
    }
}
