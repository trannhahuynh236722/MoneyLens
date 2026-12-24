package com.moneylens.backend.smartsnap.scan;

import java.util.Optional;

/**
 * Approved scan transaction source types for Smart Snap confirmation.
 * MANUAL is explicitly excluded and must use POST /api/transactions instead.
 */
public enum SmartSnapScanSourceType {
    RECEIPT_SCAN("RECEIPT"),
    PRODUCT_SCAN("PRODUCT"),
    BARCODE_SCAN("BARCODE"),
    BASKET_SCAN("BASKET");

    private final String snapScanType;

    SmartSnapScanSourceType(String snapScanType) {
        this.snapScanType = snapScanType;
    }

    /** Exact mapping to production moneylens_db.snaps.scan_type ENUM('PRODUCT','RECEIPT','BASKET','BARCODE'). */
    public String toSnapScanType() {
        return snapScanType;
    }

    public static Optional<SmartSnapScanSourceType> fromWireValue(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        return switch (raw.trim()) {
            case "RECEIPT_SCAN" -> Optional.of(RECEIPT_SCAN);
            case "PRODUCT_SCAN" -> Optional.of(PRODUCT_SCAN);
            case "BARCODE_SCAN" -> Optional.of(BARCODE_SCAN);
            case "BASKET_SCAN" -> Optional.of(BASKET_SCAN);
            default -> Optional.empty();
        };
    }
}
