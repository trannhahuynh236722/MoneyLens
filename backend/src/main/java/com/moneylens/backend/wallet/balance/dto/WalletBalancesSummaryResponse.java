package com.moneylens.backend.wallet.balance.dto;

import java.util.List;

public record WalletBalancesSummaryResponse(
        boolean includeArchived,
        int walletCount,
        int unavailableWalletCount,
        Long totalOpeningBalance,
        Long totalAssignedIncome,
        Long totalAssignedExpense,
        Long totalCurrentBalance,
        WalletBalanceCalculationStatus calculationStatus,
        String calculationMessage,
        List<WalletBalanceResponse> wallets
) {}
