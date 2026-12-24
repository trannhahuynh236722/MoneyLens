package com.moneylens.app.smartsnap

import com.google.gson.Gson
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.SessionRefreshResult
import com.moneylens.app.data.remote.smartsnap.ConfirmScanTransactionRequestDto
import com.moneylens.app.data.remote.smartsnap.ConfirmScanTransactionResponseDto
import com.moneylens.app.data.remote.smartsnap.SmartSnapScanApi
import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.nio.file.Files
import java.time.LocalDateTime

class SmartSnapConfirmRepositoryTest {

    private lateinit var tempRoot: File
    private lateinit var filesDir: File
    private lateinit var inboxStore: SnapInboxStore

    @Before
    fun setup() {
        tempRoot = Files.createTempDirectory("smartsnap_confirm_test_").toFile()
        filesDir = File(tempRoot, "files").apply { mkdirs() }
        val storeFile = File(SmartSnapPrivacyStorage.rootDir(filesDir), "drafts_v1.json")
        inboxStore = SnapInboxStore(storeFile, filesDir)
    }

    @After
    fun teardown() {
        tempRoot.deleteRecursively()
    }

    private class RecordedCall(
        val authorization: String,
        val idempotencyKey: String,
        val request: ConfirmScanTransactionRequestDto
    )

    private class FakeSmartSnapScanApi(
        private val handler: suspend (RecordedCall) -> Response<ConfirmScanTransactionResponseDto>
    ) : SmartSnapScanApi {
        val calls = mutableListOf<RecordedCall>()

        override suspend fun confirmScanTransaction(
            authorization: String,
            idempotencyKey: String,
            request: ConfirmScanTransactionRequestDto
        ): Response<ConfirmScanTransactionResponseDto> {
            val call = RecordedCall(authorization, idempotencyKey, request)
            calls.add(call)
            return handler(call)
        }
    }

    private fun activeSession(
        userId: String = "42",
        token: String = "tok-1",
        expiresAtMillis: Long = 2_000_000L,
        loginId: Long = 1L
    ) = AuthSessionSnapshot(
        accessToken = token,
        userId = userId,
        expiresAtMillis = expiresAtMillis,
        refreshToken = "refresh-1",
        loginId = loginId,
        epoch = 1L
    )

    private fun sampleDraft(
        uuid: String = SnapDraftResult.newUuid(),
        userId: String = "42",
        sourceType: SmartSnapSourceType = SmartSnapSourceType.PRODUCT_SCAN
    ): SnapDraftResult = SnapDraftResult(
        draftUuid = uuid,
        accountKey = "user_$userId",
        scanType = if (sourceType == SmartSnapSourceType.RECEIPT_SCAN) SmartSnapScanType.RECEIPT else SmartSnapScanType.PRODUCT,
        resolvedSourceType = sourceType,
        analysisSource = AnalysisSource.QUICK_SCAN,
        analysisStatus = AnalysisStatus.SUCCESS,
        buddyState = BuddyState.RECOGNIZED_SUCCESS,
        originalImagePath = "/private/orig.jpg",
        extractedTitle = "Cà phê sữa",
        suggestedAmount = 35_000L,
        amountSource = AmountSource.VISIBLE_PRICE,
        transactionDateIso = "2026-12-05T14:20:00",
        categoryId = 7L,
        categoryName = "Ăn uống",
        confirmationState = DraftConfirmationState.SAVED_IN_INBOX
    )

