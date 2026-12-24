package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SnapInboxStoreTest {

    private lateinit var tempRoot: File
    private lateinit var storeFile: File
    private lateinit var filesDir: File

    @Before
    fun setup() {
        tempRoot = Files.createTempDirectory("snap_inbox_test_").toFile()
        filesDir = File(tempRoot, "files").apply { mkdirs() }
        storeFile = File(SmartSnapPrivacyStorage.rootDir(filesDir), "drafts_v1.json")
    }

    @After
    fun teardown() {
        tempRoot.deleteRecursively()
    }

    private fun sampleDraft(
        uuid: String,
        accountKey: String,
        title: String = "Highlands Coffee",
        amount: Long? = 85_000L
    ): SnapDraftResult {
        val draftDir = SmartSnapPrivacyStorage.draftDir(filesDir, accountKey, uuid)
        val imgFile = File(draftDir, "original.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3))
        }
        return SnapDraftResult(
            draftUuid = uuid,
            accountKey = accountKey,
            scanType = SmartSnapScanType.RECEIPT,
            resolvedSourceType = SmartSnapSourceType.RECEIPT_SCAN,
            analysisSource = AnalysisSource.QUICK_SCAN,
            analysisStatus = if (amount != null) AnalysisStatus.SUCCESS else AnalysisStatus.PARTIAL,
            buddyState = if (amount != null) BuddyState.RECOGNIZED_SUCCESS else BuddyState.PRICE_NOT_IDENTIFIED,
            originalImagePath = imgFile.absolutePath,
            extractedTitle = title,
            suggestedAmount = amount,
            amountSource = if (amount != null) AmountSource.RECEIPT_TOTAL else AmountSource.UNKNOWN,
            transactionDateIso = "2026-12-05T15:30:00",
            confirmationState = DraftConfirmationState.SAVED_IN_INBOX
        )
    }

    @Test
    fun receiptAnalysisAndClearedAmountSurviveStoreReopen() = runBlocking {
        val receipt = SmartReceiptEngine.parse("HÓA ĐƠN\nTrà sữa 27.000\nTổng cộng 27.000")
        val draft = sampleDraft("receipt-restore", "local", "Tên đã sửa", amount = null).copy(
            note = "Ghi chú đã sửa",
            userEditedFields = setOf(SmartSnapEditableField.TITLE, SmartSnapEditableField.NOTE, SmartSnapEditableField.AMOUNT),
            receiptAnalysis = receipt,
            transactionItems = receipt.lineItems.map { it.toTransactionItem() },
            receiptBreakdown = receipt.transactionBreakdown(),
            fieldProvenance = mapOf(SmartSnapEditableField.TITLE to FieldProvenance.USER_ENTERED)
        )
        val saved = SnapInboxStore(storeFile, filesDir).saveOrUpdateDraft(draft)
        val beforeOpen = storeFile.readText()
        val restored = SnapInboxStore(storeFile, filesDir).getDraft("local", draft.draftUuid)
        assertEquals(saved, restored)
        assertNull(restored?.suggestedAmount)
        assertEquals(AmountSource.UNKNOWN, restored?.amountSource)
        assertEquals(27_000L, restored?.receiptAnalysis?.totalVnd)
        assertEquals(beforeOpen, storeFile.readText())
    }

    @Test
    fun `scenario 12 - draft persists across store restarts and delete removes private media`() = runBlocking {
        val uuid = SnapDraftResult.newUuid()
        val store1 = SnapInboxStore(storeFile, filesDir)
        val saved = store1.saveOrUpdateDraft(sampleDraft(uuid, "user_101", "Trà sữa", 55_000L))

        assertTrue(File(saved.originalImagePath).exists())

        // Simulate process restart with a brand new store instance reading the same file
        val store2 = SnapInboxStore(storeFile, filesDir)
        val reloaded = store2.getDraftsForAccount("user_101")
        assertEquals(1, reloaded.size)
        assertEquals("Trà sữa", reloaded[0].extractedTitle)
        assertEquals(55_000L, reloaded[0].suggestedAmount)

        // Delete removes both JSON entry and private draft media directory
        assertTrue(store2.deleteDraft("user_101", uuid))
        assertTrue(store2.getDraftsForAccount("user_101").isEmpty())
        assertFalse(File(saved.originalImagePath).exists())
        assertFalse(File(SmartSnapPrivacyStorage.accountDir(filesDir, "user_101"), uuid).exists())
    }

    @Test
    fun `scenario 13 - strict multi-account isolation hides drafts across accounts and rejects cross-account overwrite`() = runBlocking {
        val store = SnapInboxStore(storeFile, filesDir)
        val uuidA = SnapDraftResult.newUuid()
        val uuidB = SnapDraftResult.newUuid()
        val uuidLocal = SnapDraftResult.newUuid()

        store.saveOrUpdateDraft(sampleDraft(uuidA, "user_A", "Đơn của A", 120_000L))
        store.saveOrUpdateDraft(sampleDraft(uuidB, "user_B", "Đơn của B", 250_000L))
        store.saveOrUpdateDraft(sampleDraft(uuidLocal, "local", "Đơn cục bộ", 40_000L))

        val listA = store.getDraftsForAccount("user_A")
        val listB = store.getDraftsForAccount("user_B")
        val listLocal = store.getDraftsForAccount("local")

        assertEquals(listOf("Đơn của A"), listA.map { it.extractedTitle })
        assertEquals(listOf("Đơn của B"), listB.map { it.extractedTitle })
        assertEquals(listOf("Đơn cục bộ"), listLocal.map { it.extractedTitle })

        // Cross-account overwrite of uuidA by user_B must fail
        var threw = false
        try {
            store.saveOrUpdateDraft(sampleDraft(uuidA, "user_B", "Hack", 1L))
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue("Cross-account overwrite must throw IllegalStateException", threw)
        assertEquals("Đơn của A", store.getDraft("user_A", uuidA)?.extractedTitle)
    }

    @Test
    fun `scenario 14 - privacy storage validates image magic headers and sanitizes path traversal`() {
        val safeSeg = SmartSnapPrivacyStorage.sanitizePathSegment("../../etc/passwd")
        assertFalse(safeSeg.contains("/"))
        assertFalse(safeSeg.contains(".."))

        val draftDir = SmartSnapPrivacyStorage.draftDir(filesDir, "../../user", "../draft")
        assertTrue(SmartSnapPrivacyStorage.isPathInsideSmartSnapDraftRoot(filesDir, draftDir.absolutePath))

        val validJpeg = File(tempRoot, "ok.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
        }
        val validPng = File(tempRoot, "ok.png").apply {
            writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A))
        }
        val corruptText = File(tempRoot, "bad.jpg").apply {
            writeText("not a real image")
        }

        assertTrue(SmartSnapPrivacyStorage.looksLikeSupportedImageHeader(validJpeg))
        assertTrue(SmartSnapPrivacyStorage.looksLikeSupportedImageHeader(validPng))
        assertFalse(SmartSnapPrivacyStorage.looksLikeSupportedImageHeader(corruptText))
    }

    @Test
    fun `scenario 15 - unconfirmed drafts in SnapInboxStore stay isolated from transaction files`() = runBlocking {
        val store = SnapInboxStore(storeFile, filesDir)
        val draft = sampleDraft(SnapDraftResult.newUuid(), "local", "Chưa xác nhận", null)
        store.saveOrUpdateDraft(draft)

        val stored = store.getDraftsForAccount("local").single()
        assertEquals(DraftConfirmationState.SAVED_IN_INBOX, stored.confirmationState)
        assertFalse(stored.isProcessedForInbox)
        assertNull(stored.confirmedTransactionId)
        assertNull(stored.confirmedSnapId)

        // Only smart_snap/drafts_v1.json + private draft media exist inside filesDir (zero transaction store files created)
        val topChildren = filesDir.list()?.toList().orEmpty()
        assertEquals(listOf("smart_snap"), topChildren)
    }
}
