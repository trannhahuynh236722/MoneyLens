package com.moneylens.app.data.smartsnap

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

data class TransactionMediaRecord(
    val accountKey: String,
    val transactionId: Long,
    val snapId: Long? = null,
    val clientUuid: String? = null,
    val scanType: SmartSnapScanType = SmartSnapScanType.RECEIPT,
    val sourceType: SmartSnapSourceType = SmartSnapSourceType.RECEIPT_SCAN,
    val isLocalOnly: Boolean = false,
    val originalPath: String,
    val thumbnailPath: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val validOriginalPath: String?
        get() = originalPath.takeIf { it.isNotBlank() }?.let { path ->
            val f = File(path)
            if (f.isFile && f.length() > 0L) f.absolutePath else null
        }

    val validThumbnailPath: String?
        get() = thumbnailPath?.takeIf { it.isNotBlank() }?.let { path ->
            val f = File(path)
            if (f.isFile && f.length() > 0L) f.absolutePath else null
        }

    val preferredDisplayPath: String?
        get() = validOriginalPath ?: validThumbnailPath

    val preferredThumbnailPath: String?
        get() = validThumbnailPath ?: validOriginalPath

    val hasValidMedia: Boolean
        get() = preferredDisplayPath != null
}

sealed interface TransactionMediaFinalizeResult {
    data class Success(
        val record: TransactionMediaRecord,
        val alreadyFinalized: Boolean
    ) : TransactionMediaFinalizeResult

    data class Failure(val reasonVi: String) : TransactionMediaFinalizeResult
}

object TransactionMediaEvents {
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun notifyChanged() {
        _revision.value = _revision.value + 1L
    }
}

/**
 * Durable app-private media store for confirmed Smart Snap transactions (local & remote).
 * Layout:
 * - `filesDir/smart_snap/confirmed_media/media_index_v1.json`
 * - `filesDir/smart_snap/confirmed_media/<accountKey>/<transactionId>/original.jpg`
 * - `filesDir/smart_snap/confirmed_media/<accountKey>/<transactionId>/thumb.jpg`
 *
 * Strictly partitioned by [accountKey], atomic on disk, idempotent across restarts,
 * and never deletes confirmed media unless explicitly requested after confirmed deletion.
 */
