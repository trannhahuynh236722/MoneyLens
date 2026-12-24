package com.moneylens.app.data.smartsnap

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

sealed interface PrivateImageImportResult {
    data class Success(val privateFile: File) : PrivateImageImportResult
    data class Failure(val reasonVi: String) : PrivateImageImportResult
}

/**
 * Manages app-private image storage for Smart Snap drafts and Snap Inbox.
 * Never writes to public gallery/MediaStore, validates canonical paths against traversal,
 * and deletes temporary files cleanly.
 */
object SmartSnapPrivacyStorage {

    internal const val MAX_IMAGE_BYTES = 25L * 1024L * 1024L // 25 MB safety limit
    private const val ROOT_DIR_NAME = "smart_snap"

    fun rootDir(filesDir: File): File = File(filesDir, ROOT_DIR_NAME).apply {
        if (!exists()) mkdirs()
    }

    fun sanitizePathSegment(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return cleaned.ifBlank { "local" }.take(64)
    }

    fun accountDir(filesDir: File, accountKey: String): File {
        val root = rootDir(filesDir)
        val segment = sanitizePathSegment(accountKey)
        val candidate = File(root, segment)
        ensureInsideRoot(root, candidate)
        if (!candidate.exists()) candidate.mkdirs()
        return candidate
    }

    fun draftDir(filesDir: File, accountKey: String, draftUuid: String): File {
        val accountRoot = accountDir(filesDir, accountKey)
        val safeDraft = sanitizePathSegment(draftUuid)
        val dir = File(accountRoot, safeDraft)
        ensureInsideRoot(accountRoot, dir)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun isPathInsideAppPrivateStorage(context: Context, path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return runCatching {
            val fileCanonical = File(path).canonicalPath
            val filesCanonical = context.filesDir.canonicalPath + File.separator
            val cacheCanonical = context.cacheDir.canonicalPath + File.separator
            fileCanonical.startsWith(filesCanonical) || fileCanonical.startsWith(cacheCanonical)
        }.getOrDefault(false)
    }

    fun isPathInsideSmartSnapDraftRoot(filesDir: File, path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return runCatching {
            val rootCanonical = rootDir(filesDir).canonicalPath + File.separator
            File(path).canonicalPath.startsWith(rootCanonical)
        }.getOrDefault(false)
    }

    suspend fun importContentUriToPrivateDraft(
        context: Context,
        uri: Uri,
        accountKey: String,
        draftUuid: String
    ): PrivateImageImportResult = withContext(Dispatchers.IO) {
        val targetDir = runCatching { draftDir(context.filesDir, accountKey, draftUuid) }
            .getOrElse { return@withContext PrivateImageImportResult.Failure("Đường dẫn lưu trữ nội bộ không hợp lệ.") }
        val targetFile = File(targetDir, "original.jpg")
        val tempFile = File(targetDir, "original.tmp")

        val outcome = runCatching {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@runCatching PrivateImageImportResult.Failure("Không thể mở ảnh đã chọn.")
            var totalBytes = 0L
            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        totalBytes += read
                        if (totalBytes > MAX_IMAGE_BYTES) {
                            return@runCatching PrivateImageImportResult.Failure("Ảnh vượt quá dung lượng tối đa 25MB.")
                        }
                        if (read > 0) output.write(buffer, 0, read)
                    }
                    output.fd.sync()
                }
            }
            if (totalBytes <= 0L) {
                tempFile.delete()
                return@withContext PrivateImageImportResult.Failure("File ảnh rỗng hoặc bị hỏng.")
            }
            if (!looksLikeSupportedImageHeader(tempFile)) {
                tempFile.delete()
                return@withContext PrivateImageImportResult.Failure("Định dạng file không phải ảnh hợp lệ.")
            }
            if (targetFile.exists()) targetFile.delete()
            check(tempFile.renameTo(targetFile)) { "Không thể lưu ảnh vào kho riêng tư." }
            PrivateImageImportResult.Success(targetFile)
        }
        outcome.getOrElse {
            runCatching { tempFile.delete() }
            PrivateImageImportResult.Failure("Không thể đọc ảnh từ thư viện.")
        }
    }

    suspend fun promotePrivatePhotoToDraft(
        context: Context,
        sourcePath: String,
        accountKey: String,
        draftUuid: String
    ): PrivateImageImportResult = withContext(Dispatchers.IO) {
        if (!isPathInsideAppPrivateStorage(context, sourcePath)) {
            return@withContext PrivateImageImportResult.Failure("Ảnh nguồn nằm ngoài vùng lưu trữ an toàn của ứng dụng.")
        }
        val sourceFile = File(sourcePath)
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            return@withContext PrivateImageImportResult.Failure("File ảnh không tồn tại hoặc bị rỗng.")
        }
        if (sourceFile.length() > MAX_IMAGE_BYTES) {
            return@withContext PrivateImageImportResult.Failure("Ảnh vượt quá dung lượng tối đa 25MB.")
        }
        val targetDir = runCatching { draftDir(context.filesDir, accountKey, draftUuid) }
            .getOrElse { return@withContext PrivateImageImportResult.Failure("Đường dẫn lưu trữ nội bộ không hợp lệ.") }
        val targetFile = File(targetDir, "original.jpg")

        if (runCatching { sourceFile.canonicalPath == targetFile.canonicalPath }.getOrDefault(false)) {
            return@withContext PrivateImageImportResult.Success(targetFile)
        }

        val tempFile = File(targetDir, "original.tmp")
        return@withContext runCatching {
            sourceFile.inputStream().use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            if (targetFile.exists()) targetFile.delete()
            check(tempFile.renameTo(targetFile))
            PrivateImageImportResult.Success(targetFile)
        }.getOrElse {
            runCatching { tempFile.delete() }
            PrivateImageImportResult.Failure("Không thể sao chép ảnh vào vùng riêng tư.")
        }
    }

    fun deleteDraftMedia(filesDir: File, accountKey: String, draftUuid: String): Boolean {
        return runCatching {
            val accountRoot = accountDir(filesDir, accountKey)
            val target = File(accountRoot, sanitizePathSegment(draftUuid))
            ensureInsideRoot(accountRoot, target)
            if (target.exists()) target.deleteRecursively() else true
        }.getOrDefault(false)
    }

    private fun ensureInsideRoot(root: File, target: File) {
        val rootCanonical = root.canonicalPath + File.separator
        val targetCanonical = target.canonicalPath
        require(targetCanonical.startsWith(rootCanonical) || targetCanonical == root.canonicalPath) {
            "Path traversal rejected"
        }
    }

    internal fun looksLikeSupportedImageHeader(file: File): Boolean {
        val header = ByteArray(12)
        val count = runCatching {
            file.inputStream().use { it.read(header) }
        }.getOrDefault(0)
        if (count < 4) return false
        val isJpeg = header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()
        val isPng = header[0] == 0x89.toByte() && header[1] == 0x50.toByte() && header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()
        val isWebp = count >= 12 &&
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        val isHeif = count >= 12 &&
            header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
        return isJpeg || isPng || isWebp || isHeif
    }
}
