package com.moneylens.backend.wallet.balance;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.wallet.balance.WalletBalanceRepository.WalletBalanceAggregateRow;
import com.moneylens.backend.wallet.balance.dto.WalletBalanceCalculationStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WalletBalanceServiceTest {

    private final WalletBalanceRepository repository = mock(WalletBalanceRepository.class);
    private final WalletBalanceService service = new WalletBalanceService(repository, new AuthenticatedUserResolver());

    @Test
    void rejectsInvalidSubjectAndInvalidWalletIdBeforeRepository() {
        for (String badSubject : new String[] { null, "", "abc", "0", "-1", "9223372036854775808" }) {
            var ex1 = assertThrows(ResponseStatusException.class,
                    () -> service.getWalletBalancesForSubject(badSubject, true));
            assertEquals(HttpStatus.UNAUTHORIZED, ex1.getStatusCode());

            var ex2 = assertThrows(ResponseStatusException.class,
                    () -> service.getWalletBalanceForSubject(badSubject, 1L));
            assertEquals(HttpStatus.UNAUTHORIZED, ex2.getStatusCode());
        }
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.getWalletBalanceForSubject("101", 0L)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.getWalletBalanceForSubject("101", -5L)).getStatusCode());
        verifyNoInteractions(repository);
    }

    @Test
    void computesEmptyOpeningOnlyNegativeAndTransferAdjustedBalancesWithWholeVnd() {
        when(repository.findWalletBalanceByIdAndUserId(1L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(1L, "Empty", "CASH", 0L, false, true,
                        new BigDecimal("0.00"), new BigDecimal("0.00"), 0L, 0L,
                        BigDecimal.ZERO, BigDecimal.ZERO)));
        var empty = service.getWalletBalanceForSubject("101", 1L);
        assertEquals(0L, empty.openingBalance());
        assertEquals(0L, empty.totalAssignedIncome());
        assertEquals(0L, empty.totalAssignedExpense());
        assertEquals(0L, empty.totalIncomingTransfers());
        assertEquals(0L, empty.totalOutgoingTransfers());
        assertEquals(0L, empty.currentBalance());
        assertEquals(WalletBalanceCalculationStatus.AVAILABLE, empty.calculationStatus());
        assertNull(empty.calculationMessage());

        when(repository.findWalletBalanceByIdAndUserId(2L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(2L, "Debt", "BANK", 10000L, true, true,
                        new BigDecimal("25000.00"), new BigDecimal("80000.00"), 0L, 2L,
                        new BigDecimal("15000"), new BigDecimal("5000"))));
        var adjusted = service.getWalletBalanceForSubject("101", 2L);
        assertEquals(10000L, adjusted.openingBalance());
        assertEquals(25000L, adjusted.totalAssignedIncome());
        assertEquals(80000L, adjusted.totalAssignedExpense());
        assertEquals(15000L, adjusted.totalIncomingTransfers());
        assertEquals(5000L, adjusted.totalOutgoingTransfers());
        assertEquals(-35000L, adjusted.currentBalance());
        assertEquals(WalletBalanceCalculationStatus.AVAILABLE, adjusted.calculationStatus());
    }

    @Test
    void rejectsFractionalVndEvenWhenAggregateSumHasZeroCents() {
        when(repository.findWalletBalanceByIdAndUserId(3L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(3L, "Fractional", "CASH", 50000L, false, true,
                        new BigDecimal("100.50"), new BigDecimal("0.00"), 1L, 1L,
                        new BigDecimal("10000"), BigDecimal.ZERO)));

        var fractional = service.getWalletBalanceForSubject("101", 3L);
        assertEquals(50000L, fractional.openingBalance());
        assertNull(fractional.totalAssignedIncome());
        assertNull(fractional.totalAssignedExpense());
        assertNull(fractional.totalIncomingTransfers());
        assertNull(fractional.totalOutgoingTransfers());
        assertNull(fractional.currentBalance());
        assertEquals(WalletBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, fractional.calculationStatus());
        assertNotNull(fractional.calculationMessage());

        // Two 0.50 rows sum to 201.00, but fractionalTransactionCount = 2 MUST still fail calculation safely
        when(repository.findWalletBalanceByIdAndUserId(4L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(4L, "TwoHalves", "CASH", 50000L, false, true,
                        new BigDecimal("201.00"), new BigDecimal("0.00"), 2L, 2L,
                        BigDecimal.ZERO, BigDecimal.ZERO)));
        var twoHalves = service.getWalletBalanceForSubject("101", 4L);
        assertNull(twoHalves.currentBalance());
        assertEquals(WalletBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, twoHalves.calculationStatus());
    }

    @Test
    void enforcesExact64BitLongBoundariesAndDetectsSingleAndAggregateOverflow() {
        when(repository.findWalletBalanceByIdAndUserId(10L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(10L, "MaxLong", "BANK", 0L, false, true,
                        BigDecimal.valueOf(Long.MAX_VALUE), BigDecimal.ZERO, 0L, 1L,
                        BigDecimal.ZERO, BigDecimal.ZERO)));
        var maxOk = service.getWalletBalanceForSubject("101", 10L);
        assertEquals(Long.MAX_VALUE, maxOk.currentBalance());
        assertEquals(WalletBalanceCalculationStatus.AVAILABLE, maxOk.calculationStatus());

        when(repository.findWalletBalanceByIdAndUserId(11L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(11L, "MinLong", "BANK", 0L, false, true,
                        BigDecimal.ZERO, new BigDecimal("9223372036854775808.00"), 0L, 1L,
                        BigDecimal.ZERO, BigDecimal.ZERO)));
        var minOverflowExpense = service.getWalletBalanceForSubject("101", 11L);
        assertNull(minOverflowExpense.currentBalance());
        assertEquals(WalletBalanceCalculationStatus.UNAVAILABLE_OVERFLOW, minOverflowExpense.calculationStatus());

        when(repository.findWalletBalanceByIdAndUserId(12L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(12L, "PlusOne", "BANK", 1L, false, true,
                        BigDecimal.valueOf(Long.MAX_VALUE), BigDecimal.ZERO, 0L, 1L,
                        BigDecimal.ZERO, BigDecimal.ZERO)));
        var plusOne = service.getWalletBalanceForSubject("101", 12L);
        assertNull(plusOne.totalAssignedIncome());
        assertNull(plusOne.totalAssignedExpense());
        assertNull(plusOne.totalIncomingTransfers());
        assertNull(plusOne.totalOutgoingTransfers());
        assertNull(plusOne.currentBalance());
        assertEquals(WalletBalanceCalculationStatus.UNAVAILABLE_OVERFLOW, plusOne.calculationStatus());

        // Transfer-induced overflow: openingBalance(Long.MAX_VALUE - 5) + incomingTransfers(10) -> overflow!
        when(repository.findWalletBalanceByIdAndUserId(13L, 101L)).thenReturn(Optional.of(
                new WalletBalanceAggregateRow(13L, "TransferOverflow", "BANK", Long.MAX_VALUE - 5L, false, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L,
                        new BigDecimal("10"), BigDecimal.ZERO)));
        var transferOverflow = service.getWalletBalanceForSubject("101", 13L);
        assertNull(transferOverflow.currentBalance());
        assertEquals(WalletBalanceCalculationStatus.UNAVAILABLE_OVERFLOW, transferOverflow.calculationStatus());

        when(repository.findWalletBalancesByUserId(101L, true)).thenReturn(List.of(
                new WalletBalanceAggregateRow(20L, "Half1", "BANK", 5_000_000_000_000_000_000L, true, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO),
                new WalletBalanceAggregateRow(21L, "Half2", "CASH", 5_000_000_000_000_000_000L, false, true,
                        BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO)
        ));
        var aggOverflow = service.getWalletBalancesForSubject("101", true);
        assertEquals(2, aggOverflow.walletCount());
        assertEquals(0, aggOverflow.unavailableWalletCount());
        assertEquals(WalletBalanceCalculationStatus.AVAILABLE, aggOverflow.wallets().get(0).calculationStatus());
        assertEquals(WalletBalanceCalculationStatus.AVAILABLE, aggOverflow.wallets().get(1).calculationStatus());
        assertNull(aggOverflow.totalOpeningBalance());
        assertNull(aggOverflow.totalCurrentBalance());
        assertEquals(WalletBalanceCalculationStatus.UNAVAILABLE_OVERFLOW, aggOverflow.calculationStatus());
    }

    @Test
    void aggregateSummaryHandlesEmptyListAndMixedHealthyPlusFractionalWallets() {
        when(repository.findWalletBalancesByUserId(101L, true)).thenReturn(List.of());
        var emptySummary = service.getWalletBalancesForSubject("101", true);
        assertEquals(0, emptySummary.walletCount());
        assertEquals(0, emptySummary.unavailableWalletCount());
        assertEquals(0L, emptySummary.totalOpeningBalance());
        assertEquals(0L, emptySummary.totalAssignedIncome());
        assertEquals(0L, emptySummary.totalAssignedExpense());
        assertEquals(0L, emptySummary.totalCurrentBalance());
        assertEquals(WalletBalanceCalculationStatus.AVAILABLE, emptySummary.calculationStatus());
        assertTrue(emptySummary.wallets().isEmpty());

        when(repository.findWalletBalancesByUserId(101L, true)).thenReturn(List.of(
                new WalletBalanceAggregateRow(1L, "Healthy", "CASH", 100000L, true, true,
                        new BigDecimal("50000.00"), new BigDecimal("20000.00"), 0L, 2L,
                        new BigDecimal("10000"), new BigDecimal("5000")),
                new WalletBalanceAggregateRow(2L, "Broken", "BANK", 200000L, false, false,
                        new BigDecimal("100.50"), new BigDecimal("0.00"), 1L, 1L,
                        BigDecimal.ZERO, BigDecimal.ZERO)
        ));
        var mixed = service.getWalletBalancesForSubject("101", true);
        assertEquals(2, mixed.walletCount());
        assertEquals(1, mixed.unavailableWalletCount());
        assertEquals(300000L, mixed.totalOpeningBalance());
        assertNull(mixed.totalAssignedIncome());
        assertNull(mixed.totalAssignedExpense());
        assertNull(mixed.totalCurrentBalance());
        assertEquals(WalletBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, mixed.calculationStatus());
        assertEquals(135000L, mixed.wallets().get(0).currentBalance());
        assertEquals(WalletBalanceCalculationStatus.AVAILABLE, mixed.wallets().get(0).calculationStatus());
        assertNull(mixed.wallets().get(1).currentBalance());
        assertTrue(mixed.wallets().get(1).archived());
        assertEquals(WalletBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, mixed.wallets().get(1).calculationStatus());
    }
}
