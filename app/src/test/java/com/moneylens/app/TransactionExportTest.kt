package com.moneylens.app

import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.TransactionCsvSchema
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.csvNumericCell
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.data.transactionsCsv
import com.moneylens.app.data.writeTransactionsCsv
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.io.ByteArrayOutputStream

class TransactionExportTest {

    /** Strict RFC 4180 CSV parser (after stripping optional UTF-8 BOM) for column/row verification. */
    private fun parseCsv(csvWithOptionalBom: String): List<List<String>> {
        val raw = csvWithOptionalBom.removePrefix("\uFEFF")
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < raw.length && raw[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow.add(cell.toString())
                        cell.clear()
                    }
                    '\r' -> {
                        if (i + 1 < raw.length && raw[i + 1] == '\n') i++
                        currentRow.add(cell.toString())
                        cell.clear()
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    '\n' -> {
                        currentRow.add(cell.toString())
                        cell.clear()
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString())
            rows.add(currentRow.toList())
        }
        return rows
    }

    @Test
    fun emptyExportHasHeaderAndRealRowsAreEscaped() {
        assertTrue(transactionsCsv(emptyList()).contains("Số tiền VND"))
        val row = TransactionUi(
            1,
            "=SUM(1,2)",
            "Ăn uống",
            12000,
            TransactionTypeUi.EXPENSE,
            "06/11/2026",
            "12:00",
            "Ghi \"chú\"\nxuống dòng",
            "restaurant"
        )
        val csv = transactionsCsv(listOf(row))
        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("\"'=SUM(1,2)\""))
        assertTrue(csv.contains("\"Ghi \"\"chú\"\"\nxuống dòng\""))
        assertTrue(csv.contains("\"12000\""))
    }

    @Test
    fun `1_standardIncomeTransactionExport includesAllNineColumnsAndValues`() {
        val income = TransactionUi(
            id = 101L,
            title = "Lương tháng 11",
            category = "Thu nhập",
            amount = 25_000_000L,
            type = TransactionTypeUi.INCOME,
            dateLabel = "05/11/2026",
            time = "09:00",
            merchant = "Công ty ABC",
            iconKey = "payments",
            hasImage = false,
            note = "Lương + phụ cấp"
        )
        val parsed = parseCsv(transactionsCsv(listOf(income)))
        assertEquals(2, parsed.size)
        assertEquals(TransactionCsvSchema.HEADER, parsed[0])
        assertEquals(
            listOf("101", "Lương tháng 11", "INCOME", "Thu nhập", "25000000", "05/11/2026", "09:00", "Công ty ABC", "Lương + phụ cấp"),
            parsed[1]
        )
    }

    @Test
    fun `2_standardExpenseTransactionExport exportsCorrectFields`() {
        val expense = TransactionUi(
            id = 202L,
            title = "Cà phê sáng",
            category = "Ăn uống",
            amount = 45_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "12/11/2026",
            time = "08:15",
            merchant = "Highlands Coffee",
            iconKey = "restaurant",
            hasImage = true,
            note = "Ít đá"
        )
        val parsed = parseCsv(transactionsCsv(listOf(expense)))
        assertEquals(2, parsed.size)
        assertEquals(
            listOf("202", "Cà phê sáng", "EXPENSE", "Ăn uống", "45000", "12/11/2026", "08:15", "Highlands Coffee", "Ít đá"),
            parsed[1]
        )
    }

    @Test
    fun `3_multipleTransactionsPreserveStableOrderingDeduplicateByIdAndAreDeterministic`() {
        val tx1 = TransactionUi(10L, "Giao dịch 1", "Ăn uống", 30_000L, TransactionTypeUi.EXPENSE, "10/11/2026", "10:00", null, "restaurant")
        val tx2 = TransactionUi(20L, "Giao dịch 2", "Di chuyển", 50_000L, TransactionTypeUi.EXPENSE, "11/11/2026", "11:00", "Grab", "car")
        val tx3 = TransactionUi(30L, "Giao dịch 3", "Thu nhập", 1_000_000L, TransactionTypeUi.INCOME, "12/11/2026", "12:00", null, "payments")

        val first = transactionsCsv(listOf(tx1, tx2, tx1, tx3))
        val second = transactionsCsv(listOf(tx1, tx2, tx3))
        assertEquals(first, second)

        val parsed = parseCsv(first)
        assertEquals(4, parsed.size)
        assertEquals("10", parsed[1][0])
        assertEquals("20", parsed[2][0])
        assertEquals("30", parsed[3][0])
    }

    @Test
    fun `4_vietnameseCharactersAndUtf8BomPreservedAcrossBytesRoundTrip`() {
        val tx = TransactionUi(
            id = 404L,
            title = "Phở bò tái nạm gầu — Quận 1",
            category = "Ăn uống & Giải khát",
            amount = 85_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "15/11/2026",
            time = "12:30",
            merchant = "Quán Phở Hùng Nguyễn Trãi",
            iconKey = "restaurant",
            note = "Đồ ăn ngon, nước dùng đậm đà"
        )
        val out = ByteArrayOutputStream()
        writeTransactionsCsv(listOf(tx), out)
        val bytes = out.toByteArray()
        // UTF-8 BOM EF BB BF
        assertEquals(0xEF.toByte(), bytes[0])
        assertEquals(0xBB.toByte(), bytes[1])
        assertEquals(0xBF.toByte(), bytes[2])

        val decoded = bytes.toString(Charsets.UTF_8)
        val parsed = parseCsv(decoded)
        assertEquals("Phở bò tái nạm gầu — Quận 1", parsed[1][1])
        assertEquals("Ăn uống & Giải khát", parsed[1][3])
        assertEquals("Quán Phở Hùng Nguyễn Trãi", parsed[1][7])
        assertEquals("Đồ ăn ngon, nước dùng đậm đà", parsed[1][8])
    }

    @Test
    fun `5_6_commasQuotesAndMultilineNotesEscapedProperly`() {
        val tx = TransactionUi(
            id = 505L,
            title = "Mua \"Sách, Bút\" ở nhà sách",
            category = "Học tập, Công việc",
            amount = 199_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "16/11/2026",
            time = "14:00",
            merchant = "Fahasa \"Nguyễn Huệ\", Q1",
            iconKey = "school",
            note = "Dòng 1: Sách Kotlin\nDòng 2: Bút bi\r\nDòng 3: \"Ưu đãi 10%\""
        )
        val parsed = parseCsv(transactionsCsv(listOf(tx)))
        assertEquals(2, parsed.size)
        assertEquals(9, parsed[1].size)
        assertEquals("Mua \"Sách, Bút\" ở nhà sách", parsed[1][1])
        assertEquals("Học tập, Công việc", parsed[1][3])
        assertEquals("Fahasa \"Nguyễn Huệ\", Q1", parsed[1][7])
        assertEquals("Dòng 1: Sách Kotlin\nDòng 2: Bút bi\r\nDòng 3: \"Ưu đãi 10%\"", parsed[1][8])
    }

    @Test
    fun `7_formulaInjectionPrefixesAndConcealedWhitespaceNeutralizedWhileSignedNumbersIntact`() {
        val payloads = listOf(
            "=SUM(A1:A2)",
            "+CMD|' /C calc'!A0",
            "-2+3",
            "@SUM(1+1)*cmd",
            "\t=1+1",
            "\r=1+1",
            "   =HYPERLINK(\"http://evil\",\"click\")",
            "\n+1+1",
            "\u00A0@SUM(1,2)",
            "\u0000-1+1"
        )
        val rows = payloads.mapIndexed { idx, payload ->
            TransactionUi(
                id = 700L + idx,
                title = payload,
                category = payload,
                amount = 10_000L,
                type = TransactionTypeUi.EXPENSE,
                dateLabel = "17/11/2026",
                time = "09:00",
                merchant = payload,
                iconKey = "restaurant",
                note = payload
            )
        }
        val safeNormalRow = TransactionUi(
            id = 799L,
            title = "Cà phê - Highlands",
            category = "Ăn uống",
            amount = 50_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "17/11/2026",
            time = "09:30",
            merchant = "Highlands - Q1",
            iconKey = "restaurant",
            note = "Ghi chú - bình thường"
        )

        val parsed = parseCsv(transactionsCsv(rows + safeNormalRow))
        assertEquals(1 + rows.size + 1, parsed.size)
        payloads.forEachIndexed { idx, raw ->
            val r = parsed[1 + idx]
            assertEquals("'$raw", r[1])
            assertEquals("'$raw", r[3])
            assertEquals("'$raw", r[7])
            assertEquals("'$raw", r[8])
        }
        val normalParsed = parsed.last()
        assertEquals("Cà phê - Highlands", normalParsed[1])
        assertEquals("Highlands - Q1", normalParsed[7])
        assertEquals("Ghi chú - bình thường", normalParsed[8])

        // Signed numeric monetary values remain numeric literals (not apostrophe-prefixed)
        assertEquals("\"-12000\"", csvNumericCell(-12_000L))
        assertEquals("\"12000\"", csvNumericCell(12_000L))
    }

    @Test
    fun `8_merchantAndNoteRemainStrictlySeparate`() {
        val tx = TransactionUi(
            id = 808L,
            title = "Siêu thị",
            category = "Mua sắm",
            amount = 320_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "18/11/2026",
            time = "18:00",
            merchant = "WinMart Nguyễn Văn Cừ",
            iconKey = "shopping_cart",
            hasImage = true,
            note = "Mua sữa và trái cây"
        )
        val txMerchantOnly = tx.copy(id = 809L, note = null)
        val txNoteOnly = tx.copy(id = 810L, merchant = null)

        val parsed = parseCsv(transactionsCsv(listOf(tx, txMerchantOnly, txNoteOnly)))
        assertEquals("WinMart Nguyễn Văn Cừ", parsed[1][7])
        assertEquals("Mua sữa và trái cây", parsed[1][8])
        assertEquals("WinMart Nguyễn Văn Cừ", parsed[2][7])
        assertEquals("", parsed[2][8])
        assertEquals("", parsed[3][7])
        assertEquals("Mua sữa và trái cây", parsed[3][8])
    }

    @Test
    fun `9_10_11_emptyListLargeAmountsAndConsistentColumnCountAcrossAllRows`() {
        val emptyParsed = parseCsv(transactionsCsv(emptyList()))
        assertEquals(1, emptyParsed.size)
        assertEquals(9, emptyParsed[0].size)
        assertEquals(TransactionCsvSchema.HEADER, emptyParsed[0])

        val large1 = TransactionUi(901L, "Mua nhà", "Khác", 999_999_999_999_999L, TransactionTypeUi.EXPENSE, "19/11/2026", "10:00", "Chủ đầu tư, Q2", "home", note = "Đặt cọc\nĐợt 1")
        val large2 = TransactionUi(902L, "Max Long", "Thu nhập", Long.MAX_VALUE, TransactionTypeUi.INCOME, "19/11/2026", "11:00", null, "payments", note = null)
        val parsed = parseCsv(transactionsCsv(listOf(large1, large2)))
        assertEquals(3, parsed.size)
        parsed.forEach { row -> assertEquals(9, row.size) }
        assertEquals("999999999999999", parsed[1][4])
        assertEquals(Long.MAX_VALUE.toString(), parsed[2][4])
    }

    @Test
    fun `12_13_exportDoesNotMutateLocalStoreDoesNotContactBackendAndHasNoDuplicateProfileExporter`() {
        val (_, store, _) = setupTestLocalStores()
        val beforeTransactions = store.transactions.toList()
        var remoteCalls = 0
        val spyApi = object : TransactionApi {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
                remoteCalls++; error("Must not call backend")
            }
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> {
                remoteCalls++; error("Must not call backend")
            }
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
                remoteCalls++; error("Must not call backend")
            }
            override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> {
                remoteCalls++; error("Must not call backend")
            }
            override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> {
                remoteCalls++; error("Must not call backend")
            }
        }
        val remoteRepo = RemoteTransactionRepository(spyApi) {
            AuthSessionSnapshot("test-token", "7", Long.MAX_VALUE)
        }

        val csv = transactionsCsv(store.transactions)
        assertTrue(csv.isNotBlank())
        assertEquals(beforeTransactions, store.transactions)
        assertEquals(0, store.saveCallCount)
        assertEquals(0, store.insertCallCount)
        assertEquals(0, store.deleteCallCount)
        assertEquals(0, remoteCalls)
        assertEquals(RemoteTransactionState.Idle, remoteRepo.state)

        // Verify TransactionExportKt has no dependency on RemoteTransactionRepository/TransactionApi/ApiClient
        val exportClass = Class.forName("com.moneylens.app.data.TransactionExportKt")
        val remoteTypes = setOf(
            RemoteTransactionRepository::class.java,
            TransactionApi::class.java,
            ApiClient::class.java
        )
        exportClass.declaredMethods.forEach { method ->
            assertFalse(
                "Export method ${method.name} must not depend on remote types",
                method.parameterTypes.any { it in remoteTypes }
            )
        }

        // Verify ProfileScreenKt no longer shadows transactionsCsv
        val profileClass = Class.forName("com.moneylens.app.ui.screens.profile.ProfileScreenKt")
        assertFalse(
            "ProfileScreenKt must not define a duplicate transactionsCsv helper",
            profileClass.declaredMethods.any { it.name == "transactionsCsv" }
        )

        // Ensure deterministic bytes match direct OutputStream export
        val stream = ByteArrayOutputStream()
        writeTransactionsCsv(store.transactions, stream)
        assertArrayEquals(csv.toByteArray(Charsets.UTF_8), stream.toByteArray())
    }
}
