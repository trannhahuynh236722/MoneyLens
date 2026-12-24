package com.moneylens.backend.smartsnap.scan;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SmartSnapScanTransactionFingerprintTest {

    private static final String CLIENT_UUID = "11111111-1111-4111-8111-111111111111";
    private static final LocalDateTime TX_DATE = LocalDateTime.of(2026, 4, 15, 14, 30, 0);

    @Test
    void lengthPrefixedEncodingPreventsDelimiterCollisionAcrossStringFields() {
        String fp1 = SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, null, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Cafe|Highlands", new BigDecimal("55000.00"), TX_DATE, 11L, 1L,
                "Store", "Note"
        );
        String fp2 = SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, null, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Cafe", new BigDecimal("55000.00"), TX_DATE, 11L, 1L,
                "Highlands|Store", "Note"
        );
        String fp3 = SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, null, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Cafe", new BigDecimal("55000.00"), TX_DATE, 11L, 1L,
                null, "Note"
        );
        String fp4 = SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, null, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Cafe", new BigDecimal("55000.00"), TX_DATE, 11L, 1L,
                "", "Note"
        );

        assertEquals(64, fp1.length());
        assertTrue(fp1.matches("^[0-9a-f]{64}$"));
        assertNotEquals(fp1, fp2);
        assertNotEquals(fp3, fp4);
    }

    @Test
    void normalizesAmountScaleEquivalently() {
        String fpWhole = SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, null, SmartSnapScanSourceType.PRODUCT_SCAN,
                "Milk", new BigDecimal("50000"), TX_DATE, 11L, null,
                "WinMart", null
        );
        String fpTwoDecimals = SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, null, SmartSnapScanSourceType.PRODUCT_SCAN,
                "Milk", new BigDecimal("50000.00"), TX_DATE, 11L, null,
                "WinMart", null
        );
        assertEquals(fpWhole, fpTwoDecimals);
    }

    @Test
    void detectsChangesInAnyFinancialOrIdentityField() {
        String base = SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, 500L, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Coffee", new BigDecimal("45000.00"), TX_DATE, 11L, 1L,
                "Highlands", "Morning"
        );

        // Different userId
        assertNotEquals(base, SmartSnapScanTransactionFingerprint.compute(
                202L, CLIENT_UUID, 500L, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Coffee", new BigDecimal("45000.00"), TX_DATE, 11L, 1L,
                "Highlands", "Morning"
        ));
        // Different clientUuid
        assertNotEquals(base, SmartSnapScanTransactionFingerprint.compute(
                101L, "22222222-2222-4222-8222-222222222222", 500L, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Coffee", new BigDecimal("45000.00"), TX_DATE, 11L, 1L,
                "Highlands", "Morning"
        ));
        // Different snapId
        assertNotEquals(base, SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, null, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Coffee", new BigDecimal("45000.00"), TX_DATE, 11L, 1L,
                "Highlands", "Morning"
        ));
        // Different sourceType
        assertNotEquals(base, SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, 500L, SmartSnapScanSourceType.PRODUCT_SCAN,
                "Coffee", new BigDecimal("45000.00"), TX_DATE, 11L, 1L,
                "Highlands", "Morning"
        ));
        // Different amount
        assertNotEquals(base, SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, 500L, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Coffee", new BigDecimal("45000.01"), TX_DATE, 11L, 1L,
                "Highlands", "Morning"
        ));
        // Different date
        assertNotEquals(base, SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, 500L, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Coffee", new BigDecimal("45000.00"), TX_DATE.plusSeconds(1), 11L, 1L,
                "Highlands", "Morning"
        ));
        // Different category
        assertNotEquals(base, SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, 500L, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Coffee", new BigDecimal("45000.00"), TX_DATE, 10L, 1L,
                "Highlands", "Morning"
        ));
        // Different wallet
        assertNotEquals(base, SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, 500L, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Coffee", new BigDecimal("45000.00"), TX_DATE, 11L, 2L,
                "Highlands", "Morning"
        ));
        // Wallet null vs set
        assertNotEquals(base, SmartSnapScanTransactionFingerprint.compute(
                101L, CLIENT_UUID, 500L, SmartSnapScanSourceType.RECEIPT_SCAN,
                "Coffee", new BigDecimal("45000.00"), TX_DATE, 11L, null,
                "Highlands", "Morning"
        ));
    }
}
