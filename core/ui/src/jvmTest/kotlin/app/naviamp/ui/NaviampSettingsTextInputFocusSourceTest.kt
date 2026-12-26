package app.naviamp.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Covers the fields a rendered test cannot enumerate: those in dialogs, in TV sheets and in panels yet to be
 * written. A text field in a Settings source file has to report its focus.
 */
class NaviampSettingsTextInputFocusSourceTest {
    private val textField = Regex("""(?<![A-Za-z.])(OutlinedTextField|BasicTextField|TextField)\(""")

    @Test fun everySettingsTextFieldDeclaresThatItReportsFocus() {
        val sources = File("src/commonMain/kotlin/app/naviamp/ui").listFiles().orEmpty().filter { file ->
            listOf("Settings", "Connect", "SharedControls", "MediaComponents").any { it in file.name }
        }
        var found = 0
        val silent = sources.flatMap { file ->
            val source = file.readText()
            textField.findAll(source).mapNotNull { match ->
                found++
                val call = source.substring(match.range.first, source.closingParenthesis(match.range.last) + 1)
                if ("naviampTextInputFocus()" in call) {
                    null
                } else {
                    "${file.name}:${source.take(match.range.first).count { it == '\n' } + 1}"
                }
            }.toList()
        }
        assertTrue(found > 10, "The Settings sources were not found: $found fields")
        assertEquals(emptyList(), silent, "Add Modifier.naviampTextInputFocus() to these fields")
    }

    private fun String.closingParenthesis(opening: Int): Int {
        var depth = 0
        for (position in opening until length) {
            if (this[position] == '(') depth++
            if (this[position] == ')' && --depth == 0) return position
        }
        return lastIndex
    }
}
