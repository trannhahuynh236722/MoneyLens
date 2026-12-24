package com.moneylens.backend.smartsnap.scan;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import com.moneylens.backend.transaction.dto.TransactionItemResponse;
import com.moneylens.backend.transaction.dto.ReceiptBreakdown;

/**
 * Unambiguous canonical length-prefixed SHA-256 fingerprint for SS-02P scan confirmation requests.
 * Prevents delimiter-injection collisions across title, merchantName, and note.
 */
public final class SmartSnapScanTransactionFingerprint {

    private static final byte[] VERSION_PREFIX = "smart-snap-confirm-tx-v1".getBytes(StandardCharsets.UTF_8);
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");

    private SmartSnapScanTransactionFingerprint() {}

    public static String compute(
            long userId,
            String clientUuid,
            Long snapId,
            SmartSnapScanSourceType sourceType,
            String normalizedTitle,
            BigDecimal normalizedAmount,
            LocalDateTime transactionDate,
            long categoryId,
            Long walletId,
            String normalizedMerchantName,
            String normalizedNote
    ) {
        if (userId <= 0) {
            throw new IllegalArgumentException("userId must be positive");
        }
        if (clientUuid == null || sourceType == null || normalizedTitle == null
                || normalizedAmount == null || transactionDate == null || categoryId <= 0) {
            throw new IllegalArgumentException("Required fingerprint fields must not be null");
        }

        MessageDigest digest = sha256();
        updateField(digest, VERSION_PREFIX);
        updateField(digest, Long.toString(userId).getBytes(StandardCharsets.UTF_8));
        updateField(digest, clientUuid.getBytes(StandardCharsets.US_ASCII));
        updateOptionalField(digest, snapId == null ? null : Long.toString(snapId));
        updateField(digest, sourceType.name().getBytes(StandardCharsets.US_ASCII));
        updateField(digest, "EXPENSE".getBytes(StandardCharsets.US_ASCII));
        updateField(digest, normalizedTitle.getBytes(StandardCharsets.UTF_8));
        updateField(digest, normalizedAmount.setScale(2, RoundingMode.UNNECESSARY).toPlainString().getBytes(StandardCharsets.US_ASCII));
        updateField(digest, transactionDate.format(DATE_FORMAT).getBytes(StandardCharsets.US_ASCII));
        updateField(digest, Long.toString(categoryId).getBytes(StandardCharsets.US_ASCII));
        updateOptionalField(digest, walletId == null ? null : Long.toString(walletId));
        updateOptionalField(digest, normalizedMerchantName);
        updateOptionalField(digest, normalizedNote);
        return HexFormat.of().formatHex(digest.digest());
    }

    public static String withItems(String legacyFingerprint, List<TransactionItemResponse> items,
            ReceiptBreakdown breakdown) {
        if (items.isEmpty() && breakdown == null) return legacyFingerprint;
        MessageDigest digest = sha256();
        updateOptionalField(digest, "smart-snap-confirm-tx-v2");
        updateOptionalField(digest, legacyFingerprint);
        updateOptionalField(digest, Integer.toString(items.size()));
        for (var item : items) {
            updateOptionalField(digest, item.itemName());
            updateOptionalField(digest, item.unit());
            updateOptionalField(digest, decimal(item.quantity()));
            updateOptionalField(digest, decimal(item.unitPrice()));
            updateOptionalField(digest, decimal(item.lineTotal()));
            updateOptionalField(digest, decimal(item.discountAmount()));
        }
        updateOptionalField(digest, breakdown == null ? null : breakdown.vatMode().name());
        if (breakdown != null) {
            updateOptionalField(digest, decimal(breakdown.subtotalAmount()));
            updateOptionalField(digest, decimal(breakdown.discountAmount()));
            updateOptionalField(digest, decimal(breakdown.taxAmount()));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String decimal(BigDecimal amount) {
        return amount == null ? null : amount.toPlainString();
    }

    private static void updateOptionalField(MessageDigest digest, String value) {
        if (value == null) {
            digest.update((byte) 0);
        } else {
            digest.update((byte) 1);
            updateField(digest, value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void updateField(MessageDigest digest, byte[] bytes) {
        digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
