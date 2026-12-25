/*
 * The llama.cpp server packaged with every app: the official builds, checked against a hash and reduced to the files the
 * server needs. To update it, change `llama` in gradle/libs.versions.toml and the hashes below, then run the tests.
 */
import java.security.MessageDigest
import javax.inject.Inject

class Archive(val name: String, val type: String, val sha256: String, val wanted: List<String>)

val libraries = listOf("llama-server-impl", "llama-common", "llama", "mtmd", "ggml", "ggml-base")
val archives = mapOf(
    "windows" to Archive(
        "win-vulkan-x64", "zip", "af10159ab94a14ed420f0b47107d6e912bf9385e6729e8991a0d27692c9e865b",
        libraries.map { "$it.dll" } + listOf("llama-server.exe", "ggml-vulkan.dll", "ggml-cpu-*.dll", "libomp.dll", "LICENSE-LLVM-OpenMP"),
    ),
    "macos" to Archive(
        "macos-arm64", "tar.gz", "cafd1a6f5144847ca7189efe24558b932ac1e88e84f6e38be1b4b53d7500e5d8",
        (libraries + listOf("ggml-metal", "ggml-blas", "ggml-cpu", "ggml-rpc")).flatMap { listOf("lib$it.dylib", "lib$it.*.*.*.dylib") } + "llama-server",
    ),
    "android" to Archive(
        "android-arm64-snapdragon", "tar.gz", "66adcc0f8e7b9a9bc9509ec63c8a0dc27aaf0870e7f12125cc0043d752e6f962",
        libraries.map { "lib$it.so" } + listOf(
            "libggml-cpu*.so", "libggml-opencl.so", "libadreno-opencl-kernels.so",
            "libggml-hexagon.so", "libggml-htp-*.so", "libggml-rpc.so",
            "LICENSE-adreno-opencl-kernels.txt", "llama-server",
        ),
    ),
)

abstract class UnpackLlama @Inject constructor(private val files: FileSystemOperations, private val archives: ArchiveOperations) : DefaultTask() {
    @get:InputFiles abstract val archive: ConfigurableFileCollection
    @get:InputFile abstract val license: RegularFileProperty
    @get:Input abstract val sha256: Property<String>
    @get:Input abstract val wanted: ListProperty<String>
    @get:OutputDirectory abstract val folder: DirectoryProperty

    @TaskAction
    fun unpack() {
        val file = archive.singleFile
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> generateSequence { input.readNBytes(1 shl 20).takeIf { it.isNotEmpty() } }.forEach(digest::update) }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        check(hash == sha256.get()) { "${file.name} is not the build Glaud was tested with. Its hash is $hash." }
        files.sync {
            from(if (file.name.endsWith(".zip")) archives.zipTree(file) else archives.tarTree(file)) {
                include(wanted.get().map { "**/$it" })
                exclude { it.size == 0L } // links between library versions, which not every system can create
                eachFile { path = PACKAGED_NAMES.entries.fold(name) { name, (from, to) -> name.replace(Regex(from), to) } }
                includeEmptyDirs = false
            }
            from(license) { rename { "LICENSE-llama.cpp" } }
            into(folder)
        }
    }

    private companion object {
        // Programs look for libggml.1.dylib, which is only a link in the archive.
        val PACKAGED_NAMES = mapOf("^(lib.+)\\.(\\d+)\\.\\d+\\.\\d+\\.dylib$" to "$1.$2.dylib")
    }
}

for ((platform, build) in archives) {
    val archive = configurations.create("${platform}Archive") { isCanBeConsumed = false }
    dependencies.add(archive.name, "ggml-org.llama.cpp:${build.name}:${libs.versions.llama.get()}@${build.type}")
    val unpack = tasks.register<UnpackLlama>("unpack${platform.replaceFirstChar(Char::uppercase)}") {
        this.archive.from(archive)
        license = layout.projectDirectory.file("LICENSE")
        sha256 = build.sha256
        wanted = build.wanted
        folder = layout.buildDirectory.dir(platform)
    }
    configurations.consumable(platform) { outgoing.artifact(unpack.flatMap { it.folder }) }
}
