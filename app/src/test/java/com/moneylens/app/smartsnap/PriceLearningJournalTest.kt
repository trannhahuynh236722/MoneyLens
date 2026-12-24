package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigDecimal

class PriceLearningJournalTest {
    @get:Rule val temp = TemporaryFolder()
    private val amount = BigDecimal("18000")
    private val name = "Sữa tươi Vinamilk 180ml"
    private val item = TransactionItemUi(name, quantity = BigDecimal.ONE, unitPrice = amount, lineTotal = amount)

    private fun pending(account: String = "user_42") = PendingPriceLearning(
        account, "attempt", null, null, "2026-12-08", null,
        listOf(ReviewedPrice(0, name, amount, PriceObservationSource.RECEIPT_OBSERVED,
            ReceiptFieldProvenance.OBSERVED, BigDecimal.ONE, amount))
    )

    @Test
    fun postCommitWriteFailureSurvivesRestartAndReplayIsAccountScoped() = runBlocking {
        val journalDir = temp.newFolder()
        val memoryDir = temp.newFolder()
        val memory = ProductMemoryRepository(memoryDir)
        val brokenTempFile = File(memoryDir, "product_memory_v1.tmp").apply { mkdir() }
        val journal = PriceLearningJournal(journalDir, memory)
        assertTrue(journal.prepare(pending()))
        journal.confirm("user_42", "attempt", 7, listOf(item), "Receipt", amount) { true }
        assertTrue(memory.listEntries("user_42").isEmpty())
        val recordFile = journalDir.walk().single { it.extension == "json" }
        assertEquals("PRICE_WRITE_FAILED",
            Gson().fromJson(recordFile.readText(), PendingPriceLearning::class.java).lastError)

        assertTrue(brokenTempFile.delete())
        val reopened = PriceLearningJournal(journalDir, ProductMemoryRepository(memoryDir))
        reopened.replay("user_8", { true })
        reopened.replay("user_42", { false })
        assertTrue(memory.listEntries("user_42").isEmpty())
        repeat(3) { reopened.replay("user_42", { true }) }

        val observation = memory.listEntries("user_42").single().activeObservations.single()
        assertEquals(7L, observation.transactionId)
        assertEquals(0, observation.transactionItemId)
        assertEquals(amount, observation.unitPrice)
        assertTrue(memory.listEntries("user_8").isEmpty())
        assertEquals(PriceLearningState.COMPLETE,
            Gson().fromJson(recordFile.readText(), PendingPriceLearning::class.java).state)
    }

    @Test
    fun replayAfterDurableObservationRespectsEditsAndBothDeletionPaths() = runBlocking {
        val journalDir = temp.newFolder()
        val memoryDir = temp.newFolder()
        val memory = ProductMemoryRepository(memoryDir)
        val journal = PriceLearningJournal(journalDir, memory)
        assertTrue(journal.prepare(pending()))
        journal.confirm("user_42", "attempt", 7, listOf(item), "Receipt", amount) { true }
        val file = journalDir.walk().single { it.extension == "json" }
        val oldState = Gson().toJson(pending().copy(transactionId = 7, state = PriceLearningState.AWAITING_PRICE))
        val saved = memory.listEntries("user_42").single()
        val observation = saved.activeObservations.single()
        val corrected = BigDecimal("16000")
        assertTrue(memory.updateObservation("user_42", saved.memoryId, observation.observationId, corrected))
        file.writeText(oldState)
        PriceLearningJournal(journalDir, memory).replay("user_42", { true })
        assertEquals(corrected, memory.listEntries("user_42").single().activeObservations.single().unitPrice)
        assertTrue(memory.deleteObservation("user_42", saved.memoryId, observation.observationId))
        file.writeText(oldState)
        PriceLearningJournal(journalDir, memory).replay("user_42", { true })
        assertTrue(memory.listEntries("user_42").single().activeObservations.isEmpty())
        assertTrue(memory.deleteEntry("user_42", saved.memoryId))
        file.writeText(oldState)
        PriceLearningJournal(journalDir, memory).replay("user_42", { true })
        assertTrue(memory.listEntries("user_42").isEmpty())
    }

    @Test
    fun localRestartNeedsCommitProofAndRemoteUnknownStaysPending() = runBlocking {
        val journalDir = temp.newFolder()
        val memory = ProductMemoryRepository(temp.newFolder())
        val journal = PriceLearningJournal(journalDir, memory)
        assertTrue(journal.prepare(pending()))
        val local = pending("local").copy(transactionId = 9, localWalletId = "wallet")
        assertTrue(journal.prepare(local))
        val reopened = PriceLearningJournal(journalDir, memory)
        reopened.replay("local", { true })
        assertTrue(memory.listEntries("local").isEmpty())
        val proof = PriceLearningJournal.CommitEvidence(9, listOf(item), "Receipt", amount)
        reopened.replay("user_42", { true }) { proof }
        assertTrue(memory.listEntries("user_42").isEmpty())
        reopened.replay("local", { true }) { record ->
            assertEquals("wallet", record.localWalletId)
            proof
        }
        assertEquals(9L, memory.listEntries("local").single().activeObservations.single().transactionId)
    }

    @Test
    fun singleProductNeedsReviewedIdentityAndARealPriceSource() {
        val draft = SnapDraftResult("draft", "local", SmartSnapScanType.PRODUCT, SmartSnapSourceType.PRODUCT_SCAN,
            AnalysisSource.QUICK_SCAN, AnalysisStatus.SUCCESS, BuddyState.NEEDS_USER_REVIEW, "",
            suggestedAmount = amount.toLong(), amountSource = AmountSource.VISIBLE_PRICE,
            hybridState = HybridRecognitionState.AMBIGUOUS, transactionDateIso = "2026-12-08")
        assertTrue(draft.reviewedPrices(emptyList(), name, amount).isEmpty())
        val reviewed = draft.copy(userEditedFields = setOf(SmartSnapEditableField.TITLE))
        assertTrue(reviewed.copy(suggestedAmount = null).reviewedPrices(emptyList(), name, amount).isEmpty())
        assertTrue(reviewed.copy(amountSource = AmountSource.UNKNOWN).reviewedPrices(emptyList(), name, amount).isEmpty())
        assertEquals(PriceObservationSource.SHELF_LABEL_OBSERVED,
            reviewed.reviewedPrices(emptyList(), name, amount).single().source)
    }

    @Test
    fun missingSavedPriceAndCorruptOrUnavailableJournalFailClosed() = runBlocking {
        val journalDir = temp.newFolder()
        val memory = ProductMemoryRepository(temp.newFolder())
        val journal = PriceLearningJournal(journalDir, memory)
        val record = pending()
        assertTrue(journal.prepare(record))
        journal.confirm("user_42", "attempt", 7, listOf(item.copy(unitPrice = null)), "Receipt", amount) { true }
        assertTrue(memory.listEntries("user_42").isEmpty())
        val file = journalDir.walk().single { it.extension == "json" }
        assertEquals(PriceLearningState.UNRECOVERABLE,
            Gson().fromJson(file.readText(), PendingPriceLearning::class.java).state)
        file.writeText("{ truncated")
        journal.replay("user_42", { true })
        assertFalse(journal.prepare(record))
        assertEquals("{ truncated", file.readText())
        val blocked = temp.newFile()
        assertFalse(PriceLearningJournal(blocked, memory).prepare(record))
        assertTrue(memory.listEntries("user_42").isEmpty())
    }
}
