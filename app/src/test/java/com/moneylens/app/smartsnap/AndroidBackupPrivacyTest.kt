package com.moneylens.app.smartsnap

import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class AndroidBackupPrivacyTest {

    private fun resolveAppFile(relativeFromApp: String): File {
        val direct = File(relativeFromApp)
        if (direct.exists()) return direct
        val fromRoot = File("app", relativeFromApp)
        if (fromRoot.exists()) return fromRoot
        error("Unable to locate $relativeFromApp from working dir ${File(".").absolutePath}")
    }

    private fun parseXml(file: File): Element {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
        }
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun collectRules(parent: Element, tagName: String): List<Pair<String, String>> {
        val nodes = parent.getElementsByTagName(tagName)
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until nodes.length) {
            val item = nodes.item(i) as? Element ?: continue
            if (item.parentNode == parent) {
                out.add(item.getAttribute("domain") to item.getAttribute("path"))
            }
        }
        return out
    }

    @Test
    fun `item 11 - manifest and backup xmls exclude smart_snap receipts and pending sync while keeping user stores`() {
        val manifest = parseXml(resolveAppFile("src/main/AndroidManifest.xml"))
        val appNode = manifest.getElementsByTagName("application").item(0) as Element
        assertEquals("@xml/backup_rules", appNode.getAttribute("android:fullBackupContent"))
        assertEquals("@xml/data_extraction_rules", appNode.getAttribute("android:dataExtractionRules"))

        val expectedExcludes = setOf(
            "file" to "smart_snap",
            "file" to "receipts",
            "sharedpref" to "moneylens_pending_tx_sync.xml"
        )
        val expectedIncludes = setOf(
            "sharedpref" to ".",
            "file" to ".",
            "database" to "."
        )

        // Legacy Auto Backup (< API 31)
        val backupRules = parseXml(resolveAppFile("src/main/res/xml/backup_rules.xml"))
        assertEquals("full-backup-content", backupRules.tagName)
        assertTrue(collectRules(backupRules, "include").toSet().containsAll(expectedIncludes))
        assertTrue(collectRules(backupRules, "exclude").toSet().containsAll(expectedExcludes))

        // API 31+ Cloud Backup & Device Transfer
        val extractionRules = parseXml(resolveAppFile("src/main/res/xml/data_extraction_rules.xml"))
        assertEquals("data-extraction-rules", extractionRules.tagName)

        val cloudBackup = extractionRules.getElementsByTagName("cloud-backup").item(0) as Element
        assertTrue(collectRules(cloudBackup, "include").toSet().containsAll(expectedIncludes))
        assertTrue(collectRules(cloudBackup, "exclude").toSet().containsAll(expectedExcludes))

        val deviceTransfer = extractionRules.getElementsByTagName("device-transfer").item(0) as Element
        assertTrue(collectRules(deviceTransfer, "include").toSet().containsAll(expectedIncludes))
        assertTrue(collectRules(deviceTransfer, "exclude").toSet().containsAll(expectedExcludes))
    }
}
