package com.moneylens.backend.smartsnap.scan;

import com.moneylens.backend.smartsnap.scan.dto.ConfirmScanTransactionRequest;
import com.moneylens.backend.transaction.TransactionRepository;
import com.moneylens.backend.wallet.assignment.TransactionWalletService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class SmartSnapScanTransactionServiceUnitTest {

    private static final String IDEM_KEY = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String CLIENT_UUID = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final LocalDateTime TX_DATE = LocalDateTime.of(2026, 4, 15, 10, 0, 0);

    @Mock
    private SmartSnapScanTransactionRepository repository;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private TransactionWalletService transactionWalletService;

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
    }

    private SmartSnapScanTransactionService service(boolean enabled) {
        return new SmartSnapScanTransactionService(
                repository,
                transactionRepository,
                transactionWalletService,
                new SmartSnapScanTransactionProperties(enabled),
                objectMapper
        );
    }

    private static ConfirmScanTransactionRequest validRequest(String sourceType) {
        return new ConfirmScanTransactionRequest(
                CLIENT_UUID,
                null,
                sourceType,
                "Highlands Coffee",
                new BigDecimal("55000.00"),
                TX_DATE,
                11L,
                1L,
                "Highlands",
                "Receipt scan"
        );
    }

    @Test
    void rejectsWhenFeatureFlagDisabledWithoutTouchingRepositories() {
        var svc = service(false);
        var ex = assertThrows(SmartSnapScanTransactionException.class, () ->
                svc.confirmScanTransaction(101L, List.of(IDEM_KEY), validRequest("RECEIPT_SCAN")));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.status());
        assertEquals("SMART_SNAP_SCAN_TX_DISABLED", ex.errorCode());
        verifyNoInteractions(repository, transactionRepository, transactionWalletService);
    }

    @Test
    void rejectsManualSourceTypeAndUnknownSourceType() {
        var svc = service(true);
        var manualEx = assertThrows(SmartSnapScanTransactionException.class, () ->
                svc.confirmScanTransaction(101L, List.of(IDEM_KEY), validRequest("MANUAL")));
        assertEquals(HttpStatus.BAD_REQUEST, manualEx.status());
        assertEquals("INVALID_SOURCE_TYPE", manualEx.errorCode());

        var blankEx = assertThrows(SmartSnapScanTransactionException.class, () ->
                svc.confirmScanTransaction(101L, List.of(IDEM_KEY), validRequest(" ")));
        assertEquals(HttpStatus.BAD_REQUEST, blankEx.status());
        assertEquals("INVALID_SOURCE_TYPE", blankEx.errorCode());
        verifyNoInteractions(repository, transactionRepository, transactionWalletService);
    }

    @Test
    void rejectsInvalidIdempotencyKeyHeaders() {
        var svc = service(true);
        for (List<String> badHeaders : List.of(
                List.<String>of(),
                List.of("not-a-uuid"),
                List.of("AAAAAAAA-AAAA-4AAA-8AAA-AAAAAAAAAAAA"),
                List.of(IDEM_KEY, "cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        )) {
            var ex = assertThrows(SmartSnapScanTransactionException.class, () ->
                    svc.confirmScanTransaction(101L, badHeaders, validRequest("RECEIPT_SCAN")));
            assertEquals(HttpStatus.BAD_REQUEST, ex.status());
            assertEquals("INVALID_IDEMPOTENCY_KEY", ex.errorCode());
        }
        verifyNoInteractions(repository, transactionRepository, transactionWalletService);
    }

    @Test
    void rejectsInvalidClientUuidAndSnapId() {
        var svc = service(true);

        var badUuid = new ConfirmScanTransactionRequest(
                "not-a-uuid", null, "RECEIPT_SCAN", "Coffee", new BigDecimal("10000"),
                TX_DATE, 11L, null, null, null
        );
        var ex1 = assertThrows(SmartSnapScanTransactionException.class, () ->
                svc.confirmScanTransaction(101L, List.of(IDEM_KEY), badUuid));
        assertEquals("INVALID_CLIENT_UUID", ex1.errorCode());

        var badSnapId = new ConfirmScanTransactionRequest(
                CLIENT_UUID, 0L, "RECEIPT_SCAN", "Coffee", new BigDecimal("10000"),
                TX_DATE, 11L, null, null, null
        );
        var ex2 = assertThrows(SmartSnapScanTransactionException.class, () ->
                svc.confirmScanTransaction(101L, List.of(IDEM_KEY), badSnapId));
        assertEquals("INVALID_SNAP_ID", ex2.errorCode());
        verifyNoInteractions(repository, transactionRepository, transactionWalletService);
    }

    @Test
    void rejectsInvalidAmountsAndDates() {
        var svc = service(true);

        for (BigDecimal badAmount : List.of(
                BigDecimal.ZERO,
                new BigDecimal("-100.00"),
                new BigDecimal("100.123"),
                new BigDecimal("10000000000000.00")
        )) {
            var req = new ConfirmScanTransactionRequest(
                    CLIENT_UUID, null, "PRODUCT_SCAN", "Coffee", badAmount,
                    TX_DATE, 11L, null, null, null
            );
            var ex = assertThrows(SmartSnapScanTransactionException.class, () ->
                    svc.confirmScanTransaction(101L, List.of(IDEM_KEY), req));
            assertEquals("INVALID_AMOUNT", ex.errorCode());
        }

        var subSecondDate = new ConfirmScanTransactionRequest(
                CLIENT_UUID, null, "PRODUCT_SCAN", "Coffee", new BigDecimal("10000"),
                TX_DATE.withNano(500_000), 11L, null, null, null
        );
        var dateEx = assertThrows(SmartSnapScanTransactionException.class, () ->
                svc.confirmScanTransaction(101L, List.of(IDEM_KEY), subSecondDate));
        assertEquals("INVALID_TRANSACTION_DATE", dateEx.errorCode());
        verifyNoInteractions(repository, transactionRepository, transactionWalletService);
    }

    @Test
    void rejectsInvalidTitleCategoryWalletAndLengthLimits() {
        var svc = service(true);

        var blankTitle = new ConfirmScanTransactionRequest(
                CLIENT_UUID, null, "BARCODE_SCAN", "   ", new BigDecimal("10000"),
                TX_DATE, 11L, null, null, null
        );
        assertEquals("INVALID_TITLE", assertThrows(SmartSnapScanTransactionException.class, () ->
                svc.confirmScanTransaction(101L, List.of(IDEM_KEY), blankTitle)).errorCode());

        var missingCategory = new ConfirmScanTransactionRequest(
                CLIENT_UUID, null, "BARCODE_SCAN", "Milk", new BigDecimal("10000"),
                TX_DATE, null, null, null, null
        );
        assertEquals("INVALID_CATEGORY_ID", assertThrows(SmartSnapScanTransactionException.class, () ->
                svc.confirmScanTransaction(101L, List.of(IDEM_KEY), missingCategory)).errorCode());

        var badWallet = new ConfirmScanTransactionRequest(
                CLIENT_UUID, null, "BASKET_SCAN", "Groceries", new BigDecimal("10000"),
                TX_DATE, 11L, -5L, null, null
        );
        assertEquals("INVALID_WALLET_ID", assertThrows(SmartSnapScanTransactionException.class, () ->
                svc.confirmScanTransaction(101L, List.of(IDEM_KEY), badWallet)).errorCode());

        var tooLongMerchant = new ConfirmScanTransactionRequest(
                CLIENT_UUID, null, "BASKET_SCAN", "Groceries", new BigDecimal("10000"),
                TX_DATE, 11L, null, "M".repeat(181), null
        );
        assertEquals("INVALID_MERCHANT_NAME", assertThrows(SmartSnapScanTransactionException.class, () ->
                svc.confirmScanTransaction(101L, List.of(IDEM_KEY), tooLongMerchant)).errorCode());

        verifyNoInteractions(repository, transactionRepository, transactionWalletService);
    }

    @Test
    void supportsAllFourScanSourceTypesAndExactSnapScanTypeMapping() {
        assertEquals(SmartSnapScanSourceType.RECEIPT_SCAN,
                SmartSnapScanSourceType.fromWireValue("RECEIPT_SCAN").orElseThrow());
        assertEquals(SmartSnapScanSourceType.PRODUCT_SCAN,
                SmartSnapScanSourceType.fromWireValue("PRODUCT_SCAN").orElseThrow());
        assertEquals(SmartSnapScanSourceType.BARCODE_SCAN,
                SmartSnapScanSourceType.fromWireValue("BARCODE_SCAN").orElseThrow());
        assertEquals(SmartSnapScanSourceType.BASKET_SCAN,
                SmartSnapScanSourceType.fromWireValue("BASKET_SCAN").orElseThrow());
        assertTrue(SmartSnapScanSourceType.fromWireValue("MANUAL").isEmpty());
        assertTrue(SmartSnapScanSourceType.fromWireValue("receipt_scan").isEmpty());

        assertEquals("PRODUCT", SmartSnapScanSourceType.PRODUCT_SCAN.toSnapScanType());
        assertEquals("RECEIPT", SmartSnapScanSourceType.RECEIPT_SCAN.toSnapScanType());
        assertEquals("BASKET", SmartSnapScanSourceType.BASKET_SCAN.toSnapScanType());
        assertEquals("BARCODE", SmartSnapScanSourceType.BARCODE_SCAN.toSnapScanType());
    }
}