    @Test
    fun `scenario 16 - strict 10-field wire DTO and successful 201 and 200 replay remove draft from inbox`() = runBlocking {
        val gson = Gson()
        val api = FakeSmartSnapScanApi { call ->
            Response.success(
                201,
                ConfirmScanTransactionResponseDto(
                    transactionId = 9001L,
                    snapId = 5001L,
                    clientUuid = call.request.clientUuid,
                    sourceType = call.request.sourceType,
                    title = call.request.title,
                    amount = call.request.amount,
                    categoryId = call.request.categoryId,
                    walletId = call.request.walletId
                )
            )
        }
        val session = activeSession()
        val repo = SmartSnapConfirmRepository(
            api = api,
            sessionProvider = { session },
            sessionRefresher = null,
            nowMillisProvider = { 1_000_000L }
        )

        val draft = inboxStore.saveOrUpdateDraft(sampleDraft(sourceType = SmartSnapSourceType.BARCODE_SCAN))
        val outcome = repo.confirmScanTransaction(
            draft = draft,
            title = "Sữa tươi Vinamilk",
            amount = BigDecimal("36000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 5, 14, 20, 35),
            categoryId = 7L,
            walletId = null,
            merchantName = "WinMart",
            note = "Barcode scan",
            inboxStore = inboxStore
        )

        assertTrue(outcome is ConfirmScanOutcome.Confirmed)
        val confirmed = outcome as ConfirmScanOutcome.Confirmed
        assertEquals(9001L, confirmed.transactionId)
        assertEquals(5001L, confirmed.snapId)
        assertFalse(confirmed.replayed)

        // Draft must be removed from Snap Inbox only after confirmed success
        assertNull(inboxStore.getDraft("user_42", draft.draftUuid))

        // Verify strict wire contract keys (only exact 10 fields)
        val sent = api.calls.single()
        assertEquals("Bearer tok-1", sent.authorization)
        assertTrue(sent.idempotencyKey.matches(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")))
        assertEquals("BARCODE_SCAN", sent.request.sourceType)
        assertEquals("2026-12-05T14:20:35", sent.request.transactionDate)
        val jsonObj = gson.toJsonTree(sent.request).asJsonObject
        val allowed = setOf(
            "clientUuid", "snapId", "sourceType", "title", "amount",
            "transactionDate", "categoryId", "walletId", "merchantName", "note"
        )
        assertTrue("Unexpected keys in wire payload: ${jsonObj.keySet()}", allowed.containsAll(jsonObj.keySet()))
    }

    @Test
    fun lostRemoteCommitResponseLeavesJournalUnverifiedWithoutAnotherPost() = runBlocking {
        val session = activeSession()
        val memory = ProductMemoryRepository(File(tempRoot, "lost-response-memory"))
        val journalDir = File(tempRoot, "lost-response-journal")
        var simulatedTransactionCount = 0
        var simulatedWalletBalance = 500000L
        val api = FakeSmartSnapScanApi {
            simulatedTransactionCount++
            simulatedWalletBalance -= 18000L
            throw java.io.IOException("QA response dropped after commit")
        }
        val journal = PriceLearningJournal(journalDir, memory)
        val repo = SmartSnapConfirmRepository(api, { session }, null, { 1_000_000L }, priceJournal = journal)
        val price = BigDecimal("18000")
        val item = com.moneylens.app.ui.screens.transaction.TransactionItemUi("Trà 500ml", unitPrice = price)
        val draft = sampleDraft(sourceType = SmartSnapSourceType.RECEIPT_SCAN).copy(
            transactionItems = listOf(item), purchasePriceEvidence = mapOf(0 to PurchasePriceEvidence(
                PriceObservationSource.RECEIPT_OBSERVED, ReceiptFieldProvenance.OBSERVED, price))
        )
        assertTrue(repo.confirmScanTransaction(draft, "QA", price,
            LocalDateTime.of(2026, 12, 5, 14, 20), 7L, null, null, null, inboxStore)
            is ConfirmScanOutcome.NetworkUncertain)
        repeat(2) {
            PriceLearningJournal(journalDir, memory).replay(draft.accountKey, { true })
        }
        val recordFile = journalDir.walk().single { it.extension == "json" }
        assertEquals(PriceLearningState.AWAITING_TRANSACTION,
            Gson().fromJson(recordFile.readText(), PendingPriceLearning::class.java).state)
        assertEquals(1, api.calls.size)
        assertEquals(1, simulatedTransactionCount)
        assertEquals(482000L, simulatedWalletBalance)
        assertTrue(memory.listEntries(draft.accountKey).isEmpty())
    }

    @Test
    fun itemizedBasketAndReceiptSendSnapshotsAndPreserveConfirmedAmount() = runBlocking {
        var fail = true
        val api = FakeSmartSnapScanApi { call ->
            if (fail) Response.error(400, "{}".toResponseBody("application/json".toMediaType()))
            else Response.success(201, ConfirmScanTransactionResponseDto(
                transactionId = if (call.request.sourceType == "RECEIPT_SCAN") 9002L else 9001L,
                snapId = 5001L,
                clientUuid = call.request.clientUuid,
                sourceType = call.request.sourceType,
                amount = call.request.amount,
                items = call.request.items,
                itemTotalWarning = "CONFIRMED_TOTAL_DIFFERS"
            ))
        }
        val session = activeSession()
        val memoryDir = File(tempRoot, "price-memory")
        val memory = ProductMemoryRepository(memoryDir)
        val journalDir = File(tempRoot, "price-journal")
        val repo = SmartSnapConfirmRepository(api, { session }, null, { 1_000_000L },
            priceJournal = PriceLearningJournal(journalDir, memory))
        val item = com.moneylens.app.ui.screens.transaction.TransactionItemUi(
            "Táo", "kg", BigDecimal("0.500"), BigDecimal("240000")
        )
        for (source in listOf(SmartSnapSourceType.BASKET_SCAN, SmartSnapSourceType.RECEIPT_SCAN)) {
            val draft = inboxStore.saveOrUpdateDraft(
                sampleDraft(sourceType = source).copy(
                    transactionItems = listOf(item),
                    purchasePriceEvidence = mapOf(0 to PurchasePriceEvidence(
                        PriceObservationSource.USER_CONFIRMED, ReceiptFieldProvenance.USER_CONFIRMED,
                        requireNotNull(item.unitPrice)))
                )
            )
            if (fail) {
                assertTrue(repo.confirmScanTransaction(
                    draft, "QA", BigDecimal("115000"), LocalDateTime.of(2026, 12, 5, 14, 20),
                    7L, null, null, null, inboxStore
                ) is ConfirmScanOutcome.ValidationError)
                assertTrue(memory.listEntries(draft.accountKey).isEmpty())
                fail = false
            }
            val writeFault = File(memoryDir, "product_memory_v1.tmp")
            if (source == SmartSnapSourceType.BASKET_SCAN) assertTrue(writeFault.mkdirs())
            val outcome = repo.confirmScanTransaction(
                draft, "QA", BigDecimal("115000"), LocalDateTime.of(2026, 12, 5, 14, 20),
                7L, null, null, null, inboxStore
            ) as ConfirmScanOutcome.Confirmed
            assertEquals(BigDecimal("115000.00"), outcome.response.amount)
            assertEquals("CONFIRMED_TOTAL_DIFFERS", outcome.response.itemTotalWarning)
            val request = api.calls.last().request
            assertEquals(listOf(item), request.items)
            assertEquals(source.wireValue, request.sourceType)
            val modified = request.copy(items = listOf(item.copy(itemName = "Cam")))
            assertNotEquals(SmartSnapConfirmPayloadFingerprint.compute(session.userId, request),
                SmartSnapConfirmPayloadFingerprint.compute(session.userId, modified))
            if (source == SmartSnapSourceType.BASKET_SCAN) {
                assertTrue(memory.listEntries(draft.accountKey).isEmpty())
                assertTrue(writeFault.delete())
                val posts = api.calls.size
                repeat(2) { PriceLearningJournal(journalDir, memory).replay(draft.accountKey, { true }) }
                assertEquals(posts, api.calls.size)
            }
            val expectedCount = if (source == SmartSnapSourceType.RECEIPT_SCAN) 2 else 1
            assertEquals(expectedCount, memory.listEntries(draft.accountKey).single().priceObservationCount)
            repo.confirmScanTransaction(draft, "QA", BigDecimal("115000"), LocalDateTime.of(2026, 12, 5, 14, 20),
                7L, null, null, null, inboxStore)
            assertEquals(expectedCount, memory.listEntries(draft.accountKey).single().priceObservationCount)
        }
    }

    @Test
    fun `scenario 17 - IOException never auto-retries and preserves pendingIdempotencyKey for manual retry`() = runBlocking {
        var attempt = 0
        val api = FakeSmartSnapScanApi { call ->
            attempt++
            if (attempt == 1) throw IOException("timeout")
            Response.success(
                200,
                ConfirmScanTransactionResponseDto(
                    transactionId = 777L,
                    snapId = 888L,
                    clientUuid = call.request.clientUuid
                )
            )
        }
        val session = activeSession()
        val repo = SmartSnapConfirmRepository(
            api = api,
            sessionProvider = { session },
            sessionRefresher = null,
            nowMillisProvider = { 1_000_000L }
        )

        val draft = inboxStore.saveOrUpdateDraft(sampleDraft())
        val firstOutcome = repo.confirmScanTransaction(
            draft = draft,
            title = "Cà phê sữa",
            amount = BigDecimal("35000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 5, 14, 20, 0),
            categoryId = 7L,
            walletId = null,
            merchantName = null,
            note = null,
            inboxStore = inboxStore
        )

        assertTrue(firstOutcome is ConfirmScanOutcome.NetworkUncertain)
        assertEquals("Must NOT auto-retry POST on IOException", 1, api.calls.size)
        val firstKey = (firstOutcome as ConfirmScanOutcome.NetworkUncertain).idempotencyKey

        // Draft must remain in inbox with OUTCOME_UNKNOWN and the exact same pendingIdempotencyKey
        val savedAfterFail = inboxStore.getDraft("user_42", draft.draftUuid)!!
        assertEquals(DraftConfirmationState.OUTCOME_UNKNOWN, savedAfterFail.confirmationState)
        assertEquals(firstKey, savedAfterFail.pendingIdempotencyKey)

        // Manual retry reuses the exact same idempotency key and removes draft on 200 replay
        val secondOutcome = repo.confirmScanTransaction(
            draft = savedAfterFail,
            title = "Cà phê sữa",
            amount = BigDecimal("35000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 5, 14, 20, 0),
            categoryId = 7L,
            walletId = null,
            merchantName = null,
            note = null,
            inboxStore = inboxStore
        )
        assertTrue(secondOutcome is ConfirmScanOutcome.Confirmed)
        assertEquals(firstKey, api.calls[1].idempotencyKey)
        assertNull(inboxStore.getDraft("user_42", draft.draftUuid))
    }

    @Test
    fun `scenario 18 - 503 SMART_SNAP_SCAN_TX_DISABLED preserves draft and never falls back to MANUAL`() = runBlocking {
        val api = FakeSmartSnapScanApi {
            Response.error(
                503,
                """{"code":"SMART_SNAP_SCAN_TX_DISABLED","message":"Feature disabled"}"""
                    .toResponseBody("application/json".toMediaType())
            )
        }
        val session = activeSession()
        val repo = SmartSnapConfirmRepository(
            api = api,
            sessionProvider = { session },
            sessionRefresher = null,
            nowMillisProvider = { 1_000_000L }
        )

        val draft = inboxStore.saveOrUpdateDraft(sampleDraft(sourceType = SmartSnapSourceType.RECEIPT_SCAN))
        val outcome = repo.confirmScanTransaction(
            draft = draft,
            title = "Hóa đơn WinMart",
            amount = BigDecimal("120000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 5, 10, 0, 0),
            categoryId = 7L,
            walletId = null,
            merchantName = "WinMart",
            note = null,
            inboxStore = inboxStore
        )

        assertTrue(outcome is ConfirmScanOutcome.FeatureDisabled)
        assertEquals(1, api.calls.size)
        assertEquals("RECEIPT_SCAN", api.calls[0].request.sourceType)

        val kept = inboxStore.getDraft("user_42", draft.draftUuid)!!
        assertEquals(DraftConfirmationState.FEATURE_DISABLED, kept.confirmationState)
    }

    @Test
    fun `scenario 19 - 409 conflicts and session switch during 401 refresh abort safely without deleting draft`() = runBlocking {
        val conflictApi = FakeSmartSnapScanApi {
            Response.error(
                409,
                """{"code":"WALLET_ARCHIVED","message":"Wallet is archived"}"""
                    .toResponseBody("application/json".toMediaType())
            )
        }
        val session = activeSession()
        val conflictRepo = SmartSnapConfirmRepository(
            api = conflictApi,
            sessionProvider = { session },
            sessionRefresher = null,
            nowMillisProvider = { 1_000_000L }
        )
        val draft = inboxStore.saveOrUpdateDraft(sampleDraft())
        val conflictOutcome = conflictRepo.confirmScanTransaction(
            draft = draft,
            title = "Cà phê",
            amount = BigDecimal("35000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 5, 10, 0, 0),
            categoryId = 7L,
            walletId = 55L,
            merchantName = null,
            note = null,
            inboxStore = inboxStore
        )
        assertTrue(conflictOutcome is ConfirmScanOutcome.Conflict)
        assertEquals("WALLET_ARCHIVED", (conflictOutcome as ConfirmScanOutcome.Conflict).code)
        assertNotNull(inboxStore.getDraft("user_42", draft.draftUuid))

        // Session switches during refresh -> SessionChanged and never sends POST with wrong account
        var currentSession: AuthSessionSnapshot? = activeSession(userId = "42", expiresAtMillis = 500_000L, loginId = 1L)
        val switchingApi = FakeSmartSnapScanApi {
            Response.success(201, ConfirmScanTransactionResponseDto(transactionId = 1L, snapId = 1L))
        }
        val switchRepo = SmartSnapConfirmRepository(
            api = switchingApi,
            sessionProvider = { currentSession },
            sessionRefresher = {
                val switched = activeSession(userId = "99", loginId = 2L)
                currentSession = switched
                SessionRefreshResult.Refreshed(switched)
            },
            nowMillisProvider = { 1_000_000L }
        )
        val switchOutcome = switchRepo.confirmScanTransaction(
            draft = draft,
            title = "Cà phê",
            amount = BigDecimal("35000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 5, 10, 0, 0),
            categoryId = 7L,
            walletId = null,
            merchantName = null,
            note = null,
            inboxStore = inboxStore
        )
        assertEquals(ConfirmScanOutcome.SessionChanged, switchOutcome)
        assertTrue(switchingApi.calls.isEmpty())
    }

    @Test
    fun `scenario 20 - unauthenticated and cross-account confirmation requests are rejected`() = runBlocking {
        val api = FakeSmartSnapScanApi {
            Response.success(201, ConfirmScanTransactionResponseDto(transactionId = 1L, snapId = 1L))
        }
        val unauthRepo = SmartSnapConfirmRepository(
            api = api,
            sessionProvider = { null },
            sessionRefresher = null
        )
        val draft = sampleDraft(userId = "42")
        assertEquals(
            ConfirmScanOutcome.AuthenticationRequired,
            unauthRepo.confirmScanTransaction(
                draft = draft,
                title = "Test",
                amount = BigDecimal("10000.00"),
                transactionDate = LocalDateTime.now(),
                categoryId = 1L,
                walletId = null,
                merchantName = null,
                note = null
            )
        )

        val otherSession = activeSession(userId = "99", loginId = 2L)
        val crossRepo = SmartSnapConfirmRepository(
            api = api,
            sessionProvider = { otherSession },
            sessionRefresher = null
        )
        val crossOutcome = crossRepo.confirmScanTransaction(
            draft = draft,
            title = "Test",
            amount = BigDecimal("10000.00"),
            transactionDate = LocalDateTime.now(),
            categoryId = 1L,
            walletId = null,
            merchantName = null,
            note = null
        )
        assertTrue(crossOutcome is ConfirmScanOutcome.Forbidden)
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun `item 4 - media finalization failure enters MEDIA_FINALIZATION_PENDING and recovers without second POST`() = runBlocking {
        val draftDir = File(SmartSnapPrivacyStorage.rootDir(filesDir), "drafts/user_42").apply { mkdirs() }
        val missingPhotoPath = File(draftDir, "missing_orig.jpg").absolutePath
        val draft = inboxStore.saveOrUpdateDraft(
            sampleDraft().copy(originalImagePath = missingPhotoPath)
        )
        val pendingStore = PendingConfirmationStore(File(SmartSnapPrivacyStorage.rootDir(filesDir), "pending_confirmations_v1.json"))
        val mediaRepo = TransactionMediaRepository(filesDir, File(tempRoot, "cache").apply { mkdirs() })
        val api = FakeSmartSnapScanApi { call ->
            Response.success(
                201,
                ConfirmScanTransactionResponseDto(
                    transactionId = 4401L,
                    snapId = 7701L,
                    clientUuid = call.request.clientUuid,
                    sourceType = call.request.sourceType,
                    title = call.request.title,
                    amount = call.request.amount,
                    categoryId = call.request.categoryId
                )
            )
        }
        val session = activeSession()
        val repo = SmartSnapConfirmRepository(
            api = api,
            sessionProvider = { session },
            sessionRefresher = null,
            nowMillisProvider = { 1_000_000L },
            pendingStore = pendingStore,
            mediaRepository = mediaRepo
        )

        val firstOutcome = repo.confirmScanTransaction(
            draft = draft,
            title = "Cà phê sữa",
            amount = BigDecimal("35000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 5, 14, 20, 0),
            categoryId = 7L,
            walletId = null,
            merchantName = null,
            note = null,
            inboxStore = inboxStore
        )
        assertTrue(firstOutcome is ConfirmScanOutcome.MediaFinalizationPending)
        assertEquals(1, api.calls.size)
        val savedDraft = inboxStore.getDraft("user_42", draft.draftUuid)!!
        assertEquals(DraftConfirmationState.MEDIA_FINALIZATION_PENDING, savedDraft.confirmationState)

        // Restore source image and retry -> must finalize media WITHOUT issuing a second POST
        File(missingPhotoPath).writeBytes(byteArrayOf(7, 7, 7, 7))
        val recoveryOutcome = repo.retryPendingAction(savedDraft, inboxStore)
        assertTrue(recoveryOutcome is ConfirmScanOutcome.Confirmed)
        assertEquals("Recovery must NEVER issue a second POST", 1, api.calls.size)
        assertNull(inboxStore.getDraft("user_42", draft.draftUuid))
        assertNotNull(mediaRepo.getMediaForTransaction("user_42", 4401L))
    }

    @Test
    fun `receipt image upload resumes idempotently without reposting transaction`() = runBlocking {
        val image = File(tempRoot, "receipt.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val draft = inboxStore.saveOrUpdateDraft(
            sampleDraft(sourceType = SmartSnapSourceType.RECEIPT_SCAN).copy(originalImagePath = image.absolutePath)
        )
        val pendingStore = PendingConfirmationStore(File(SmartSnapPrivacyStorage.rootDir(filesDir), "receipt_pending_v1.json"))
        val api = FakeSmartSnapScanApi { call ->
            Response.success(201, ConfirmScanTransactionResponseDto(
                transactionId = 4501L, snapId = 7801L, clientUuid = call.request.clientUuid,
                sourceType = call.request.sourceType, title = call.request.title,
                amount = call.request.amount, categoryId = call.request.categoryId
            ))
        }
        val session = activeSession()
        var uploadCalls = 0
        val repo = SmartSnapConfirmRepository(
            api = api, sessionProvider = { session }, sessionRefresher = null,
            nowMillisProvider = { 1_000_000L }, pendingStore = pendingStore, mediaRepository = null,
            receiptImageUploader = { owner, transactionId, path ->
                uploadCalls++
                assertEquals("42", owner.userId)
                assertEquals(4501L, transactionId)
                assertEquals(image.absolutePath, path)
                uploadCalls > 1
            }
        )
        val first = repo.confirmScanTransaction(
            draft = draft, title = "Cửa hàng QA", amount = BigDecimal("35000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 5, 14, 20, 0), categoryId = 7L,
            walletId = null, merchantName = "Cửa hàng QA", note = null, inboxStore = inboxStore
        )
        assertTrue(first is ConfirmScanOutcome.MediaFinalizationPending)
        assertEquals(1, api.calls.size)
        assertEquals(1, uploadCalls)
        val pending = inboxStore.getDraft("user_42", draft.draftUuid)!!
        assertEquals(DraftConfirmationState.MEDIA_FINALIZATION_PENDING, pending.confirmationState)

        val recovered = repo.retryPendingAction(pending, inboxStore)
        assertTrue(recovered is ConfirmScanOutcome.Confirmed)
        assertEquals("Image recovery must not create another transaction", 1, api.calls.size)
        assertEquals(2, uploadCalls)
        assertNull(inboxStore.getDraft("user_42", draft.draftUuid))
    }

    @Test
    fun `item 5 - pre-POST durable write failure aborts confirmation before network dispatch`() = runBlocking {
        // Point pendingStore at a non-empty directory so atomic delete/rename fails deterministically
        val blockingDir = File(tempRoot, "unwritable_store_dir").apply {
            mkdirs()
            File(this, "keep.txt").writeText("keep")
        }
        val failingPendingStore = PendingConfirmationStore(blockingDir)
        val api = FakeSmartSnapScanApi {
            Response.success(201, ConfirmScanTransactionResponseDto(transactionId = 1L, snapId = 1L))
        }
        val session = activeSession()
        val repo = SmartSnapConfirmRepository(
            api = api,
            sessionProvider = { session },
            sessionRefresher = null,
            nowMillisProvider = { 1_000_000L },
            pendingStore = failingPendingStore,
            mediaRepository = null
        )

        val draft = inboxStore.saveOrUpdateDraft(sampleDraft())
        val outcome = repo.confirmScanTransaction(
            draft = draft,
            title = "Cà phê",
            amount = BigDecimal("35000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 5, 14, 20, 0),
            categoryId = 7L,
            walletId = null,
            merchantName = null,
            note = null,
            inboxStore = inboxStore
        )
        assertTrue(outcome is ConfirmScanOutcome.ServerError)
        assertTrue("Network POST must never fire when pre-POST durable write fails", api.calls.isEmpty())
    }

    @Test
    fun `item 6 7 8 10 - stuck confirming reconciles to OUTCOME_UNKNOWN locks payload matches fingerprint rejects double-submit and allows edit after DEFINITELY_REJECTED`() = runBlocking {
        val pendingFile = File(SmartSnapPrivacyStorage.rootDir(filesDir), "pending_confirmations_v1.json")
        val pendingStore = PendingConfirmationStore(pendingFile)
        val draftUuid = "11111111-1111-4111-8111-111111111111"
        val txDate = LocalDateTime.of(2026, 4, 15, 14, 30, 0)
        val canonicalReq = ConfirmScanTransactionRequestDto(
            clientUuid = draftUuid,
            snapId = null,
            sourceType = "RECEIPT_SCAN",
            title = "Cafe|Highlands",
            amount = BigDecimal("55000.00"),
            transactionDate = "2026-04-15T14:30:00",
            categoryId = 11L,
            walletId = 1L,
            merchantName = "Store",
            note = "Note"
        )
        val fp1 = SmartSnapConfirmPayloadFingerprint.compute("101", canonicalReq)
        val fp2 = SmartSnapConfirmPayloadFingerprint.compute(
            "101",
            canonicalReq.copy(title = "Cafe", merchantName = "Highlands|Store")
        )
        assertEquals(64, fp1.length)
        assertNotEquals("Length-prefixed fingerprint must prevent delimiter collisions", fp1, fp2)

        val session101 = activeSession(userId = "101")
        val idempKey = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"

        // Simulate crash while CONFIRMING persisted on disk
        assertTrue(
            pendingStore.upsert(
                PendingConfirmationRecord(
                    accountKey = "user_101",
                    userId = "101",
                    draftUuid = draftUuid,
                    idempotencyKey = idempKey,
                    canonicalPayload = canonicalReq,
                    payloadFingerprint = fp1,
                    state = ConfirmationLifecycleState.CONFIRMING
                )
            )
        )

        // Fresh store/repository read reconciles stuck CONFIRMING -> OUTCOME_UNKNOWN
        val freshPendingStore = PendingConfirmationStore(pendingFile)
        val reconciled = freshPendingStore.getRecord("user_101", draftUuid)!!
        assertEquals(ConfirmationLifecycleState.OUTCOME_UNKNOWN, reconciled.state)

        var step = 0
        val api = FakeSmartSnapScanApi { call ->
            step++
            Response.success(
                200,
                ConfirmScanTransactionResponseDto(
                    transactionId = 6601L,
                    snapId = 9901L,
                    clientUuid = call.request.clientUuid,
                    sourceType = call.request.sourceType
                )
            )
        }
        val repo = SmartSnapConfirmRepository(
            api = api,
            sessionProvider = { session101 },
            sessionRefresher = null,
            nowMillisProvider = { 1_000_000L },
            pendingStore = freshPendingStore,
            mediaRepository = null
        )
        val draft = inboxStore.saveOrUpdateDraft(
            sampleDraft(uuid = draftUuid, userId = "101", sourceType = SmartSnapSourceType.RECEIPT_SCAN)
                .copy(originalImagePath = "")
        )

        // Mutated payload during OUTCOME_UNKNOWN MUST be blocked without sending POST
        val mutatedOutcome = repo.confirmScanTransaction(
            draft = draft,
            title = "Cafe|Highlands",
            amount = BigDecimal("99000.00"),
            transactionDate = txDate,
            categoryId = 11L,
            walletId = 1L,
            merchantName = "Store",
            note = "Note",
            inboxStore = inboxStore
        )
        assertTrue(mutatedOutcome is ConfirmScanOutcome.Conflict)
        assertEquals("PAYLOAD_LOCKED_OUTCOME_UNKNOWN", (mutatedOutcome as ConfirmScanOutcome.Conflict).code)
        assertTrue(api.calls.isEmpty())

        // Retry with exact locked payload replays the original idempotencyKey and confirms
        val retryOutcome = repo.retryPendingAction(draft, inboxStore)
        assertTrue(retryOutcome is ConfirmScanOutcome.Confirmed)
        assertEquals(1, api.calls.size)
        assertEquals(idempKey, api.calls.single().idempotencyKey)

        // Double-submit / stale draft for already CONFIRMED uuid cannot spawn another POST
        val doubleSubmitOutcome = repo.confirmScanTransaction(
            draft = draft,
            title = "Cafe|Highlands",
            amount = BigDecimal("55000.00"),
            transactionDate = txDate,
            categoryId = 11L,
            walletId = 1L,
            merchantName = "Store",
            note = "Note",
            inboxStore = inboxStore
        )
        assertTrue(doubleSubmitOutcome is ConfirmScanOutcome.Conflict)
        assertEquals("SCAN_DRAFT_ALREADY_CONFIRMED", (doubleSubmitOutcome as ConfirmScanOutcome.Conflict).code)
        assertEquals(1, api.calls.size)

        // Item 10: Definitive 422 transitions to DEFINITELY_REJECTED and permits editing + new idempotencyKey
        val rejectUuid = SnapDraftResult.newUuid()
        val rejectDraft = inboxStore.saveOrUpdateDraft(
            sampleDraft(uuid = rejectUuid, userId = "101").copy(originalImagePath = "")
        )
        var rejectCallCount = 0
        val rejectThenAcceptApi = FakeSmartSnapScanApi { call ->
            rejectCallCount++
            if (rejectCallCount == 1) {
                Response.error(
                    422,
                    """{"code":"CATEGORY_INACTIVE","message":"Inactive category"}"""
                        .toResponseBody("application/json".toMediaType())
                )
            } else {
                Response.success(
                    201,
                    ConfirmScanTransactionResponseDto(
                        transactionId = 6602L,
                        snapId = 9902L,
                        clientUuid = call.request.clientUuid,
                        sourceType = call.request.sourceType
                    )
                )
            }
        }
        val rejectRepo = SmartSnapConfirmRepository(
            api = rejectThenAcceptApi,
            sessionProvider = { session101 },
            sessionRefresher = null,
            nowMillisProvider = { 1_000_000L },
            pendingStore = freshPendingStore,
            mediaRepository = null
        )
        val rejectedOutcome = rejectRepo.confirmScanTransaction(
            draft = rejectDraft,
            title = "Cà phê",
            amount = BigDecimal("35000.00"),
            transactionDate = txDate,
            categoryId = 99L,
            walletId = null,
            merchantName = null,
            note = null,
            inboxStore = inboxStore
        )
        assertTrue(rejectedOutcome is ConfirmScanOutcome.ValidationError)
        assertEquals(ConfirmationLifecycleState.DEFINITELY_REJECTED, freshPendingStore.getRecord("user_101", rejectUuid)!!.state)
        val draftAfterReject = inboxStore.getDraft("user_101", rejectUuid)!!
        assertEquals(DraftConfirmationState.DEFINITELY_REJECTED, draftAfterReject.confirmationState)

        val fixedOutcome = rejectRepo.confirmScanTransaction(
            draft = draftAfterReject,
            title = "Cà phê sửa",
            amount = BigDecimal("40000.00"),
            transactionDate = txDate,
            categoryId = 11L,
            walletId = null,
            merchantName = null,
            note = null,
            inboxStore = inboxStore
        )
        assertTrue(fixedOutcome is ConfirmScanOutcome.Confirmed)
        assertNotEquals(rejectThenAcceptApi.calls[0].idempotencyKey, rejectThenAcceptApi.calls[1].idempotencyKey)
    }
}