class TransactionMediaRepository internal constructor(
    private val filesDir: File,
    private val cacheDir: File?
) {
    constructor(context: Context) : this(
        filesDir = context.applicationContext.filesDir,
        cacheDir = context.applicationContext.cacheDir
    )

    private val gson = Gson()
    private val listType = object : TypeToken<List<TransactionMediaRecord>>() {}.type
    private val mediaRootDir = File(SmartSnapPrivacyStorage.rootDir(filesDir), CONFIRMED_MEDIA_DIR)
    private val indexFile = File(mediaRootDir, INDEX_FILE_NAME)
    private val mutex: Mutex = mutexFor(indexFile)

    suspend fun finalizeConfirmedMedia(
        accountKey: String,
        transactionId: Long,
        snapId: Long?,
        clientUuid: String?,
        scanType: SmartSnapScanType,
        sourceType: SmartSnapSourceType,
        isLocalOnly: Boolean,
        sourceOriginalPath: String?,
        sourceThumbnailPath: String? = null
    ): TransactionMediaFinalizeResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (accountKey.isBlank() || transactionId <= 0L) {
                return@withContext TransactionMediaFinalizeResult.Failure("Thông tin giao dịch hoặc tài khoản không hợp lệ.")
            }

            val all = readAllLocked().toMutableList()
            val existingIdx = all.indexOfFirst { it.accountKey == accountKey && it.transactionId == transactionId }
            if (existingIdx >= 0) {
                val existing = all[existingIdx]
                if (existing.hasValidMedia) {
                    // Idempotent success: already finalized durably for this account + transactionId.
                    if (existing.validThumbnailPath == null && !sourceThumbnailPath.isNullOrBlank()) {
                        val destDir = runCatching { txMediaDir(accountKey, transactionId) }.getOrNull()
                        if (destDir != null) {
                            val copiedThumb = copySourceIfValid(sourceThumbnailPath, File(destDir, "thumb.jpg"))
                            if (copiedThumb != null) {
                                val updated = existing.copy(
                                    snapId = existing.snapId ?: snapId,
                                    clientUuid = existing.clientUuid ?: clientUuid,
                                    thumbnailPath = copiedThumb.absolutePath
                                )
                                all[existingIdx] = updated
                                writeAllLocked(all)
                                TransactionMediaEvents.notifyChanged()
                                return@withContext TransactionMediaFinalizeResult.Success(updated, alreadyFinalized = true)
                            }
                        }
                    }
                    return@withContext TransactionMediaFinalizeResult.Success(existing, alreadyFinalized = true)
                }
            }

            val srcOriginal = sourceOriginalPath?.takeIf { it.isNotBlank() }
                ?: return@withContext TransactionMediaFinalizeResult.Failure("Thiếu đường dẫn ảnh gốc để hoàn tất lưu trữ.")

            val targetDir = runCatching { txMediaDir(accountKey, transactionId) }
                .getOrElse { return@withContext TransactionMediaFinalizeResult.Failure("Đường dẫn lưu ảnh giao dịch không hợp lệ.") }
            val destOriginalFile = File(targetDir, "original.jpg")

            val copiedOriginal = copySourceIfValid(srcOriginal, destOriginalFile)
                ?: return@withContext TransactionMediaFinalizeResult.Failure("Không thể sao chép ảnh giao dịch vào kho lưu trữ lâu dài.")

            val copiedThumb = sourceThumbnailPath
                ?.takeIf { it.isNotBlank() }
                ?.let { copySourceIfValid(it, File(targetDir, "thumb.jpg")) }

            val record = TransactionMediaRecord(
                accountKey = accountKey,
                transactionId = transactionId,
                snapId = snapId,
                clientUuid = clientUuid,
                scanType = scanType,
                sourceType = sourceType,
                isLocalOnly = isLocalOnly,
                originalPath = copiedOriginal.absolutePath,
                thumbnailPath = copiedThumb?.absolutePath,
                createdAtMillis = System.currentTimeMillis()
            )

            if (existingIdx >= 0) {
                all[existingIdx] = record
            } else {
                all.add(record)
            }
            val persisted = runCatching { writeAllLocked(all) }.isSuccess
            if (!persisted) {
                runCatching { copiedOriginal.delete() }
                runCatching { copiedThumb?.delete() }
                return@withContext TransactionMediaFinalizeResult.Failure("Không thể ghi chỉ mục ảnh giao dịch.")
            }
            TransactionMediaEvents.notifyChanged()
            TransactionMediaFinalizeResult.Success(record, alreadyFinalized = false)
        }
    }

    suspend fun getMediaForTransaction(
        accountKey: String,
        transactionId: Long
    ): TransactionMediaRecord? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (accountKey.isBlank() || transactionId <= 0L) return@withContext null
            readAllLocked().firstOrNull { it.accountKey == accountKey && it.transactionId == transactionId }
        }
    }

    suspend fun getMediaMapForAccount(accountKey: String): Map<Long, TransactionMediaRecord> = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (accountKey.isBlank()) return@withContext emptyMap()
            readAllLocked()
                .filter { it.accountKey == accountKey }
                .associateBy { it.transactionId }
        }
    }

    suspend fun deleteMediaForTransaction(
        accountKey: String,
        transactionId: Long
    ): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (accountKey.isBlank() || transactionId <= 0L) return@withContext false
            val all = readAllLocked()
            val filtered = all.filterNot { it.accountKey == accountKey && it.transactionId == transactionId }
            val indexChanged = filtered.size != all.size
            if (indexChanged) {
                writeAllLocked(filtered)
            }
            val deletedFiles = runCatching {
                val accountRoot = accountMediaDir(accountKey)
                val txDir = File(accountRoot, transactionId.toString())
                ensureInsideRoot(accountRoot, txDir)
                if (txDir.exists()) txDir.deleteRecursively() else true
            }.getOrDefault(false)
            if (indexChanged || deletedFiles) {
                TransactionMediaEvents.notifyChanged()
            }
            indexChanged || deletedFiles
        }
    }

    private fun copySourceIfValid(sourcePath: String, targetFile: File): File? {
        return runCatching {
            val sourceFile = File(sourcePath)
            require(isAllowedPrivateSource(sourceFile)) { "Source outside private app storage" }
            require(sourceFile.isFile && sourceFile.length() > 0L) { "Missing or empty source image" }
            require(sourceFile.length() <= SmartSnapPrivacyStorage.MAX_IMAGE_BYTES) { "Image exceeds limit" }
            if (sourceFile.canonicalPath == targetFile.canonicalPath) {
                return@runCatching targetFile
            }
            targetFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
            val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
            sourceFile.inputStream().use { input ->
                FileOutputStream(tmpFile).use { out ->
                    input.copyTo(out)
                    out.fd.sync()
                }
            }
            if (tmpFile.length() <= 0L) {
                tmpFile.delete()
                return@runCatching null
            }
            if (targetFile.exists()) targetFile.delete()
            check(tmpFile.renameTo(targetFile)) { "Atomic media rename failed" }
            targetFile
        }.getOrNull()
    }

    private fun isAllowedPrivateSource(file: File): Boolean {
        return runCatching {
            val canonical = file.canonicalPath
            val filesRoot = filesDir.canonicalPath + File.separator
            val cacheRoot = cacheDir?.canonicalPath?.let { it + File.separator }
            canonical.startsWith(filesRoot) || (cacheRoot != null && canonical.startsWith(cacheRoot))
        }.getOrDefault(false)
    }

    private fun accountMediaDir(accountKey: String): File {
        if (!mediaRootDir.exists()) mediaRootDir.mkdirs()
        val safeAccount = SmartSnapPrivacyStorage.sanitizePathSegment(accountKey)
        val dir = File(mediaRootDir, safeAccount)
        ensureInsideRoot(mediaRootDir, dir)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun txMediaDir(accountKey: String, transactionId: Long): File {
        val accountDir = accountMediaDir(accountKey)
        val dir = File(accountDir, transactionId.toString())
        ensureInsideRoot(accountDir, dir)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun ensureInsideRoot(root: File, target: File) {
        val rootCanonical = root.canonicalPath + File.separator
        val targetCanonical = target.canonicalPath
        require(targetCanonical.startsWith(rootCanonical) || targetCanonical == root.canonicalPath) {
            "Path traversal rejected"
        }
    }

    private fun readAllLocked(): List<TransactionMediaRecord> {
        if (!indexFile.exists() || indexFile.length() == 0L) return emptyList()
        return runCatching {
            val raw = indexFile.readText(Charsets.UTF_8)
            if (raw.isBlank()) emptyList()
            else gson.fromJson<List<TransactionMediaRecord>>(raw, listType).orEmpty()
                .filter { it.accountKey.isNotBlank() && it.transactionId > 0L && it.originalPath.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    private fun writeAllLocked(items: List<TransactionMediaRecord>) {
        mediaRootDir.let { if (!it.exists()) it.mkdirs() }
        val tmpFile = File(mediaRootDir, "${indexFile.name}.tmp")
        val json = gson.toJson(items)
        FileOutputStream(tmpFile).use { out ->
            out.write(json.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (indexFile.exists()) indexFile.delete()
        check(tmpFile.renameTo(indexFile)) { "Không thể cập nhật chỉ mục ảnh giao dịch." }
    }

    companion object {
        private const val CONFIRMED_MEDIA_DIR = "confirmed_media"
        private const val INDEX_FILE_NAME = "media_index_v1.json"
        private val mutexes = ConcurrentHashMap<String, Mutex>()

        private fun mutexFor(file: File): Mutex {
            val key = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            return mutexes.getOrPut(key) { Mutex() }
        }
    }
}
