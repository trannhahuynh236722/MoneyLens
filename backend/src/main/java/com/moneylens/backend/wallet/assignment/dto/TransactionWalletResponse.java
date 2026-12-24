package com.moneylens.backend.wallet.assignment.dto;

import java.time.Instant;

public record TransactionWalletResponse(
        long transactionId,
        boolean assigned,
        Long walletId,
        String walletName,
        String walletKind,
        Boolean walletActive,
        Boolean walletArchived,
        Instant assignedAt,
        Instant updatedAt
) {}
