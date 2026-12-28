package nl.elegast.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

/** No file of the app leaves the phone: not in a cloud backup, not when moving to a new phone. */
class BackupRulesTest {
    private val domains = setOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    private fun parse(path: String): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File(path))

    private fun application(): Element = parse("src/main/AndroidManifest.xml").getElementsByTagName("application").item(0) as Element

    private fun attribute(name: String) = application().getAttributeNS("http://schemas.android.com/apk/res/android", name)

    @Test
    fun backupIsOffForOlderAndroidVersions() {
        assertEquals("false", attribute("allowBackup"))
    }

    @Test
    fun cloudBackupAndDeviceTransferExcludeEveryDomain() {
        assertEquals("@xml/data_extraction_rules", attribute("dataExtractionRules"))
        val rules = parse("src/main/res/xml/data_extraction_rules.xml")
        for (section in listOf("cloud-backup", "device-transfer")) {
            val element = rules.getElementsByTagName(section).item(0) as Element
            val children = element.childNodes
            val excluded = HashSet<String>()
            for (i in 0 until children.length) {
                val child = children.item(i) as? Element ?: continue
                assertEquals("$section holds only exclusions", "exclude", child.tagName)
                assertEquals(".", child.getAttribute("path"))
                excluded += child.getAttribute("domain")
            }
            assertEquals(section, domains, excluded)
        }
    }
}
