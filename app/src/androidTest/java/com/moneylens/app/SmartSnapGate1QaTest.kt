package com.moneylens.app

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import com.moneylens.app.data.*
import com.moneylens.app.ui.screens.camera.ReceiptReviewScreen
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.smartsnap.SmartSnapScanApi
import com.moneylens.app.data.remote.smartsnap.SmartSnapCommitLookupApi
import com.google.gson.Gson
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.screens.transaction.ReceiptBreakdownUi
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionDetailScreen
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

class SmartSnapGate1QaTest {
    @get:Rule val compose = createComposeRule()
    private val target get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val args get() = InstrumentationRegistry.getArguments()
    private val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false).build()
    private val base = "http://127.0.0.1:8082/"
    private val runDirectory get() = File(target.filesDir, "ss06-gate1/${args.getString("qaRun")}").apply { mkdirs() }
    private val isolated get() = object : ContextWrapper(target) {
        override fun getApplicationContext() = this
        override fun getFilesDir() = runDirectory
        override fun getNoBackupFilesDir() = File(runDirectory, "no_backup").apply { mkdirs() }
    }
    private val date = LocalDateTime.of(2026, 12, 11, 9, 0)

    private fun http(path: String, token: String? = null, payload: JSONObject? = null): Pair<Int, String> {
        val request = Request.Builder().url(base + path)
        token?.let { request.header("Authorization", "Bearer $it") }
        payload?.let { request.post(it.toString().toRequestBody("application/json".toMediaType())) }
        return client.newCall(request.build()).execute().use { it.code to it.body!!.string() }
    }

    private fun identity(provider: String = "DISABLED"): String {
        assumeTrue(args.getString("qaRun").orEmpty().matches(Regex("[0-9a-f]{32}")))
        assertEquals(base, BuildConfig.API_BASE_URL)
        val (status, body) = http("__qa/identity")
        assertEquals(200, status)
        val result = JSONObject(body)
        assertEquals("isolated-qa", result.getString("environment"))
        assertEquals(provider, result.getString("provider"))
        assertTrue(result.getInt("dbPort") in 1024..65535 && result.getInt("dbPort") != 3306)
        return result.getString("schema").also { assertTrue(it.matches(Regex("moneylens_qa_[0-9a-f]{32}"))) }
    }

    @Test fun readOnlyPreflight() {
        identity()
        assertEquals(401, http("api/transactions").first)
    }

    private fun owner(id: Int): AuthSessionSnapshot {
        val (status, body) = http("api/auth/login", payload = JSONObject()
            .put("email", "qa.finance$id@example.com").put("password", requireNotNull(args.getString("qaPassword$id"))))
        assertEquals(200, status)
        val login = JSONObject(body)
        assertEquals(id, login.getInt("userId"))
        return AuthSessionSnapshot(login.getString("accessToken"), id.toString(), System.currentTimeMillis() + 600000)
    }

    private fun balance(owner: AuthSessionSnapshot): Long {
        val (code, body) = http("api/v1/finance/wallets/1001/balance", owner.accessToken)
        assertEquals(200, code)
        return JSONObject(body).getLong("currentBalance")
    }

    private fun detail(owner: AuthSessionSnapshot, id: Long): JSONObject {
        val (status, body) = http("api/transactions/$id", owner.accessToken)
        assertEquals(200, status)
        return JSONObject(body)
    }

    private fun api(client: OkHttpClient = this.client) = Retrofit.Builder().baseUrl(base).client(client)
        .addConverterFactory(GsonConverterFactory.create()).build().create(SmartSnapScanApi::class.java)

    private fun gate3bDraft(label: String, amount: Long): SnapDraftResult {
        val price = amount.toBigDecimal()
        val item = TransactionItemUi(label, quantity = 1.toBigDecimal(), unitPrice = price, lineTotal = price)
        return SnapDraftResult(SnapDraftResult.newUuid(), "user_101", SmartSnapScanType.RECEIPT,
            SmartSnapSourceType.RECEIPT_SCAN, AnalysisSource.QUICK_SCAN, AnalysisStatus.SUCCESS,
            BuddyState.NEEDS_USER_REVIEW, "", transactionDateIso = date.toString(),
            transactionItems = listOf(item), purchasePriceEvidence = mapOf(0 to PurchasePriceEvidence(
                PriceObservationSource.RECEIPT_OBSERVED, ReceiptFieldProvenance.OBSERVED, price)))
    }

    private fun commitLookup() = Retrofit.Builder().baseUrl(base).client(client)
        .addConverterFactory(GsonConverterFactory.create()).build().create(SmartSnapCommitLookupApi::class.java)

    private fun observationCount(memory: List<ProductMemoryEntry>) = memory.sumOf { it.activeObservations.size }

    @Test fun gate3bCommitThenLoseResponse() = runBlocking {
        val schema = identity()
        val owner = owner(101)
        val categories = http("api/v1/finance/categories", owner.accessToken)
        assertEquals(200, categories.first)
        assertTrue(Regex(""""categoryId"\s*:\s*11\b""").containsMatchIn(categories.second))
        val initial = balance(owner)
        val inbox = SnapInboxStore(isolated)
        val blocked = File(SmartSnapPrivacyStorage.rootDir(runDirectory), "product_memory_v1.tmp")
        assertTrue(blocked.mkdir())
        val goodDraft = gate3bDraft("Trà nhài QA 180ml", 18000)
        val confirmed = SmartSnapConfirmRepository(isolated, api()) { owner }.confirmScanTransaction(
            goodDraft, "Gate 3B price write failure", 18000.toBigDecimal(), date, 11, 1001, null, null, inbox)
            as ConfirmScanOutcome.Confirmed

        val lost = gate3bDraft("Nước cam QA 500ml", 23000)
        var committedStatus = 0
        var lostId = 0L
        var postCount = 0
        val drop = api(client.newBuilder().addInterceptor { chain ->
            postCount++
            chain.proceed(chain.request()).use { server ->
                committedStatus = server.code
                lostId = JSONObject(requireNotNull(server.body).string()).getLong("transactionId")
            }
            throw IOException("QA discarded the actual committed HTTP response before Retrofit returned it")
        }.build())
        val uncertain = SmartSnapConfirmRepository(isolated, drop) { owner }.confirmScanTransaction(
            lost, "Gate 3B lost response", 23000.toBigDecimal(), date, 11, 1001, null, null, inbox)
        assertTrue(uncertain is ConfirmScanOutcome.NetworkUncertain)
        assertEquals(201, committedStatus)
        assertEquals(1, postCount)
        assertTrue(lostId > 0 && lostId != confirmed.transactionId)
        assertEquals(initial - 41000, balance(owner))
        assertEquals(0, observationCount(ProductMemoryRepository(isolated).listEntries("user_101")))
        val record = requireNotNull(PendingConfirmationStore(isolated).getRecord("user_101", lost.draftUuid))
        assertEquals(ConfirmationLifecycleState.OUTCOME_UNKNOWN, record.state)
        assertNull(record.confirmedTransactionId)
        val journalFile = File(isolated.noBackupFilesDir, "price_learning_v1").walk()
            .filter { it.extension == "json" }.single {
                Gson().fromJson(it.readText(), PendingPriceLearning::class.java).attemptKey == record.idempotencyKey
            }
        val state = Gson().fromJson(journalFile.readText(), PendingPriceLearning::class.java)
        assertEquals(PriceLearningState.AWAITING_TRANSACTION, state.state)
        assertNull(state.transactionId)
        assertTrue(blocked.delete())
        val evidence = JSONObject().put("schema", schema).put("firstId", confirmed.transactionId)
            .put("lostId", lostId).put("draft", lost.draftUuid).put("pid", android.os.Process.myPid())
            .put("walletBefore", initial).put("walletAfter", balance(owner)).put("droppedStatus", committedStatus)
            .put("observationsBefore", 0)
        File(runDirectory, "gate3b.json").writeText(evidence.toString())
        println("GATE3B_PHASE1 $evidence")
    }

    @Test fun gate3bRecoverAfterProcessRestart() = runBlocking {
        val evidence = JSONObject(File(runDirectory, "gate3b.json").readText())
        assertEquals(evidence.getString("schema"), identity())
        assertNotEquals(evidence.getInt("pid"), android.os.Process.myPid())
        val owner = owner(101)
        val other = owner(202)
        val pending = PendingConfirmationStore(isolated)
        val journal = PriceLearningJournal(isolated)
        val memory = ProductMemoryRepository(isolated)
        val api = commitLookup()
        val uuid = evidence.getString("draft")
        val record = requireNotNull(pending.getRecord("user_101", uuid))
        suspend fun lookup(session: AuthSessionSnapshot, id: String, fingerprint: String = record.payloadFingerprint) =
            api.lookup("Bearer ${session.accessToken}", id, record.idempotencyKey, fingerprint)
        val own = lookup(owner, uuid)
        assertEquals(200, own.code())
        assertEquals("no-store", own.headers()["Cache-Control"])
        assertEquals(evidence.getLong("lostId"), own.body()?.transactionId)
        val foreign = lookup(other, uuid)
        assertEquals(404, foreign.code())
        assertFalse(requireNotNull(foreign.errorBody()).string().contains(uuid))
        assertEquals(404, lookup(owner, SnapDraftResult.newUuid()).code())
        assertEquals(409, lookup(owner, uuid, "0".repeat(64)).code())

        val files = File(isolated.noBackupFilesDir, "price_learning_v1").walk()
            .filter { it.extension == "json" }.associateWith { it.readText() }
        val before = http("api/transactions", owner.accessToken)
        assertEquals(200, before.first)
        journal.recoverRemote(other, pending, api) { other }
        assertEquals(0, observationCount(memory.listEntries("user_202")))
        assertEquals(0, observationCount(memory.listEntries("user_101")))
        repeat(3) { journal.recoverRemote(owner, pending, api) { owner } }
        val entries = memory.listEntries("user_101")
        assertEquals(2, observationCount(entries))
        val edited = entries.single { it.activeObservations.single().transactionId == evidence.getLong("lostId") }
        val deleted = entries.single { it.activeObservations.single().transactionId == evidence.getLong("firstId") }
        assertTrue(memory.updateObservation("user_101", edited.memoryId, edited.activeObservations.single().observationId,
            21000.toBigDecimal()))
        assertTrue(memory.deleteObservation("user_101", deleted.memoryId, deleted.activeObservations.single().observationId))
        // Simulate a stale checkpoint after the observations were already written.
        files.forEach { (file, prior) -> file.writeText(prior) }
        repeat(2) { journal.recoverRemote(owner, pending, api) { owner } }
        val after = memory.listEntries("user_101").flatMap { it.activeObservations }
        assertEquals(21000.toBigDecimal(), after.single().unitPrice)
        assertEquals(evidence.getLong("lostId"), after.single().transactionId)
        assertEquals(evidence.getLong("walletAfter"), balance(owner))
        assertEquals(before, http("api/transactions", owner.accessToken))
        val tx = detail(owner, evidence.getLong("lostId"))
        assertEquals("RECEIPT_SCAN", tx.getString("sourceType"))
        assertEquals(23000, tx.getJSONArray("items").getJSONObject(0).getInt("unitPrice"))
        println("GATE3B_PHASE2 " + evidence.put("newPid", android.os.Process.myPid())
            .put("postReplayObservations", 2).put("postEditDeleteReplayObservations", after.size)
            .put("walletAfterReplay", balance(owner)).put("lookupA", 200).put("lookupB", 404)
            .put("unknown", 404).put("mismatch", 409))
    }

    @Test fun gate3bDisabledPreservesDraft() = runBlocking {
        identity()
        val owner = owner(101)
        val draft = gate3bDraft("Bánh QA", 13000)
        val initial = balance(owner)
        val inbox = SnapInboxStore(isolated)
        val outcome = SmartSnapConfirmRepository(isolated, api()) { owner }.confirmScanTransaction(
            draft, "Gate 3B feature off", 13000.toBigDecimal(), date, 11, 1001, null, null, inbox)
        assertTrue(outcome is ConfirmScanOutcome.FeatureDisabled)
        assertNotNull(inbox.getDraft("user_101", draft.draftUuid))
        val record = requireNotNull(PendingConfirmationStore(isolated).getRecord("user_101", draft.draftUuid))
        assertEquals("SMART_SNAP_SCAN_TX_DISABLED", record.lastErrorCode)
        assertEquals(initial, balance(owner))
        File(runDirectory, "gate3b-disabled.txt").writeText(draft.draftUuid)
        println("GATE3B_DISABLED HTTP 503 SMART_SNAP_SCAN_TX_DISABLED wallet=$initial")
    }

    @Test fun gate3bEnabledReadsPreservedDraft() = runBlocking {
        identity()
        val owner = owner(101)
        val uuid = File(runDirectory, "gate3b-disabled.txt").readText()
        assertNotNull(SnapInboxStore(isolated).getDraft("user_101", uuid))
        val pending = PendingConfirmationStore(isolated)
        PriceLearningJournal(isolated).recoverRemote(owner, pending, commitLookup()) { owner }
        assertNotNull(SnapInboxStore(isolated).getDraft("user_101", uuid))
        assertEquals(500000L, balance(owner))
        assertEquals(0, observationCount(ProductMemoryRepository(isolated).listEntries("user_101")))
        println("GATE3B_ENABLED draft retained; wallet=500000; observations=0")
    }

    @Test fun gate3cProductReviewUsesConsentedCropOverRealQaHttp() {
        identity("FAKE_QA")
        val session = owner(101)
        val other = owner(202)
        fun status(token: String): JSONObject {
            val response = http("api/v1/smart-snap/hybrid-status", token)
            assertEquals(200, response.first)
            return JSONObject(response.second)
        }
        val creditBefore = status(session.accessToken).getInt("creditsRemaining")
        val otherBefore = status(other.accessToken).getInt("creditsRemaining")
        val walletBefore = balance(session)
        val txBefore = http("api/transactions", session.accessToken)
        val uuid = SnapDraftResult.newUuid()
        val fixture = File(runDirectory, "gate3c-product.png")
        val bit = Bitmap.createBitmap(640, 420, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bit)
        canvas.drawColor(android.graphics.Color.WHITE)
        val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(29, 64, 121)
            textSize = 55f
        }
        canvas.drawText("VINAMILK", 140f, 180f, ink)
        canvas.drawText("180 ml", 180f, 255f, ink)
        fixture.outputStream().use { bit.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bit.recycle()

        compose.runOnUiThread {
            AuthSessionStore.save(session.accessToken, "101", "QA A", "qa.finance101@example.com", 600)
            SmartSnapSessionDraftCache.put(SnapDraftResult(
                uuid, "user_101", SmartSnapScanType.PRODUCT, SmartSnapSourceType.PRODUCT_SCAN,
                AnalysisSource.QUICK_SCAN, AnalysisStatus.PARTIAL, BuddyState.NEEDS_USER_REVIEW, fixture.path,
                transactionDateIso = "2026-12-13T08:00:00", confirmationState = DraftConfirmationState.SAVED_IN_INBOX,
                hybridState = HybridRecognitionState.PARTIALLY_IDENTIFIED,
                productFocus = ProductRoiEvidence(NormalizedProductRoi(.12f, .15f, .90f, .80f),
                    ProductFocusState.USER_SELECTED, "gate3c-fixture", 1, userSelected = true)
            ))
        }
        try {
            compose.setContent {
                MoneyLensTheme {
                    CompositionLocalProvider(LocalTransactionStore provides TransactionStore(target),
                        LocalFinanceStore provides FinanceStore(target)) {
                        ReceiptReviewScreen(fixture.path, SmartSnapScanType.PRODUCT, uuid, onBack = {}, onRetake = {})
                    }
                }
            }
            val ask = compose.onNodeWithTag("review-ask-buddy-online")
            ask.performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("cloud-submit").performScrollTo().assertIsNotEnabled()
            assertEquals(creditBefore, status(session.accessToken).getInt("creditsRemaining"))
            for (tag in listOf("cloud-consent", "cloud-age", "cloud-crop", "cloud-region")) {
                compose.onNodeWithTag(tag).performScrollTo().performClick()
            }
            val submit = compose.onNodeWithTag("cloud-submit")
            submit.performScrollTo()
            compose.waitUntil(15000) { runCatching { submit.assertIsEnabled() }.isSuccess }
            compose.onNodeWithContentDescription("Vùng ảnh cắt gửi AI").performScrollTo()
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { screenshot ->
                File(runDirectory, "gate3c-consent.png").outputStream().use {
                    screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
            submit.performScrollTo().performClick()
            compose.waitUntil(20000) { SmartSnapSessionDraftCache.get("user_101", uuid)?.cloudProviderType == "FAKE_QA" }
            val fused = requireNotNull(SmartSnapSessionDraftCache.get("user_101", uuid))
            assertNull(fused.suggestedAmount)
            assertNotNull(fused.productName)
            val savedLocalDraft = runBlocking { SnapInboxStore(target).getDraft("user_101", uuid) }
            assertNotNull(savedLocalDraft)
            assertNull(savedLocalDraft?.cloudProviderType)
            assertEquals(creditBefore - 1, status(session.accessToken).getInt("creditsRemaining"))
            assertEquals(otherBefore, status(other.accessToken).getInt("creditsRemaining"))
            assertEquals(walletBefore, balance(session))
            assertEquals(txBefore, http("api/transactions", session.accessToken))
            assertEquals(0, runBlocking { ProductMemoryRepository(target).listEntries("user_101").size })
            compose.onNodeWithText("Đã hiểu").performClick()
            compose.onNodeWithTag("review-product-title-input").performScrollTo()
            compose.waitForIdle()
            File(runDirectory, "gate3c-review.png").outputStream().use {
                assertTrue(compose.onRoot().captureToImage().asAndroidBitmap()
                    .compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            println("GATE3C_UI creditA=$creditBefore->${creditBefore - 1} creditB=$otherBefore wallet=$walletBefore price=null")
        } finally {
            compose.runOnUiThread { AuthSessionStore.clear() }
        }
    }

    @Test fun confirmBasketReceiptAndInterruptions() = runBlocking {
        val schema = identity()
        val owner = owner(101)
        val initial = balance(owner)
        val inbox = SnapInboxStore(isolated)
        val memory = ProductMemoryRepository(isolated)
        val posts = AtomicInteger()
        val real = api(client.newBuilder().addInterceptor { chain ->
            posts.incrementAndGet()
            chain.proceed(chain.request())
        }.build())
        fun repository(api: SmartSnapScanApi = real) = SmartSnapConfirmRepository(isolated, api) { owner }
        val basketItems = listOf(
            TransactionItemUi("Trà QA 180ml", quantity = 1.toBigDecimal(), unitPrice = 18000.toBigDecimal()),
            TransactionItemUi("Giá chưa biết", quantity = 1.toBigDecimal()),
            TransactionItemUi("Giá tham khảo QA", quantity = 1.toBigDecimal(), unitPrice = 7000.toBigDecimal())
        )
        val receiptItems = listOf(
            TransactionItemUi("Táo QA 1kg", "kg", "0.5".toBigDecimal(), 200000.toBigDecimal()),
            TransactionItemUi("Trà QA 1L", quantity = 1.toBigDecimal(), unitPrice = 20000.toBigDecimal())
        )
        fun draft(type: SmartSnapSourceType, items: List<TransactionItemUi>, path: String = "") = SnapDraftResult(
            SnapDraftResult.newUuid(), "user_101", if (type == SmartSnapSourceType.RECEIPT_SCAN)
                SmartSnapScanType.RECEIPT else SmartSnapScanType.PRODUCT, type, AnalysisSource.QUICK_SCAN,
            AnalysisStatus.SUCCESS, BuddyState.NEEDS_USER_REVIEW, path,
            transactionDateIso = date.toString() + ":00", transactionItems = items,
            receiptBreakdown = if (type == SmartSnapSourceType.RECEIPT_SCAN)
                ReceiptBreakdownUi(null, 5000.toBigDecimal(), 5000.toBigDecimal(), "EXCLUSIVE") else null,
            purchasePriceEvidence = items.mapIndexedNotNull { index, item ->
                item.unitPrice?.let { price -> index to PurchasePriceEvidence(
                    when {
                        item.itemName.startsWith("Giá tham khảo") -> PriceObservationSource.REFERENCE_ESTIMATE
                        type == SmartSnapSourceType.RECEIPT_SCAN -> PriceObservationSource.RECEIPT_OBSERVED
                        else -> PriceObservationSource.USER_CONFIRMED
                    },
                    if (type == SmartSnapSourceType.RECEIPT_SCAN) ReceiptFieldProvenance.OBSERVED
                    else ReceiptFieldProvenance.USER_CONFIRMED, price)
                }
            }.toMap()
        )
        suspend fun confirm(repo: SmartSnapConfirmRepository, draft: SnapDraftResult, amount: Long) =
            repo.confirmScanTransaction(draft, "SS06 ${draft.resolvedSourceType}", amount.toBigDecimal(), date,
                11, 1001, null, null, inbox)
        val basket = draft(SmartSnapSourceType.BASKET_SCAN, basketItems)
        val savedBasket = confirm(repository(), basket, 45000) as ConfirmScanOutcome.Confirmed
        assertEquals(initial - 45000, balance(owner))
        val record = requireNotNull(repository().getDurableRecord("user_101", basket.draftUuid))
        val replay = real.confirmScanTransaction("Bearer ${owner.accessToken}", record.idempotencyKey, record.canonicalPayload)
        assertEquals(200, replay.code())
        assertEquals(savedBasket.transactionId, replay.body()?.transactionId)
        val basketDetail = detail(owner, savedBasket.transactionId)
        assertEquals(3, basketDetail.getJSONArray("items").length())
        assertTrue(basketDetail.getJSONArray("items").getJSONObject(1).isNull("unitPrice"))
        assertEquals(initial - 45000, balance(owner))
        assertEquals(1, memory.listEntries("user_101").sumOf { it.activeObservations.size })

        val receipt = draft(SmartSnapSourceType.RECEIPT_SCAN, receiptItems)
        val savedReceipt = confirm(repository(), receipt, 115000) as ConfirmScanOutcome.Confirmed
        assertEquals(120000, savedReceipt.response.calculatedItemsTotal?.toInt())
        assertEquals("CONFIRMED_TOTAL_DIFFERS", savedReceipt.response.itemTotalWarning)
        assertEquals(115000, detail(owner, savedReceipt.transactionId).getInt("amount"))
        assertEquals(initial - 160000, balance(owner))

        val beforeSend = api(client.newBuilder().addInterceptor { throw IOException("QA before dispatch") }.build())
        val recover = draft(SmartSnapSourceType.BASKET_SCAN, basketItems)
        val count = posts.get()
        assertTrue(confirm(repository(beforeSend), recover, 10000) is ConfirmScanOutcome.NetworkUncertain)
        assertEquals(count, posts.get())
        assertEquals(initial - 160000, balance(owner))
        val lost = api(client.newBuilder().addInterceptor { chain ->
            chain.proceed(chain.request()).use { response ->
                assertEquals(201, response.code)
                throw IOException("QA response lost after committed HTTP response")
            }
        }.build())
        val dropped = repository(lost).retryPendingAction(recover, inbox)
        assertTrue(dropped is ConfirmScanOutcome.NetworkUncertain)
        assertEquals(initial - 170000, balance(owner))
        val source = File(runDirectory, "awaiting-media.jpg")
        val media = draft(SmartSnapSourceType.BASKET_SCAN, basketItems, source.absolutePath)
        val pending = confirm(repository(), media, 10000) as ConfirmScanOutcome.MediaFinalizationPending
        val beforeMediaRetry = posts.get()
        source.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(repository().retryPendingAction(media, inbox) is ConfirmScanOutcome.Confirmed)
        assertEquals(beforeMediaRetry, posts.get())
        assertEquals(initial - 180000, balance(owner))
        assertEquals(4, memory.listEntries("user_101").sumOf { it.activeObservations.size })
        assertTrue(memory.listEntries("user_202").isEmpty())
        val evidence = JSONObject().put("schema", schema).put("basketId", savedBasket.transactionId)
            .put("receiptId", savedReceipt.transactionId).put("pendingDraft", recover.draftUuid)
            .put("mediaId", pending.transactionId).put("walletBefore", initial).put("walletAfter", balance(owner))
        File(runDirectory, "evidence.json").writeText(evidence.toString())
        android.util.Log.i("SS06QA", evidence.toString())
        Unit
    }

    @Test fun readAfterProcessRestart() {
        val schema = identity()
        val evidence = JSONObject(File(runDirectory, "evidence.json").readText())
        assertEquals(schema, evidence.getString("schema"))
        val owner = owner(101)
        val other = owner(202)
        val receiptId = evidence.getLong("receiptId")
        assertEquals(2, detail(owner, receiptId).getJSONArray("items").length())
        assertEquals(404, http("api/transactions/$receiptId", other.accessToken).first)
        assertEquals(evidence.getLong("walletAfter"), balance(owner))
        runBlocking {
            val inbox = SnapInboxStore(isolated)
            val uuid = evidence.getString("pendingDraft")
            val repository = SmartSnapConfirmRepository(isolated, api()) { owner }
            val pending = requireNotNull(repository.getDurableRecord("user_101", uuid))
            assertEquals(ConfirmationLifecycleState.OUTCOME_UNKNOWN, pending.state)
            val draft = requireNotNull(inbox.getDraft("user_101", uuid))
            val recovered = repository.retryPendingAction(draft, inbox) as ConfirmScanOutcome.Confirmed
            assertTrue(recovered.replayed)
            assertEquals(evidence.getLong("walletAfter"), balance(owner))
            val memory = ProductMemoryRepository(isolated)
            assertEquals(5, memory.listEntries("user_101").sumOf { it.activeObservations.size })
            assertTrue(memory.listEntries("user_202").isEmpty())
            evidence.put("recoveredId", recovered.transactionId).remove("pendingDraft")
            val blockedTemp = File(SmartSnapPrivacyStorage.rootDir(runDirectory), "product_memory_v1.tmp")
            assertTrue(blockedTemp.mkdir())
            val failedLearning = draft.copy(draftUuid = SnapDraftResult.newUuid(), originalImagePath = "",
                pendingIdempotencyKey = null, confirmedSnapId = null, confirmedTransactionId = null)
            val beforeWriteFailure = balance(owner)
            val committed = repository.confirmScanTransaction(failedLearning, "SS06 price write failure",
                10000.toBigDecimal(), date, 11, 1001, null, null, inbox) as ConfirmScanOutcome.Confirmed
            assertEquals(beforeWriteFailure - 10000, balance(owner))
            assertEquals(5, memory.listEntries("user_101").sumOf { it.activeObservations.size })
            evidence.put("priceWriteFailureId", committed.transactionId).put("walletAfterWriteFailure", balance(owner))
            File(runDirectory, "evidence.json").writeText(evidence.toString())
            android.util.Log.i("SS06QA", evidence.toString())
        }
        AuthSessionStore.save(owner.accessToken, "101", "QA A", "qa.finance101@example.com", 600)
        val selected = mutableLongStateOf(receiptId)
        compose.setContent {
            MoneyLensTheme { RemoteTransactionDetailScreen(selected.longValue, {}, {}, {}) }
        }
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("Danh sách sản phẩm").fetchSemanticsNodes().isNotEmpty()
        }
        File(target.getExternalFilesDir(null), "ss06-receipt-remote.png").outputStream().use {
            assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        compose.runOnIdle { selected.longValue = evidence.getLong("basketId") }
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("Trà QA 180ml").fetchSemanticsNodes().isNotEmpty()
        }
        File(target.getExternalFilesDir(null), "ss06-basket-remote.png").outputStream().use {
            assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
