package com.moneylens.backend.wallet.dto;

import java.time.Instant;

public record WalletResponse(
        long walletId,
        String clientUuid,
        String name,
        String kind,
        long openingBalance,
        String iconKey,
        boolean defaultWallet,
        boolean active,
        boolean archived,
        Instant createdAt,
        Instant updatedAt
) {}
