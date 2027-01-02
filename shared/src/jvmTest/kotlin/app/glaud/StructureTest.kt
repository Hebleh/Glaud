package app.glaud

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compares docs/MAP.md with what is there, so that it stays true and one part cannot come to depend on another by accident. */
class StructureTest {
    private val root = File(System.getProperty("glaud.root"))
    private val page = File(root, "docs/MAP.md").readText()

    /** The table on that page, from top to bottom. */
    private val parts = Regex("""^\| `(\w+)(?:/|\.kt)` \|""", RegexOption.MULTILINE).findAll(page).map { it.groupValues[1] }.toList()
        .let { all -> all.subList(all.indexOf("data"), all.indexOf("ui") + 1) }

    private fun code(module: String) = File(root, "$module/src").listFiles().orEmpty().filter { it.name.endsWith("main", ignoreCase = true) }
        .map { File(it, "kotlin/app/glaud") }.flatMap { folder -> folder.walk().filter { it.extension == "kt" }.map { it to it.relativeTo(folder).invariantSeparatorsPath } }

    private fun assertNone(problems: List<String>) = assertEquals("", problems.joinToString("\n"))

    @Test
    fun aPartOnlyUsesWhatIsAboveIt() {
        val files = code("shared").map { (file, path) -> file to path.substringBefore('/').removeSuffix(".kt") }
        assertEquals(parts.toSet(), files.map { it.second }.toSet(), "The table in docs/MAP.md does not list the parts that there are.")
        assertNone(files.flatMap { (file, part) ->
            Regex("""\bapp\.glaud\.(\w+)""").findAll(file.readText()).map { it.groupValues[1] }.distinct()
                .filter { it !in parts || parts.indexOf(it) > parts.indexOf(part) }
                .map { "${file.name} in $part uses $it, which is below it in docs/MAP.md. Move what it needs further up, or hand it over from Glaud.kt." }
        })
    }

    @Test
    fun theBaseAppDoesNotNeedLocalModels() =
        assertNone(listOf("shared", "androidApp", "desktopApp").flatMap(::code).filter { (file) -> "app.glaud.local" in file.readText() }
            .map { (file) -> "${file.name} uses the module localModels, which has to stay an extra. Go through LocalModels.kt." })

    /** Compose goes on redrawing a window that nobody sees, for as long as what it shows changes. */
    @Test
    fun screensRestWhileNobodyLooks() =
        assertNone((code("shared") + code("localModels")).filter { (file) -> "collectAsState()" in file.readText() }
            .map { (file) -> "${file.name} follows a value even behind a locked screen, which costs battery. Use collectAsStateWithLifecycle." })

    @Test
    fun theFoldersExist() {
        val path = ArrayList<String>()
        val shown = page.lines().filter { "── " in it }.map { line ->
            path.subList(line.indexOf("── ") / 4, path.size).clear()
            path += line.substringAfter("── ").substringBefore(' ')
            File(root, path.joinToString("/"))
        }
        assertNone(shown.filterNot { it.exists() }.map { "docs/MAP.md shows $it, which does not exist." })
    }

    /** Whoever looks for something can search one page instead of all the code. */
    @Test
    fun theMapHasEveryFile() {
        fun files(folder: String) = File(root, folder).walk().filter { it.isFile && it.extension in setOf("kt", "sh", "py", "java", "swift", "html", "gs", "mjs", "rs", "m") }
        val code = listOf("shared", "androidApp", "desktopApp", "localModels").flatMap { files("$it/src") }.map { it.invariantSeparatorsPath.substringAfter("/kotlin/app/glaud/") }
        val others = listOf("scripts", "relay", "native/capture/src", "native/notify").flatMap(::files).map { it.relativeTo(root).invariantSeparatorsPath }
        val listed = Regex("""^\| `([\w./-]+\.\w+)` \|""", RegexOption.MULTILINE).findAll(page.substringAfter("## Every file")).map { it.groupValues[1] }.toList()
        assertNone((code + others - listed.toSet()).map { "$it is missing in docs/MAP.md. Add a line that says what is in it." } +
            (listed - (code + others).toSet()).filter { '.' in it && !it.endsWith(".json") && !it.endsWith(".bin") }.map { "docs/MAP.md lists $it, which does not exist." } +
            listed.groupBy { it }.filter { it.value.size > 1 }.map { "docs/MAP.md lists ${it.key} twice." })
    }

    @Test
    fun documentsOnlyMentionWhatExists() {
        val all = listOf("shared", "androidApp", "desktopApp", "localModels").flatMap { File(root, "$it/src").walk() }.map { it.name }.toSet()
        val sources = listOf("commonMain", "androidMain", "jvmMain", "commonTest", "jvmTest").map { File(root, "shared/src/$it/kotlin/app/glaud") }
        val folders = parts + listOf("androidApp", "desktopApp", "docs", "gradle", "localModels", "native", "relay", "scripts", "shared")
        val documents = root.listFiles()!!.toList() + File(root, "docs").listFiles()!! + File(root, "localModels/README.md")
        assertNone(documents.filter { it.extension == "md" }.flatMap { document ->
            val text = document.readText()
            val links = Regex("""]\(([^)#:]+)[)#]""").findAll(text).map { it.groupValues[1] }.filterNot { File(document.parentFile, it).exists() }
            val names = Regex("""`([\w./-]+)`""").findAll(text).map { it.groupValues[1] }.filter { name ->
                if ('/' !in name) name.endsWith(".kt") && name !in all
                else name.substringBefore('/') in folders && "/build/" !in name && (sources + root + document.parentFile).none { File(it, name).exists() }
            }
            (links + names).distinct().map { "${document.name} mentions $it, which does not exist." }
        })
    }
}
