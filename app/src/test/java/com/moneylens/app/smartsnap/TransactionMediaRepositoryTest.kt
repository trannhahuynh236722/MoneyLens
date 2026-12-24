package com.moneylens.app.smartsnap

import com.moneylens.app.data.RemoteCategoryOwnership
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.remote.smartsnap.ConfirmScanTransactionRequestDto
import com.moneylens.app.data.remote.smartsnap.ConfirmScanTransactionResponseDto
import com.moneylens.app.data.remote.smartsnap.SmartSnapScanApi
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.screens.home.HomeSourceKind
import com.moneylens.app.ui.screens.home.buildRemoteHomeWeeklySnapshot
import com.moneylens.app.ui.screens.home.buildRemoteRecentTransactions
import com.moneylens.app.ui.screens.transaction.mapRemoteTransactionsToCards
import com.moneylens.app.ui.screens.transaction.remote.RemoteMutationUiState
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionCrudViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import java.io.File
import java.math.BigDecimal
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime

class TransactionMediaRepositoryTest {

    private lateinit var tempRoot: File
    private lateinit var filesDir: File
    private lateinit var cacheDir: File
    private lateinit var mediaRepo: TransactionMediaRepository
    private lateinit var pendingStore: PendingConfirmationStore
    private lateinit var inboxStore: SnapInboxStore

    @Before
    fun setup() {
        tempRoot = Files.createTempDirectory("tx_media_test_").toFile()
        filesDir = File(tempRoot, "files").apply { mkdirs() }
        cacheDir = File(tempRoot, "cache").apply { mkdirs() }
        mediaRepo = TransactionMediaRepository(filesDir, cacheDir)
        pendingStore = PendingConfirmationStore(File(SmartSnapPrivacyStorage.rootDir(filesDir), "pending_confirmations_v1.json"))
        inboxStore = SnapInboxStore(File(SmartSnapPrivacyStorage.rootDir(filesDir), "drafts_v1.json"), filesDir)
    }

    @After
    fun teardown() {
        tempRoot.deleteRecursively()
    }

