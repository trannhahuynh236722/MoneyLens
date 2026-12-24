package com.moneylens.backend.wallet.transfer.dto;

import java.time.Instant;

public record WalletTransferResponse(
        long transferId,
        long fromWalletId,
        long toWalletId,
        long amount,
        String clientUuid,
        String note,
        Instant createdAt
) {}
