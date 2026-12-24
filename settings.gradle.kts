rootProject.name = "Glaud"

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Downloads the right JDK when it is missing, so nobody has to install one by hand.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        ivy("https://github.com/k2-fsa/sherpa-onnx/releases/download") {
            patternLayout { artifact("v[revision]/[artifact]-[revision].[ext]") }
            metadataSources { artifact() }
            content { includeGroup("k2-fsa.sherpa-onnx") }
        }
        ivy("https://github.com/ggml-org/llama.cpp/releases/download") {
            patternLayout { artifact("[revision]/llama-[revision]-bin-[artifact].[ext]") }
            metadataSources { artifact() }
            content { includeGroup("ggml-org.llama.cpp") }
        }
        ivy("https://huggingface.co/ggml-org/models-moved/resolve") { // a 1 MB model, to test that the packaged llama.cpp runs
            patternLayout { artifact("[revision]/tinyllamas/[artifact].[ext]") }
            metadataSources { artifact() }
            content { includeGroup("ggml-org.models") }
        }
    }
}

include(":shared", ":androidApp", ":desktopApp")

// Local models are an extra. Without them, or with -PlocalModels=false, everything else builds and works the same.
if (file("localModels").isDirectory && providers.gradleProperty("localModels").orNull != "false") {
    include(":localModels", ":localModels:llama")
}
