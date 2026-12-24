package com.moneylens.app

import android.content.Context
import android.os.Bundle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response

/** Read-only QA. Never clears app data or writes fixture preferences.
 * Run the live test explicitly, then log in manually through the existing app UI.
 * Never pass credentials or JWT as instrumentation arguments.
 */
@RunWith(AndroidJUnit4::class)
class RemoteTransactionsReadOnlyTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun localSnapshot(): List<Map<String, *>> {
        val context = instrumentation.targetContext
        return listOf("transactions", "moneylens_finance").map {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).all.toMap()
        }
    }

    @Test fun emptyResponsePreservesExistingPreferences() = runBlocking {
        val before = localSnapshot()
        val testSession = AuthSessionSnapshot("test-only", "7", Long.MAX_VALUE)
        val api = object : TransactionApi {
            override suspend fun getTransactions(authorization: String) =
                Response.success<List<TransactionDto>>(emptyList())
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> =
                throw UnsupportedOperationException()
            override suspend fun createTransaction(authorization: String, request: com.moneylens.app.data.remote.transaction.CreateTransactionDto): Response<TransactionDto> =
                throw UnsupportedOperationException()
            override suspend fun updateTransaction(authorization: String, id: Long, request: com.moneylens.app.data.remote.transaction.UpdateTransactionDto): Response<TransactionDto> =
                throw UnsupportedOperationException()
            override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> =
                throw UnsupportedOperationException()
        }
        val result = RemoteTransactionRepository(api) { testSession }.load()
        assertEquals(RemoteTransactionState.Success(emptyList()), result)
        assertTrue("Local preferences must be unchanged", before == localSnapshot())
    }

    @Test fun liveGetWithManualLoginPreservesExistingPreferences() = runBlocking {
        assumeTrue("Opt in with liveTransactions=true; manual login required",
            InstrumentationRegistry.getArguments().getString("liveTransactions") == "true")
        val before = localSnapshot()
        ActivityScenario.launch(MainActivity::class.java).use {
            // Instrumentation may start a new process, so do not assume the old RAM token survived.
            withTimeout(180_000) {
                while (AuthSessionStore.snapshotOrNull() == null) delay(500)
            }
            try {
                val result = RemoteTransactionRepository().load()
                assertTrue("GET must succeed; failure category: " + result.javaClass.simpleName,
                    result is RemoteTransactionState.Success)
                val count = (result as RemoteTransactionState.Success).items.size
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("stream", "GET /api/transactions: HTTP 200; count=$count; no local writes\n")
                })
            } finally {
                assertTrue("Local preferences must be unchanged", before == localSnapshot())
            }
        }
    }
}
