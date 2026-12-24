package com.moneylens.backend.wallet.transfer;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Canonical length-prefixed v1 SHA-256 fingerprint for wallet transfer idempotency. */
final class WalletTransferFingerprint {

    private WalletTransferFingerprint() {}

    static byte[] v1(long userId, long fromWalletId, long toWalletId, long amount, String normalizedNote) {
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            out.write("MoneyLens/POST/api/v1/finance/wallet-transfers".getBytes(StandardCharsets.US_ASCII));
            out.writeByte(0);
            out.writeShort(1);
            String[] fields = {
                    Long.toString(userId),
                    Long.toString(fromWalletId),
                    Long.toString(toWalletId),
                    Long.toString(amount),
                    normalizedNote
            };
            for (String field : fields) {
                if (field == null) {
                    out.writeInt(-1);
                } else {
                    byte[] value = field.getBytes(StandardCharsets.UTF_8);
                    out.writeInt(value.length);
                    out.write(value);
                }
            }
            return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray());
        } catch (IOException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Transfer fingerprint unavailable");
        }
    }
}
