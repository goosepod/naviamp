package app.naviamp.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.w3c.dom.Element

/**
 * iOS reads the Siri permission text from Info.plist and each InfoPlist.strings, never from the
 * shared catalogs. The catalogs stay the translated source; this keeps the native copies in step.
 */
class NaviampSiriUsageDescriptionTest {
    private val catalogs = File("src/commonMain/composeResources")
    private val iosApp = File("../../apps/ios/iosApp")

    @Test
    fun everyIosLanguageShowsTheSharedSiriPermissionText() {
        val folders = catalogs.list().orEmpty().filter { it == "values" || it.startsWith("values-") }.sorted()
        assertTrue(folders.size > 1)
        for (folder in folders) {
            val shared = sharedText(folder)
            val strings = File(iosApp, "${iosLanguage(folder)}.lproj/InfoPlist.strings")
            assertTrue(strings.isFile, "Missing ${strings.path}")
            val entries = Regex("\"NSSiriUsageDescription\"\\s*=\\s*\"((?:\\\\.|[^\"\\\\])*)\"\\s*;")
                .findAll(strings.readText()).map { it.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\") }.toList()
            assertEquals(listOf(shared), entries, "${strings.path} must match $folder")
        }
        val plist = File(iosApp, "Info.plist").readText()
        val english = Regex("<key>NSSiriUsageDescription</key>\\s*<string>([^<]*)</string>").find(plist)?.groupValues?.get(1)
        assertEquals(sharedText("values"), english, "Info.plist must carry the English text")
    }

    private fun iosLanguage(folder: String): String {
        val language = folder.removePrefix("values").removePrefix("-").replace("-r", "-").ifEmpty { "en" }
        return mapOf("zh-CN" to "zh-Hans", "zh-TW" to "zh-Hant", "in" to "id")[language] ?: language
    }

    private fun sharedText(folder: String): String {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val nodes = factory.newDocumentBuilder()
            .parse(File(catalogs, "$folder/strings.xml")).documentElement.getElementsByTagName("string")
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as Element
            if (element.getAttribute("name") == "voice_siri_usage_description") return element.textContent.trim()
        }
        error("$folder has no voice_siri_usage_description")
    }
}
