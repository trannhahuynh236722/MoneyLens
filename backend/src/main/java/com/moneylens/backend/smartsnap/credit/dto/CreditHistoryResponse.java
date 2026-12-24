package com.moneylens.backend.smartsnap.credit.dto;

import java.util.List;

public record CreditHistoryResponse(
        List<CreditLedgerEntryResponse> items,
        int limit,
        boolean hasMore
) {}
