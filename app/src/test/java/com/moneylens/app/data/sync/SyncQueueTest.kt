package com.moneylens.app.data.sync

import com.moneylens.app.data.TransactionRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDateTime

private class InMemoryPendingSyncStorage : PendingSyncStorage {
    private var data: String = "[]"
    override fun readRaw(): String = data
    override fun writeRaw(raw: String) {
        data = raw
    }
}

class SyncQueueTest {

    @Test
    fun enqueueAndFilterByOwnerUserId_isolatesAccounts() {
        val store = PendingTransactionSyncStore(InMemoryPendingSyncStorage())
        val req1 = TransactionRequest(
            transactionType = "EXPENSE",
            title = "Cà phê sáng",
            amount = BigDecimal("35000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 4, 8, 30),
            categoryId = 2L,
            note = "Mua mang đi"
        )
        val req2 = TransactionRequest(
            transactionType = "INCOME",
            title = "Thưởng",
            amount = BigDecimal("500000.00"),
            transactionDate = LocalDateTime.of(2026, 12, 4, 10, 0),
            categoryId = null,
            note = null
        )

        val item1 = store.enqueue(ownerUserId = "user-1", request = req1, clientUuid = "uuid-1", nowMillis = 100L)
        store.enqueue(ownerUserId = "user-2", request = req2, clientUuid = "uuid-2", nowMillis = 200L)

        val user1Items = store.getForUser("user-1")
        assertEquals(1, user1Items.size)
        assertEquals("Cà phê sáng", user1Items[0].title)
        assertEquals(1, store.countForUser("user-1"))
        assertEquals(1, store.countForUser("user-2"))

        // Removing with wrong ownerUserId must not remove user-1's item
        assertFalse(store.removeByUuid("user-2", item1.clientUuid))
        assertEquals(1, store.countForUser("user-1"))

        assertTrue(store.removeByUuid("user-1", item1.clientUuid))
        assertEquals(0, store.countForUser("user-1"))
        assertEquals(1, store.countForUser("user-2"))
    }
}
