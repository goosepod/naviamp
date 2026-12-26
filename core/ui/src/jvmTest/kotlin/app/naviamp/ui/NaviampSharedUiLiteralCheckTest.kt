package app.naviamp.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Shared UI text must come from string resources so it follows the language selected in Naviamp.
 * This fails on a new English `Text("...")` or `contentDescription = "..."` literal in common UI code.
 * Brand names, units and other intentional exceptions are listed in [allowed] with their reason.
 */
class NaviampSharedUiLiteralCheckTest {
    private data class Allowed(val file: String, val literal: String, val reason: String)

    private val allowed = listOf(
        Allowed("NaviampSharedUi.kt", "Naviamp", "Product name"),
        Allowed("NaviampSettingsAboutDiagnosticsPage.kt", "Naviamp", "Product name in the About credits"),
        Allowed("NaviampSettingsAboutDiagnosticsPage.kt", "Nunito Sans", "Font name in the About credits"),
        Allowed("NaviampSettingsAboutDiagnosticsPage.kt", "Inter", "Font name in the About credits"),
        Allowed("NaviampSettingsAboutDiagnosticsPage.kt", "BASS audio library", "Third-party product name in the About credits"),
        Allowed("NaviampSettingsUi.kt", "\$label: \$normalized", "Joins a translated label with its value"),
        Allowed("NaviampMediaComponents.kt", " - \$albumTitle", "Separator before the album title"),
    )

    private val patterns = listOf(
        Regex("""\bText\(\s*"((?:[^"\\]|\\.)*)""""),
        Regex("""contentDescription\s*=\s*"((?:[^"\\]|\\.)*)""""),
        Regex("""contentDescription\s*=\s*if\s*\([^)]*\)\s*"((?:[^"\\]|\\.)*)""""),
        Regex("""contentDescription\s*=\s*if\s*\([^)]*\)\s*[^"\n]*\belse\s+"((?:[^"\\]|\\.)*)""""),
    )

    @Test fun sharedUiTextComesFromStringResources() {
        val root = File("src/commonMain/kotlin")
        assertTrue(root.isDirectory, "Run from the core/ui module directory: ${root.absolutePath}")
        val found = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
            file.readLines().withIndex().flatMap { (index, line) ->
                patterns.flatMap { pattern -> pattern.findAll(line).map { it.groupValues[1] } }
                    .filter { literal -> literal.any(Char::isLetter) }
                    .map { literal -> Triple(file.name, index + 1, literal) }
            }
        }.toList()
        val unexpected = found.filter { (file, _, literal) -> allowed.none { it.file == file && it.literal == literal } }
        if (unexpected.isNotEmpty()) {
            fail(unexpected.joinToString(
                separator = "\n",
                prefix = "Move these strings to strings.xml and every translation, or allow them here with a reason:\n",
            ) { (file, line, literal) -> "  $file:$line  \"$literal\"" })
        }
        val stale = allowed.filter { entry -> found.none { it.first == entry.file && it.third == entry.literal } }
        assertTrue(stale.isEmpty(), "Remove allowlist entries that no longer match: $stale")
    }
}
