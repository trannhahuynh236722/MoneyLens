package com.moneylens.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/** Read-only backup export. Run this class explicitly, not as part of functional UI tests.
 * It never launches the application activity or edits source preference/database files.
 */
@RunWith(AndroidJUnit4::class)
class BackupExportTest {
    @Test fun exportExistingArchiveWithoutChangingAppData() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "moneylens-stage1-final-preqa-20261106.tar")
        org.junit.Assume.assumeTrue(
            "Backup source archive absent (${source.absolutePath}). Skipping backup export verification.",
            source.exists() && source.isFile && source.length() > 0
        )
        val folder = context.getExternalFilesDir("safe-backups")!!
        val destination = File(folder, "moneylens-stage1-final-preqa-20261106.tar")
        val originalHash = sha256(source)
        if (!destination.exists()) {
            check(destination.createNewFile()) { "Backup destination already exists" }
            source.inputStream().use { input -> destination.outputStream().use { input.copyTo(it) } }
        }
        assertEquals(originalHash, sha256(destination))
        assertEquals(originalHash, sha256(source))
        println("BACKUP_SHA256=$originalHash")
        println("BACKUP_BYTES=${destination.length()}")
        println("BACKUP_PATH=${destination.absolutePath}")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
