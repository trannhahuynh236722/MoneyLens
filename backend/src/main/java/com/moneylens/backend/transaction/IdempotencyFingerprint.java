package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.CreateTransactionRequest;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;

/** Frozen v1 wire format. Never hash raw JSON or token claims other than subject. */
final class IdempotencyFingerprint {
    private IdempotencyFingerprint() {}
    static byte[] v1(long user, CreateTransactionRequest r) {
        TransactionService.validateCreate(r);
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            out.write("MoneyLens/POST/api/transactions".getBytes(StandardCharsets.US_ASCII));
            out.writeByte(0);
            out.writeShort(1);
            String[] fields = { Long.toString(user), r.transactionType(), r.title().strip(),
                    r.amount().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
                    r.transactionDate().format(DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss")),
                    r.categoryId() == null ? null : r.categoryId().toString(), r.note(), "MANUAL" };
            for (String field : fields) writeField(out, field);
            var items = TransactionService.normalizeItems(r);
            if (!items.isEmpty()) {
                writeField(out, "transaction-items");
                out.writeInt(items.size());
                for (var item : items) {
                    writeField(out, item.itemName());
                    writeField(out, item.unit());
                    writeField(out, decimal(item.quantity()));
                    writeField(out, decimal(item.unitPrice()));
                    writeField(out, decimal(item.lineTotal()));
                    writeField(out, decimal(item.discountAmount()));
                }
            }
            return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray());
        } catch (IOException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Fingerprint unavailable");
        }
    }

    private static String decimal(java.math.BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }

    private static void writeField(DataOutputStream out, String field) throws IOException {
        if (field == null) {
            out.writeInt(-1);
        } else {
            byte[] value = field.getBytes(StandardCharsets.UTF_8);
            out.writeInt(value.length);
            out.write(value);
        }
    }
}
