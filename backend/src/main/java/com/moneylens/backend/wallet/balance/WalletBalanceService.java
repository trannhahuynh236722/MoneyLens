package com.moneylens.backend.wallet.balance;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.wallet.balance.WalletBalanceRepository.WalletBalanceAggregateRow;
import com.moneylens.backend.wallet.balance.dto.WalletBalanceCalculationStatus;
import com.moneylens.backend.wallet.balance.dto.WalletBalanceResponse;
import com.moneylens.backend.wallet.balance.dto.WalletBalancesSummaryResponse;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WalletBalanceService {

    private static final BigDecimal LONG_MIN_DECIMAL = BigDecimal.valueOf(Long.MIN_VALUE);
    private static final BigDecimal LONG_MAX_DECIMAL = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final String FRACTIONAL_MESSAGE =
            "Assigned transactions contain fractional VND amounts that cannot be represented as exact integer VND";
    private static final String OVERFLOW_MESSAGE =
            "Calculated wallet balance exceeds supported 64-bit integer VND range";
    private static final String AGGREGATE_OVERFLOW_MESSAGE =
            "Aggregate wallet balance exceeds supported 64-bit integer VND range";

    private final WalletBalanceRepository walletBalanceRepository;
    private final AuthenticatedUserResolver userResolver;

    public WalletBalanceService(
            WalletBalanceRepository walletBalanceRepository,
            AuthenticatedUserResolver userResolver
    ) {
        this.walletBalanceRepository = walletBalanceRepository;
        this.userResolver = userResolver;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WalletBalanceResponse getWalletBalanceForSubject(String subject, long walletId) {
        long userId = userResolver.resolveUserId(subject);
        if (walletId <= 0) {
            throw notFound();
        }
        return walletBalanceRepository.findWalletBalanceByIdAndUserId(walletId, userId)
                .map(WalletBalanceService::toWalletBalanceResponse)
                .orElseThrow(WalletBalanceService::notFound);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WalletBalancesSummaryResponse getWalletBalancesForSubject(String subject, boolean includeArchived) {
        long userId = userResolver.resolveUserId(subject);
        List<WalletBalanceAggregateRow> rows = walletBalanceRepository.findWalletBalancesByUserId(userId, includeArchived);
        return buildSummary(includeArchived, rows);
    }

    public static WalletBalanceResponse toWalletBalanceResponse(WalletBalanceAggregateRow row) {
        BigDecimal income = row.totalAssignedIncome();
        BigDecimal expense = row.totalAssignedExpense();
        BigDecimal incoming = row.totalIncomingTransfers();
        BigDecimal outgoing = row.totalOutgoingTransfers();

        if (income == null || expense == null || income.signum() < 0 || expense.signum() < 0
                || incoming == null || outgoing == null || incoming.signum() < 0 || outgoing.signum() < 0) {
            throw new IllegalStateException("Corrupted aggregate monetary amounts for wallet");
        }

        if (row.fractionalTransactionCount() > 0
                || !isWholeInteger(income)
                || !isWholeInteger(expense)
                || !isWholeInteger(incoming)
                || !isWholeInteger(outgoing)) {
            return unavailableWallet(
                    row,
                    WalletBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT,
                    FRACTIONAL_MESSAGE
            );
        }

        BigDecimal current = BigDecimal.valueOf(row.openingBalance())
                .add(income)
                .subtract(expense)
                .add(incoming)
                .subtract(outgoing);
        if (!fitsSignedLong(income)
                || !fitsSignedLong(expense)
                || !fitsSignedLong(incoming)
                || !fitsSignedLong(outgoing)
                || !fitsSignedLong(current)) {
            return unavailableWallet(
                    row,
                    WalletBalanceCalculationStatus.UNAVAILABLE_OVERFLOW,
                    OVERFLOW_MESSAGE
            );
        }

        return new WalletBalanceResponse(
                row.walletId(),
                row.name(),
                row.kind(),
                row.openingBalance(),
                income.longValueExact(),
                expense.longValueExact(),
                incoming.longValueExact(),
                outgoing.longValueExact(),
                current.longValueExact(),
                row.assignedTransactionCount(),
                row.defaultWallet(),
                row.active(),
                !row.active(),
                WalletBalanceCalculationStatus.AVAILABLE,
                null
        );
    }

    static WalletBalancesSummaryResponse buildSummary(
            boolean includeArchived,
            List<WalletBalanceAggregateRow> rows
    ) {
        if (rows.isEmpty()) {
            return new WalletBalancesSummaryResponse(
                    includeArchived,
                    0,
                    0,
                    0L,
                    0L,
                    0L,
                    0L,
                    WalletBalanceCalculationStatus.AVAILABLE,
                    null,
                    List.of()
            );
        }

        var walletResponses = new ArrayList<WalletBalanceResponse>(rows.size());
        BigDecimal totalOpening = BigDecimal.ZERO;
        BigDecimal totalIncome = BigDecimal.ZERO;
        BigDecimal totalExpense = BigDecimal.ZERO;
        BigDecimal totalCurrent = BigDecimal.ZERO;
        int unavailableWalletCount = 0;
        boolean hasFractional = false;
        boolean hasOverflow = false;

        for (WalletBalanceAggregateRow row : rows) {
            totalOpening = totalOpening.add(BigDecimal.valueOf(row.openingBalance()));
            WalletBalanceResponse response = toWalletBalanceResponse(row);
            walletResponses.add(response);

            if (response.calculationStatus() == WalletBalanceCalculationStatus.AVAILABLE) {
                if (!hasFractional && !hasOverflow) {
                    totalIncome = totalIncome.add(BigDecimal.valueOf(response.totalAssignedIncome()));
                    totalExpense = totalExpense.add(BigDecimal.valueOf(response.totalAssignedExpense()));
                    totalCurrent = totalCurrent.add(BigDecimal.valueOf(response.currentBalance()));
                }
            } else {
                unavailableWalletCount++;
                if (response.calculationStatus() == WalletBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT) {
                    hasFractional = true;
                } else {
                    hasOverflow = true;
                }
            }
        }

        Long totalOpeningLong = null;
        if (fitsSignedLong(totalOpening)) {
            totalOpeningLong = totalOpening.longValueExact();
        } else {
            hasOverflow = true;
        }

        if (!hasFractional && !hasOverflow
                && (!fitsSignedLong(totalIncome) || !fitsSignedLong(totalExpense) || !fitsSignedLong(totalCurrent))) {
            hasOverflow = true;
        }

        if (hasFractional || hasOverflow) {
            WalletBalanceCalculationStatus summaryStatus = hasOverflow
                    ? WalletBalanceCalculationStatus.UNAVAILABLE_OVERFLOW
                    : WalletBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT;
            String message;
            if (hasFractional && hasOverflow) {
                message = FRACTIONAL_MESSAGE + "; " + AGGREGATE_OVERFLOW_MESSAGE;
            } else if (hasOverflow) {
                message = AGGREGATE_OVERFLOW_MESSAGE;
            } else {
                message = FRACTIONAL_MESSAGE;
            }
            return new WalletBalancesSummaryResponse(
                    includeArchived,
                    walletResponses.size(),
                    unavailableWalletCount,
                    totalOpeningLong,
                    null,
                    null,
                    null,
                    summaryStatus,
                    message,
                    List.copyOf(walletResponses)
            );
        }

        return new WalletBalancesSummaryResponse(
                includeArchived,
                walletResponses.size(),
                0,
                totalOpeningLong,
                totalIncome.longValueExact(),
                totalExpense.longValueExact(),
                totalCurrent.longValueExact(),
                WalletBalanceCalculationStatus.AVAILABLE,
                null,
                List.copyOf(walletResponses)
        );
    }

    private static WalletBalanceResponse unavailableWallet(
            WalletBalanceAggregateRow row,
            WalletBalanceCalculationStatus status,
            String message
    ) {
        return new WalletBalanceResponse(
                row.walletId(),
                row.name(),
                row.kind(),
                row.openingBalance(),
                null,
                null,
                null,
                null,
                null,
                row.assignedTransactionCount(),
                row.defaultWallet(),
                row.active(),
                !row.active(),
                status,
                message
        );
    }

    private static boolean isWholeInteger(BigDecimal value) {
        return value.stripTrailingZeros().scale() <= 0;
    }

    private static boolean fitsSignedLong(BigDecimal value) {
        return isWholeInteger(value)
                && value.compareTo(LONG_MIN_DECIMAL) >= 0
                && value.compareTo(LONG_MAX_DECIMAL) <= 0;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Wallet not found");
    }
}