    private fun createDraftImages(accountKey: String, draftUuid: String): Pair<File, File> {
        val draftDir = File(SmartSnapPrivacyStorage.rootDir(filesDir), "drafts/$accountKey").apply { mkdirs() }
        val orig = File(draftDir, "orig_$draftUuid.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5)) }
        val thumb = File(draftDir, "thumb_$draftUuid.jpg").apply { writeBytes(byteArrayOf(9, 8, 7)) }
        return orig to thumb
    }

    @Test
    fun `item 1 and 12 - remote confirm finalizes original and thumbnail idempotently before deleting draft`() = runBlocking {
        val draftUuid = SnapDraftResult.newUuid()
        val (origFile, thumbFile) = createDraftImages("user_42", draftUuid)
        val draft = inboxStore.saveOrUpdateDraft(
            SnapDraftResult(
                draftUuid = draftUuid,
                accountKey = "user_42",
                scanType = SmartSnapScanType.PRODUCT,
                resolvedSourceType = SmartSnapSourceType.PRODUCT_SCAN,
                analysisSource = AnalysisSource.QUICK_SCAN,
                analysisStatus = AnalysisStatus.SUCCESS,
                buddyState = BuddyState.RECOGNIZED_SUCCESS,
                originalImagePath = origFile.absolutePath,
                thumbnailPath = thumbFile.absolutePath,
                extractedTitle = "Trà xanh C2",
                suggestedAmount = 12_000L,
                amountSource = AmountSource.VISIBLE_PRICE,
                transactionDateIso = "2026-12-05T10:15:00",
                categoryId = 7L,
                confirmationState = DraftConfirmationState.SAVED_IN_INBOX
            )
        )

        val api = object : SmartSnapScanApi {
            override suspend fun confirmScanTransaction(
                authorization: String,
                idempotencyKey: String,
                request: ConfirmScanTransactionRequestDto
            ): Response<ConfirmScanTransactionResponseDto> = Response.success(
                201,
                ConfirmScanTransactionResponseDto(
                    transactionId = 5501L,
                    snapId = 8801L,
                    clientUuid = request.clientUuid,
                    sourceType = request.sourceType,
                    title = request.title,
                    amount = request.amount,
                    categoryId = request.categoryId
                )
            )
        }
        val session = AuthSessionSnapshot("tok", "42", 9_999_999_999_999L, "ref", 1L, 1L)
        val repo = SmartSnapConfirmRepository(
            api = api,
            sessionProvider = { session },
            sessionRefresher = null,
            nowMillisProvider = { 1_000L },
            pendingStore = pendingStore,
            mediaRepository = mediaRepo
        )

        val outcome = repo.confirmScanTransaction(
            draft = draft,
            title = "Trà xanh C2",
            amount = BigDecimal("12000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 5, 10, 15, 0),
            categoryId = 7L,
            walletId = null,
            merchantName = "Circle K",
            note = null,
            inboxStore = inboxStore
        )

        assertTrue(outcome is ConfirmScanOutcome.Confirmed)
        assertNull("Draft should be removed after media finalization succeeds", inboxStore.getDraft("user_42", draftUuid))

        val storedMedia = mediaRepo.getMediaForTransaction("user_42", 5501L)
        assertNotNull(storedMedia)
        assertTrue(File(storedMedia!!.originalPath).isFile)
        assertTrue(File(storedMedia.thumbnailPath!!).isFile)
        assertTrue(storedMedia.originalPath.contains("confirmed_media${File.separator}user_42${File.separator}5501"))

        // Idempotent re-finalization returns alreadyFinalized = true without error
        val secondFinalize = mediaRepo.finalizeConfirmedMedia(
            accountKey = "user_42",
            transactionId = 5501L,
            snapId = 8801L,
            clientUuid = draftUuid,
            scanType = SmartSnapScanType.PRODUCT,
            sourceType = SmartSnapSourceType.PRODUCT_SCAN,
            isLocalOnly = false,
            sourceOriginalPath = storedMedia.originalPath,
            sourceThumbnailPath = storedMedia.thumbnailPath
        )
        assertTrue(secondFinalize is TransactionMediaFinalizeResult.Success)
        assertTrue((secondFinalize as TransactionMediaFinalizeResult.Success).alreadyFinalized)
    }

    @Test
    fun `item 2 and 3 - home and transactions render confirmed remote media only for owning account and never fake images`() = runBlocking {
        val (orig42, thumb42) = createDraftImages("user_42", "uuid-42")
        val finalized = mediaRepo.finalizeConfirmedMedia(
            accountKey = "user_42",
            transactionId = 101L,
            snapId = 201L,
            clientUuid = "uuid-42",
            scanType = SmartSnapScanType.PRODUCT,
            sourceType = SmartSnapSourceType.PRODUCT_SCAN,
            isLocalOnly = false,
            sourceOriginalPath = orig42.absolutePath,
            sourceThumbnailPath = thumb42.absolutePath
        )
        assertTrue(finalized is TransactionMediaFinalizeResult.Success)

        val map42 = mediaRepo.getMediaMapForAccount("user_42")
        val map99 = mediaRepo.getMediaMapForAccount("user_99")
        val mapLocal = mediaRepo.getMediaMapForAccount("local")
        assertEquals(setOf(101L), map42.keys)
        assertTrue("user_99 must never see user_42 media", map99.isEmpty())
        assertTrue("local mode must never see user_42 media", mapLocal.isEmpty())

        val cats = listOf(
            RemoteFinanceCategory(10L, RemoteCategoryOwnership.SYSTEM, true, "Ăn uống", RemoteCategoryType.EXPENSE, "food", "#D9AD91", true, true, false)
        )
        val txs = listOf(
            RemoteTransaction(101L, 10L, "EXPENSE", "Cà phê", BigDecimal("45000.00"), "Highlands", LocalDateTime.of(2026, 12, 4, 9, 0), null, "PRODUCT_SCAN"),
            RemoteTransaction(102L, 10L, "EXPENSE", "Siêu thị", BigDecimal("180000.00"), "WinMart", LocalDateTime.of(2026, 12, 4, 18, 0), null, "RECEIPT_SCAN")
        )

        val cards = mapRemoteTransactionsToCards(txs, cats, map42)
        val cardWithPhoto = cards.first { it.id == 101L }
        assertTrue(cardWithPhoto.hasPhotoAttachment)
        assertFalse(cardWithPhoto.isImageBroken)
        assertEquals(map42[101L]?.preferredThumbnailPath, cardWithPhoto.imagePath)

        // Confirmed receipt without local media must NOT invent a fake photo attachment
        val cardWithoutPhoto = cards.first { it.id == 102L }
        assertFalse(cardWithoutPhoto.hasPhotoAttachment)
        assertNull(cardWithoutPhoto.imagePath)
        assertEquals(HomeSourceKind.RECEIPT, cardWithoutPhoto.sourceKind)

        val weekly = buildRemoteHomeWeeklySnapshot(
            transactions = txs,
            transactionsLoading = false,
            transactionsError = null,
            categories = cats,
            referenceDate = LocalDate.of(2026, 12, 4),
            remoteMediaByTxId = map42
        )
        assertEquals(1, weekly.captures.size)
        assertEquals(101L, weekly.captures.single().transactionId)

        val recent = buildRemoteRecentTransactions(txs, cats, LocalDate.of(2026, 12, 4), remoteMediaByTxId = map42)
        assertTrue(recent.first { it.id == 101L }.hasPhotoAttachment)
        assertFalse(recent.first { it.id == 102L }.hasPhotoAttachment)
    }

    @Test
    fun `item 9 - deleting media removes both files and index only for owning account and transaction`() = runBlocking {
        val (orig42, thumb42) = createDraftImages("user_42", "u1")
        val (orig99, thumb99) = createDraftImages("user_99", "u2")
        mediaRepo.finalizeConfirmedMedia("user_42", 301L, 1L, "u1", SmartSnapScanType.RECEIPT, SmartSnapSourceType.RECEIPT_SCAN, false, orig42.absolutePath, thumb42.absolutePath)
        mediaRepo.finalizeConfirmedMedia("user_99", 301L, 2L, "u2", SmartSnapScanType.RECEIPT, SmartSnapSourceType.RECEIPT_SCAN, false, orig99.absolutePath, thumb99.absolutePath)

        val rec42 = mediaRepo.getMediaForTransaction("user_42", 301L)!!
        assertTrue(File(rec42.originalPath).isFile)

        // Delete only user_42/301
        assertTrue(mediaRepo.deleteMediaForTransaction("user_42", 301L))
        assertNull(mediaRepo.getMediaForTransaction("user_42", 301L))
        assertFalse(File(rec42.originalPath).exists())

        // user_99/301 remains completely intact
        val rec99 = mediaRepo.getMediaForTransaction("user_99", 301L)
        assertNotNull(rec99)
        assertTrue(File(rec99!!.originalPath).isFile)
    }

    @Test
    fun `item 9b - RemoteTransactionCrudViewModel deletes local media ONLY after server delete succeeds`() = runBlocking {
        val (orig, thumb) = createDraftImages("user_42", "u-del")
        mediaRepo.finalizeConfirmedMedia(
            accountKey = "user_42",
            transactionId = 808L,
            snapId = 909L,
            clientUuid = "u-del",
            scanType = SmartSnapScanType.PRODUCT,
            sourceType = SmartSnapSourceType.PRODUCT_SCAN,
            isLocalOnly = false,
            sourceOriginalPath = orig.absolutePath,
            sourceThumbnailPath = thumb.absolutePath
        )

        var serverShouldSucceed = false
        val fakeTxApi = object : TransactionApi {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> =
                Response.success(emptyList())
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> =
                Response.error(404, "".toResponseBody(null))
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> =
                Response.error(500, "".toResponseBody(null))
            override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> =
                Response.error(500, "".toResponseBody(null))
            override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> =
                if (serverShouldSucceed) Response.success(204, Unit)
                else Response.error(500, "".toResponseBody(null))
        }

        val session = AuthSessionSnapshot("tok", "42", Long.MAX_VALUE)
        val repo = RemoteTransactionRepository(fakeTxApi, { session })
        val vm = RemoteTransactionCrudViewModel(repo, { session }, Dispatchers.Unconfined)

        // 1. Server returns 500 -> media MUST NOT be deleted
        vm.deleteTransaction(
            id = 808L,
            onConfirmedDelete = { mediaRepo.deleteMediaForTransaction("user_42", 808L) }
        )
        delay(50)
        assertTrue(vm.mutationState.value is RemoteMutationUiState.ServerError)
        assertNotNull("Media must survive failed remote DELETE", mediaRepo.getMediaForTransaction("user_42", 808L))

        // 2. Server returns 204 -> media MUST be deleted
        vm.resetMutationState()
        serverShouldSucceed = true
        vm.deleteTransaction(
            id = 808L,
            onConfirmedDelete = { mediaRepo.deleteMediaForTransaction("user_42", 808L) }
        )
        delay(50)
        assertTrue(vm.mutationState.value is RemoteMutationUiState.Success)
        assertNull("Media must be removed after confirmed remote DELETE", mediaRepo.getMediaForTransaction("user_42", 808L))
    }
}
