package com.moneylens.backend.wallet.balance.dto;

public record WalletBalanceResponse(
        long walletId,
        String name,
        String kind,
        long openingBalance,
        Long totalAssignedIncome,
        Long totalAssignedExpense,
        Long totalIncomingTransfers,
        Long totalOutgoingTransfers,
        Long currentBalance,
        long assignedTransactionCount,
        boolean defaultWallet,
        boolean active,
        boolean archived,
        WalletBalanceCalculationStatus calculationStatus,
        String calculationMessage
) {}
