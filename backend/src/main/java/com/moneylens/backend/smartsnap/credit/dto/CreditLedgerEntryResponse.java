package com.moneylens.backend.smartsnap.credit.dto;

import java.time.Instant;

public record CreditLedgerEntryResponse(
        long ledgerId,
        String entryType,
        int delta,
        Long requestId,
        Long grantId,
        Instant createdAt
) {}
